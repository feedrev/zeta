package local.zeta.runtime;

import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import local.zeta.catalog.Catalog;
import local.zeta.catalog.CatalogMutationException;
import local.zeta.catalog.MappingSavePreview;
import local.zeta.catalog.ScenarioAddress;
import local.zeta.catalog.StubAddress;
import local.zeta.wiremock.mapping.MappingException;
import local.zeta.wiremock.mapping.PreparedMapping;
import local.zeta.wiremock.mapping.PreparedScenario;
import local.zeta.wiremock.mapping.WireMockMappingAdapter;
import local.zeta.wiremock.mapping.WireMockMappingPreparer;
import local.zeta.workspace.ScenarioDeletionPlan;
import local.zeta.workspace.ScenarioMappingBudget;
import local.zeta.workspace.ScenarioRenamePlan;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;
import local.zeta.workspace.WorkspaceService;
import local.zeta.workspace.WorkspaceWriteException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static local.zeta.runtime.ScenarioFailurePhase.APPLY;
import static local.zeta.runtime.ScenarioFailurePhase.FILE;
import static local.zeta.runtime.ScenarioFailurePhase.PREPARE;
import static local.zeta.runtime.ScenarioFailurePhase.STOP;
import static local.zeta.runtime.ScenarioFailurePhase.VALIDATION;

/**
 * Coordinates a dedicated WireMock. Lock order: service, then Workspace or Catalog.
 */
public final class ZetaService {
    private final WorkspaceService workspace;
    private final Catalog catalog;
    private final WireMockMappingPreparer mappings;
    private final WireMockMappingAdapter adapter;
    private final ZetaJournal journal;

    private final ScenarioState scenarioState = new ScenarioState();

    public ZetaService(WorkspaceService workspace, WireMockMappingAdapter adapter, ZetaJournal journal) {
        this(Objects.requireNonNull(workspace, "workspace"), null, adapter, journal);
    }

    public static ZetaService forCatalog(Catalog catalog, WireMockMappingAdapter adapter, ZetaJournal journal) {
        return new ZetaService(null, Objects.requireNonNull(catalog, "catalog"), adapter, journal);
    }

    private ZetaService(WorkspaceService workspace, Catalog catalog, WireMockMappingAdapter adapter, ZetaJournal journal) {
        this.workspace = workspace;
        this.catalog = catalog;
        this.mappings = new WireMockMappingPreparer();
        this.adapter = adapter;
        this.journal = journal;
    }

    public synchronized Map<String, Object> state() {
        return snapshot();
    }

    public synchronized Map<String, Object> scenarios() {
        List<String> paths = requireWorkspace().listScenarios();
        Map<String, Object> result = scenarioState.snapshot();
        result.put("scenarios", paths);
        return result;
    }

    public synchronized Map<String, Object> activate(String path) {
        // Validate the selected scenario before stopping; read and prepare its files only afterwards.
        WorkspaceService workspace = requireWorkspace();
        synchronized (workspace) {
            workspace.validateScenario(path);
            String canonical = canonical(path);
            stop(true);
            List<String> paths = workspace.listScenarioMappingPaths(path);
            ScenarioMappingBudget budget = workspace.newScenarioMappingBudget();
            List<PreparedMapping> prepared = mappings.prepareMappings(canonical, paths,
                    source -> workspace.readMappingFile(source, budget));
            try {
                scenarioState.requireRuntimeCleanup();
                for (PreparedMapping rule : prepared) {
                    adapter.add(rule);
                    scenarioState.recordInstalledMapping(rule.getSourcePath(), rule.getId());
                }
                scenarioState.markScenarioActive(canonical);
                journal.publishWithSources(scenarioState);
                scenarioState.markRuntimeClean();
                return scenarioState.snapshot();
            } catch (RuntimeException error) {
                throw afterFailure(ScenarioErrorCode.ACTIVATION_FAILED, Map.of(), error);
            }
        }
    }

    public synchronized Map<String, Object> activateCatalogScenario(ScenarioAddress scenario) {
        synchronized (requireCatalog()) {
            return replaceCatalogScenario(scenario, Map.of(), false);
        }
    }

