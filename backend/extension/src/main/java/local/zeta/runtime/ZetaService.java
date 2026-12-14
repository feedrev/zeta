package local.zeta.runtime;

import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import local.zeta.catalog.Catalog;
import local.zeta.catalog.CatalogMutationException;
import local.zeta.catalog.MappingSavePreview;
import local.zeta.catalog.address.ScenarioAddress;
import local.zeta.catalog.address.StubAddress;
import local.zeta.journal.ZetaJournal;
import local.zeta.wiremock.mapping.MappingException;
import local.zeta.wiremock.mapping.PreparedMapping;
import local.zeta.wiremock.mapping.PreparedScenario;
import local.zeta.wiremock.mapping.WireMockMappingAdapter;
import local.zeta.wiremock.mapping.WireMockMappingPreparer;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;
import local.zeta.workspace.WorkspaceWriteException;
import java.util.LinkedHashMap;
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
 * Coordinates a dedicated WireMock. Lock order: service, then Catalog.
 */
public final class ZetaService {
    private final Catalog catalog;
    private final WireMockMappingPreparer mappings;
    private final WireMockMappingAdapter adapter;
    private final ZetaJournal journal;

    private final ScenarioState scenarioState = new ScenarioState();

    public ZetaService(Catalog catalog, WireMockMappingAdapter adapter, ZetaJournal journal) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.mappings = new WireMockMappingPreparer();
        this.adapter = adapter;
        this.journal = journal;
    }

    public synchronized Map<String, Object> state() {
        return scenarioState.catalogSnapshot();
    }

    public synchronized Map<String, Object> activateCatalogScenario(ScenarioAddress scenario) {
        synchronized (catalog) {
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
            journal.publishSources(scenarioState.sourcesForJournal());
            return scenarioState.catalogSnapshot();
        } catch (RuntimeException error) {
            throw afterFailure(ScenarioErrorCode.ACTIVATION_FAILED, APPLY, fileResult, error);
        }
    }

    public CatalogStructure catalogStructure() {
        return new CatalogStructure(catalog, this);
    }

    synchronized Map<String, Object> changeCatalogStructure(Predicate<ScenarioAddress> affected, Runnable validation,
                                                            Supplier<?> mutation) {
        synchronized (catalog) {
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
                stop(result);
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
                stop(result);
                result.put("stopped", true);
            } else if (reactivateOnChange && Boolean.TRUE.equals(changed)) {
                result.put("reactivationRequired", true);
                replaceCatalogScenario(active, result, true);
                result.put("reactivated", true);
            }

            if (fileIssue != null) throw structureFailure(FILE, result, fileIssue);
            result.put("state", scenarioState.catalogSnapshot());
            return result;
        }
    }

    private ScenarioException structureFailure(ScenarioFailurePhase phase, Map<String, Object> result,
                                               RuntimeException error) {
        return failure(ScenarioErrorCode.CATALOG_STRUCTURE_FAILED, phase, error.getMessage(), result, error);
    }

    public synchronized void clearCatalogJournal() {
        adapter.resetRequests();
    }

    public synchronized Map<String, Object> stop() {
        return stop(Map.of());
    }

    private Map<String, Object> stop(Map<String, Object> fileResult) {
        try {
            if (scenarioState.hasActiveScenario() || scenarioState.requiresRuntimeCleanup()) clear();
        } catch (RuntimeException error) {
            throw cleanupFailure(error, fileResult);
        }
        return scenarioState.catalogSnapshot();
    }

    public synchronized Map<String, Object> saveCatalogMapping(StubAddress address, String content) {
        synchronized (catalog) {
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
                    journal.publishSources(Map.of());
                    adapter.edit(prepared);
                    journal.publishSources(scenarioState.sourcesForJournal());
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
            result.put("state", scenarioState.catalogSnapshot());
            return result;
        }
    }

    public synchronized Map<String, Object> saveCatalogBody(StubAddress address, byte[] bytes) {
        synchronized (catalog) {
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
            result.put("state", scenarioState.catalogSnapshot());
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
        identify(prepared, installedId, result, address);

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

    private void identify(PreparedMapping prepared, UUID previous, Map<String, Object> fileResult,
                          StubAddress address) {
        if (prepared.getDeclaredId() != null && !previous.equals(prepared.getDeclaredId())) {
            throw failure(ScenarioErrorCode.MAPPING_ID_CHANGE, VALIDATION,
                    "Changing the UUID of an installed mapping is not supported", fileResult, null);
        }
        prepared.setId(previous);
        if (scenarioState.isCatalogIdUsedByAnotherStub(address, previous)) {
            throw failure(ScenarioErrorCode.MAPPING_ID_CONFLICT, VALIDATION,
                    "UUID belongs to another source file of the active scenario", fileResult, null);
        }
    }

    /**
     * resetMappings preserves Request Journal; native mappings/ must be separate and disposable.
     */
    private void clear() {
        scenarioState.clearActiveScenario();
        journal.publishSources(Map.of());
        scenarioState.requireRuntimeCleanup();
        adapter.resetMappings();
        scenarioState.markRuntimeClean();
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

    private ScenarioException failure(ScenarioErrorCode code, ScenarioFailurePhase phase, String message,
                                      Map<String, Object> fileResult, Throwable cause) {
        return new ScenarioException(code, phase, message, fileResult, scenarioState.catalogSnapshot(), cause);
    }
}
