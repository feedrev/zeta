package local.zeta.runtime;

import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import local.zeta.catalog.Catalog;
import local.zeta.catalog.CatalogMutationException;
import local.zeta.catalog.CatalogMutationException.Outcome;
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
            Map<StubAddress, UUID> installed = installMappings(candidate);
            scenarioState.markCatalogScenarioActive(candidate.getScenario(), installed);
            scenarioState.markRuntimeClean();
            journal.publishSources(scenarioState.sourcesForJournal());
            return scenarioState.catalogSnapshot();
        } catch (RuntimeException error) {
            throw afterFailure(ScenarioErrorCode.ACTIVATION_FAILED, APPLY, fileResult, error);
        }
    }

    private Map<StubAddress, UUID> installMappings(PreparedScenario candidate) {
        Map<StubAddress, UUID> installed = new LinkedHashMap<>();
        for (Map.Entry<StubAddress, PreparedMapping> entry : candidate.getMappings().entrySet()) {
            PreparedMapping rule = entry.getValue();
            adapter.add(rule);
            installed.put(entry.getKey(), rule.getId());
        }
        return installed;
    }

    public CatalogStructure catalogStructure() {
        return new CatalogStructure(catalog, this);
    }

    synchronized Map<String, Object> changeCatalogStructure(StructurePolicy policy, Predicate<ScenarioAddress> affected,
                                                            Runnable validation, Supplier<?> mutation) {
        synchronized (catalog) {
            Objects.requireNonNull(policy, "policy");
            if ((policy == StructurePolicy.STOP_BEFORE) != (validation != null)) {
                throw new IllegalArgumentException("Only STOP_BEFORE requires and accepts validation");
            }
            ScenarioAddress active = scenarioState.activeCatalogScenario();
            boolean affectsActive = active != null && affected.test(active);
            boolean stopRequired = affectsActive && policy == StructurePolicy.STOP_BEFORE;
            boolean reactivateOnChange = affectsActive && policy == StructurePolicy.REACTIVATE_AFTER;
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

            StructureMutationResult file = applyStructureMutation(result, mutation);

            if (reactivateOnChange && file.outcome == Outcome.UNKNOWN) {
                result.put("stopRequired", true);
                stop(result);
                result.put("stopped", true);
            } else if (reactivateOnChange && file.outcome == Outcome.APPLIED) {
                result.put("reactivationRequired", true);
                replaceCatalogScenario(active, result, true);
                result.put("reactivated", true);
            }

            if (file.failure != null) throw structureFailure(FILE, result, file.failure);
            return finishConfirmed(result);
        }
    }

    // Defer reporting a failed mutation until the coordinator has handled an unknown outcome.
    private static StructureMutationResult applyStructureMutation(Map<String, Object> result, Supplier<?> mutation) {
        try {
            result.put("address", mutation.get());
        } catch (RuntimeException error) {
            Outcome outcome = CatalogMutationException.outcomeOf(error);
            switch (outcome) {
                case UNCHANGED:
                    result.put("changed", false);
                    break;
                case UNKNOWN:
                    result.put("changed", null);
                    result.put("manualRecoveryRequired", true);
                    break;
                case APPLIED:
                    result.put("changed", true);
                    result.put("fileWarning", error);
                    Object address = ((CatalogMutationException) error).getAppliedAddress();
                    if (address != null) result.put("address", address);
                    return new StructureMutationResult(outcome, null);
            }
            result.put("fileError", error);
            return new StructureMutationResult(outcome, error);
        }
        result.put("changed", true);
        return new StructureMutationResult(Outcome.APPLIED, null);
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
            } catch (RuntimeException error) {
                publicationWarning = handleWriteException(ScenarioErrorCode.MAPPING_APPLY_FAILED, result, active, error);
            }
            markSaved(result, publicationWarning);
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
            return finishConfirmed(result);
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
            WorkspaceWriteException publicationWarning = null;
            try {
                catalog.saveBody(address, bytes);
            } catch (RuntimeException error) {
                publicationWarning = handleWriteException(ScenarioErrorCode.BODY_SAVE_FAILED, result, active, error);
            }
            markSaved(result, publicationWarning);
            result.put("applied", active);
            return finishConfirmed(result);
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

    private Map<String, Object> finishConfirmed(Map<String, Object> result) {
        result.put("state", scenarioState.catalogSnapshot());
        return result;
    }

    private static Map<String, Object> catalogSaveResult(StubAddress address, boolean runtimeUpdateRequired) {
        return new LinkedHashMap<>(Map.of("address", address, "saved", false, "applied", false,
                "runtimeUpdateRequired", runtimeUpdateRequired));
    }

    private WorkspaceWriteException handleWriteException(ScenarioErrorCode code, Map<String, Object> result,
                                                         boolean active, RuntimeException error) {
        if (error instanceof WorkspaceWriteException) {
            WorkspaceWriteException write = (WorkspaceWriteException) error;
            if (write.isPublished()) return write;
        } else if (error instanceof WorkspaceException) {
            throw failure(code, FILE, error.getMessage(), result, error);
        }

        result.put("saved", null);
        if (active) throw afterFailure(code, FILE, result, error);
        throw failure(code, FILE, error.getMessage(), result, error);
    }

    private static void markSaved(Map<String, Object> result, WorkspaceWriteException warning) {
        result.put("saved", true);
        if (warning != null) result.put("fileWarning", warning);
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