    private Map<String, Object> replaceCatalogScenario(ScenarioAddress scenario, Map<String, Object> fileResult,
                                                       boolean stopOnPreparationFailure) {
        PreparedScenario candidate;
        try {
            candidate = mappings.prepareScenario(catalog.readScenarioBundle(scenario));
        } catch (RuntimeException error) {
            ScenarioErrorCode code = error instanceof MappingException
                    ? ScenarioErrorCode.INVALID_MAPPING : ScenarioErrorCode.ACTIVATION_FAILED;
            if (stopOnPreparationFailure) throw afterFailure(code, PREPARE, fileResult, error);
            throw failure(code, PREPARE, error.getMessage(), fileResult, error);
        }

        try {
            clear();
        } catch (RuntimeException error) {
            throw cleanupFailure(error, fileResult);
        }

        try {
            scenarioState.requireRuntimeCleanup();
            Map<StubAddress, UUID> installed = new LinkedHashMap<>();
            for (Map.Entry<StubAddress, PreparedMapping> entry : candidate.getMappings().entrySet()) {
                PreparedMapping rule = entry.getValue();
                adapter.add(rule);
                installed.put(entry.getKey(), rule.getId());
            }
            scenarioState.markCatalogScenarioActive(candidate.getScenario(), installed);
            scenarioState.markRuntimeClean();
            journal.publishWithSources(scenarioState);
            return snapshot();
        } catch (RuntimeException error) {
            throw afterFailure(ScenarioErrorCode.ACTIVATION_FAILED, APPLY, fileResult, error);
        }
    }

    public CatalogStructure catalogStructure() {
        return new CatalogStructure(requireCatalog(), this);
    }

    synchronized Map<String, Object> changeCatalogStructure(Predicate<ScenarioAddress> affected, Runnable validation,
                                                            Supplier<?> mutation) {
        synchronized (requireCatalog()) {
            ScenarioAddress active = scenarioState.activeCatalogScenario();
            boolean affectsActive = active != null && affected.test(active);
            boolean stopRequired = affectsActive && validation != null;
            boolean reactivateOnChange = affectsActive && validation == null;
            Map<String, Object> result = new LinkedHashMap<>(Map.of(
                    "changed", false, "stopRequired", stopRequired, "stopped", false,
                    "reactivationRequired", false, "reactivated", false));

            if (stopRequired) {
                try {
                    validation.run();
                } catch (RuntimeException error) {
                    result.put("fileError", error);
                    throw structureFailure(VALIDATION, result, error);
                }
                stop(false, result);
                result.put("stopped", true);
            }

            RuntimeException fileIssue = null;
            Boolean changed = true;
            try {
                result.put("address", mutation.get());
            } catch (RuntimeException error) {
                fileIssue = error;
                switch (CatalogMutationException.outcomeOf(error)) {
                    case UNCHANGED:
                        changed = false;
                        break;
                    case APPLIED:
                        result.put("fileWarning", error);
                        Object address = ((CatalogMutationException) error).getAppliedAddress();
                        if (address != null) result.put("address", address);
                        break;
                    case UNKNOWN:
                        changed = null;
                        result.put("manualRecoveryRequired", true);
                        break;
                }
                if (!Boolean.TRUE.equals(changed)) result.put("fileError", error);
            }
            result.put("changed", changed);

            if (reactivateOnChange && changed == null) {
                result.put("stopRequired", true);
                stop(false, result);
                result.put("stopped", true);
            } else if (reactivateOnChange && Boolean.TRUE.equals(changed)) {
                result.put("reactivationRequired", true);
                replaceCatalogScenario(active, result, true);
                result.put("reactivated", true);
            }

            if (fileIssue != null) throw structureFailure(FILE, result, fileIssue);
            result.put("state", snapshot());
            return result;
        }
    }

    private ScenarioException structureFailure(ScenarioFailurePhase phase, Map<String, Object> result,
                                               RuntimeException error) {
        return failure(ScenarioErrorCode.CATALOG_STRUCTURE_FAILED, phase, error.getMessage(), result, error);
    }

    public synchronized void clearCatalogJournal() {
        requireCatalog();
        adapter.resetRequests();
    }

    public synchronized Map<String, Object> stop() {
        return stop(false);
    }

    private Map<String, Object> stop(boolean clearJournal) {
        return stop(clearJournal, Map.of());
    }

    private Map<String, Object> stop(boolean clearJournal, Map<String, Object> fileResult) {
        try {
            if (scenarioState.hasActiveScenario() || scenarioState.requiresRuntimeCleanup()) clear();
            if (clearJournal) {
                scenarioState.requireRuntimeCleanup();
                adapter.resetRequests();
                scenarioState.markRuntimeClean();
            }
        } catch (RuntimeException error) {
            throw cleanupFailure(error, fileResult);
        }
        return snapshot();
    }

    public synchronized Map<String, Object> saveCatalogMapping(StubAddress address, String content) {
        synchronized (requireCatalog()) {
            boolean active = scenarioState.isActiveCatalogScenario(address.getScenario());
            Map<String, Object> result = catalogSaveResult(address, active);
            UUID installedId = active ? scenarioState.findInstalledCatalogId(address) : null;

            MappingSavePreview preview;
            PreparedMapping prepared;
            try {
                preview = catalog.previewMappingSave(address, content);
                prepared = mappings.prepareStub(address, content, preview.getBodyFileName(), preview.getWireMockKey());
                if (active) catalog.checkMappingSaveLimits(address, content);
            } catch (MappingException error) {
                throw failure(ScenarioErrorCode.INVALID_MAPPING, VALIDATION, error.getMessage(), result, error);
            } catch (RuntimeException error) {
                ScenarioErrorCode code = error instanceof WorkspaceException
                        && ((WorkspaceException) error).getProblem() == WorkspaceErrorCode.INVALID_MAPPING
                        ? ScenarioErrorCode.INVALID_MAPPING : ScenarioErrorCode.MAPPING_APPLY_FAILED;
                throw failure(code, VALIDATION, error.getMessage(), result, error);
            }

            if (active) {
                requireInstalledMapping(address, installedId, preview.getWireMockKey(), prepared, result);
            }
            WorkspaceWriteException publicationWarning = null;
            try {
                catalog.saveMapping(address, content);
            } catch (WorkspaceWriteException error) {
                if (!error.isPublished()) {
                    throw catalogWriteFailure(ScenarioErrorCode.MAPPING_APPLY_FAILED, result, active, error);
                }
                publicationWarning = error;
                result.put("fileWarning", error);
            } catch (RuntimeException error) {
                throw catalogWriteFailure(ScenarioErrorCode.MAPPING_APPLY_FAILED, result, active, error);
            }
            result.put("saved", true);
            if (active) {
                try {
                    journal.publishWithoutSources(scenarioState);
                    adapter.edit(prepared);
                    journal.publishWithSources(scenarioState);
                } catch (RuntimeException error) {
                    ScenarioException failure = afterFailure(ScenarioErrorCode.MAPPING_APPLY_FAILED, APPLY,
                            result, error);
                    if (publicationWarning != null) failure.addSuppressed(publicationWarning);
                    throw failure;
                }
                result.put("applied", true);
            }
            if (publicationWarning != null) {
                throw failure(ScenarioErrorCode.MAPPING_APPLY_FAILED, FILE, publicationWarning.getMessage(),
                        result, publicationWarning);
            }
            result.put("state", snapshot());
            return result;
        }
    }

    public synchronized Map<String, Object> saveCatalogBody(StubAddress address, byte[] bytes) {
        synchronized (requireCatalog()) {
            boolean active = scenarioState.isActiveCatalogScenario(address.getScenario());
            Map<String, Object> result = catalogSaveResult(address, false);
            if (active) {
                try {
                    catalog.checkBodySaveLimits(address, bytes);
                } catch (RuntimeException error) {
                    throw failure(ScenarioErrorCode.BODY_SAVE_FAILED, VALIDATION, error.getMessage(), result, error);
                }
            }
            try {
                catalog.saveBody(address, bytes);
            } catch (RuntimeException error) {
                throw catalogWriteFailure(ScenarioErrorCode.BODY_SAVE_FAILED, result, active, error);
            }
            result.put("saved", true);
            result.put("applied", active);
            result.put("state", snapshot());
            return result;
        }
    }

    private void requireInstalledMapping(StubAddress address, UUID installedId, String wireMockKey,
                                         PreparedMapping prepared, Map<String, Object> result) {
        if (installedId == null || scenarioState.requiresRuntimeCleanup()) {
            throw failure(ScenarioErrorCode.MAPPING_APPLY_FAILED, VALIDATION,
                    "The active stub has no confirmed installed mapping",
                    result, null);
        }
        identify(prepared, installedId, result, id -> scenarioState.isCatalogIdUsedByAnotherStub(address, id));

        Optional<StubMapping> installed;
        try {
            installed = adapter.findInstalledMapping(installedId, wireMockKey);
        } catch (RuntimeException error) {
            throw failure(ScenarioErrorCode.MAPPING_APPLY_FAILED, VALIDATION, error.getMessage(), result, error);
        }
        StubMapping current = installed.orElseThrow(() -> failure(ScenarioErrorCode.MAPPING_APPLY_FAILED, VALIDATION,
                "The installed mapping does not match the active stub", result, null));

        String currentScenarioName = current.getScenarioName();
        // WireMock 3.13.2 retains old mappings after edits within the same native scenario.
        // Remove this guard after upgrading to a version with https://github.com/wiremock/wiremock/pull/3641.
        if (currentScenarioName != null && currentScenarioName.equals(prepared.getMapping().getScenarioName())) {
            throw failure(ScenarioErrorCode.MAPPING_STATEFUL_EDIT_UNSUPPORTED, VALIDATION,
                    "WireMock 3.13.2 cannot safely edit a mapping within the same native scenario. "
                            + "Stop the Zeta scenario, save the mapping, then activate the scenario again.",
                    result, null);
        }
    }

    private static Map<String, Object> catalogSaveResult(StubAddress address, boolean runtimeUpdateRequired) {
        return new LinkedHashMap<>(Map.of("address", address, "saved", false, "applied", false,
                "runtimeUpdateRequired", runtimeUpdateRequired));
    }

    private ScenarioException catalogWriteFailure(ScenarioErrorCode code, Map<String, Object> result,
                                                  boolean active, RuntimeException error) {
        if (error instanceof WorkspaceWriteException && ((WorkspaceWriteException) error).isPublished()) {
            result.put("saved", true);
            result.put("applied", active);
            result.put("fileWarning", error);
        } else if (error instanceof WorkspaceWriteException || !(error instanceof WorkspaceException)) {
            result.put("saved", null);
            if (active) return afterFailure(code, FILE, result, error);
        }
        return failure(code, FILE, error.getMessage(), result, error);
    }

    public synchronized Map<String, Object> saveScenarioFile(String path, String content) {
        WorkspaceService workspace = requireWorkspace();
        synchronized (workspace) {
            workspace.validateContent(content);
            String scenario = workspace.findMappingScenario(path);
            workspace.validateScenarioFileWrite(path);
            String source = canonical(path);
            Map<String, Object> fileResult = new LinkedHashMap<>(Map.of("saved", false, "path", source));
            PreparedMapping prepared = null;
            if (scenario != null) {
                try {
                    prepared = mappings.prepare(scenario, source, content);
                } catch (MappingException error) {
                    throw failure(ScenarioErrorCode.INVALID_MAPPING, error.getMessage(), fileResult, error);
                }
            }
            boolean live = scenarioState.isActiveScenario(scenario);
            UUID previous = scenarioState.findInstalledId(source);
            if (live) identify(prepared, previous, fileResult);
            try {
                if (live) journal.publishWithoutSources(scenarioState);
                workspace.writeScenarioFile(source, content);
                fileResult.put("saved", true);
                if (live) {
                    if (previous == null) adapter.add(prepared);
                    else adapter.edit(prepared);
                    scenarioState.recordInstalledMapping(source, prepared.getId());
                    journal.publishWithSources(scenarioState);
                }
                return Map.of("saved", true, "mappingUpdated", live);
            } catch (RuntimeException error) {
                throw afterFailure(ScenarioErrorCode.MAPPING_APPLY_FAILED, fileResult, error);
            }
        }
    }

    public synchronized void createScenarioObject(String path, String type) {
        WorkspaceService workspace = requireWorkspace();
        synchronized (workspace) {
            workspace.validateScenarioObjectCreation(path, type);
            try {
                workspace.createScenarioObject(path, type);
            } catch (RuntimeException error) {
                throw afterFailure(ScenarioErrorCode.SCENARIO_CREATE_FAILED,
                        Map.of("created", false, "creationStarted", true, "path", path), error);
            }
        }
    }

    public synchronized Map<String, Object> renameScenarioObject(String path, String newName) {
        WorkspaceService workspace = requireWorkspace();
        synchronized (workspace) {
            ScenarioRenamePlan plan = workspace.planScenarioRename(path, newName);
            Map<String, Object> fileResult = new LinkedHashMap<>(Map.of("renamed", false, "path", plan.getSource()));
            PreparedMapping promotion = null;
            if (!plan.isDirectory() && !plan.getSource().endsWith(".json") && plan.getTarget().endsWith(".json") && plan.getScenario() != null) {
                try {
                    promotion = mappings.prepare(plan.getScenario(), plan.getTarget(), workspace.readScenarioFile(plan.getSource()));
                } catch (MappingException error) {
                    throw failure(ScenarioErrorCode.INVALID_MAPPING, error.getMessage(), fileResult, error);
                }
            }
            boolean live = scenarioState.isActiveScenario(plan.getScenario());
            if (live && promotion != null) identify(promotion, null, fileResult);
            if (plan.isDirectory() && scenarioState.activeScenario() != null && inside(scenarioState.activeScenario(), plan.getSource())) {
                try {
                    stop();
                } catch (ScenarioException error) {
                    throw failure(ScenarioErrorCode.SCENARIO_RENAME_STOP_FAILED, error.getMessage(), fileResult, error);
                }
            }
            try {
                if (live) journal.publishWithoutSources(scenarioState);
                workspace.renameScenarioObject(path, newName);
                fileResult.put("renamed", true);
                fileResult.put("path", plan.getTarget());
                if (live) {
                    if (promotion != null) {
                        adapter.add(promotion);
                        scenarioState.recordInstalledMapping(plan.getTarget(), promotion.getId());
                    } else if (!plan.isDirectory() && !plan.getTarget().endsWith(".json")) {
                        UUID id = scenarioState.findInstalledId(plan.getSource());
                        if (id != null) adapter.remove(id);
                        scenarioState.removeInstalledMapping(plan.getSource());
                    } else {
                        scenarioState.renameInstalledPaths(plan.getSource(), plan.getTarget());
                    }
                }
                if (live) journal.publishWithSources(scenarioState);
                return Map.of("path", plan.getTarget());
            } catch (RuntimeException error) {
                throw afterFailure(ScenarioErrorCode.MAPPING_RENAME_APPLY_FAILED, fileResult, error);
            }
        }
    }

    public synchronized void deleteScenarioObject(String path) {
        WorkspaceService workspace = requireWorkspace();
        synchronized (workspace) {
            ScenarioDeletionPlan plan = workspace.planScenarioDeletion(path);
            Map<String, Object> fileResult = new LinkedHashMap<>(Map.of("deleted", false, "deletionStarted", false, "path", plan.getPath()));
            if (plan.isDirectory() && scenarioState.activeScenario() != null && inside(scenarioState.activeScenario(), plan.getPath())) {
                try {
                    stop();
                } catch (ScenarioException error) {
                    throw failure(ScenarioErrorCode.SCENARIO_DELETE_STOP_FAILED, error.getMessage(), fileResult, error);
                }
            }
            try {
                fileResult.put("deletionStarted", true);
                journal.publishWithoutSources(scenarioState);
                workspace.executeScenarioDeletion(plan);
                fileResult.put("deleted", true);
                for (String source : scenarioState.installedPaths()) {
                    if (inside(source, plan.getPath())) {
                        adapter.remove(scenarioState.findInstalledId(source));
                        scenarioState.removeInstalledMapping(source);
                    }
                }
                journal.publishWithSources(scenarioState);
            } catch (RuntimeException error) {
                throw afterFailure(ScenarioErrorCode.MAPPING_DELETE_APPLY_FAILED, fileResult, error);
            }
        }
    }

    private Catalog requireCatalog() {
        if (catalog == null) {
            throw new IllegalStateException("This service was assembled for the legacy workspace");
        }
        return catalog;
    }

    private WorkspaceService requireWorkspace() {
        if (workspace == null) {
            throw new IllegalStateException("This service was assembled for Catalog");
        }
        return workspace;
    }

    private Map<String, Object> snapshot() {
        return catalog == null ? scenarioState.snapshot() : scenarioState.catalogSnapshot();
    }

    private static String canonical(String path) {
        return Path.of(path).normalize().toString().replace('\\', '/');
    }

    private static boolean inside(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    /**
     * Preserve file identity and reject UUID collisions within the active scenario.
     */
    private void identify(PreparedMapping prepared, UUID previous, Map<String, Object> fileResult) {
        identify(prepared, previous, fileResult, id -> scenarioState.isIdUsedByAnotherMapping(id, previous));
    }

    private void identify(PreparedMapping prepared, UUID previous, Map<String, Object> fileResult,
                          Predicate<UUID> conflicts) {
        if (previous != null) {
            if (prepared.getDeclaredId() != null && !previous.equals(prepared.getDeclaredId())) {
                throw failure(ScenarioErrorCode.MAPPING_ID_CHANGE, VALIDATION,
                        "Changing the UUID of an installed mapping is not supported", fileResult, null);
            }
            prepared.setId(previous);
        }
        if (conflicts.test(prepared.getId())) {
            throw failure(ScenarioErrorCode.MAPPING_ID_CONFLICT, VALIDATION,
                    "UUID belongs to another source file of the active scenario", fileResult, null);
        }
    }

    /**
     * resetMappings preserves Request Journal; native mappings/ must be separate and disposable.
     */
    private void clear() {
        scenarioState.clearActiveScenario();
        journal.publishWithoutSources(scenarioState);
        scenarioState.clearInstalledMappings();
        scenarioState.requireRuntimeCleanup();
        adapter.resetMappings();
        scenarioState.markRuntimeClean();
    }

    private ScenarioException afterFailure(ScenarioErrorCode code, Map<String, Object> fileResult, RuntimeException error) {
        return afterFailure(code, null, fileResult, error);
    }

    private ScenarioException afterFailure(ScenarioErrorCode code, ScenarioFailurePhase phase,
                                           Map<String, Object> fileResult, RuntimeException error) {
        String message = error.getMessage() == null ? error.toString() : error.getMessage();
        try {
            clear();
        } catch (RuntimeException cleanup) {
            if (cleanup != error) error.addSuppressed(cleanup);
            message += "; runtime cleanup failed: " + cleanup.getMessage();
        }
        return failure(code, phase, message, fileResult, error);
    }

    private ScenarioException cleanupFailure(RuntimeException error, Map<String, Object> fileResult) {
        return failure(ScenarioErrorCode.CLEANUP_FAILED, STOP, "Runtime cleanup failed; retry stop. " + error.getMessage(),
                fileResult, error);
    }

    private ScenarioException failure(ScenarioErrorCode code, String message, Map<String, Object> fileResult, Throwable cause) {
        return failure(code, null, message, fileResult, cause);
    }

    private ScenarioException failure(ScenarioErrorCode code, ScenarioFailurePhase phase, String message,
                                      Map<String, Object> fileResult, Throwable cause) {
        return new ScenarioException(code, phase, message, fileResult, snapshot(), cause);
    }
}
