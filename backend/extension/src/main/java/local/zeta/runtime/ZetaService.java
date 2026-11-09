package local.zeta.runtime;

import local.zeta.wiremock.mapping.MappingException;
import local.zeta.wiremock.mapping.PreparedMapping;
import local.zeta.wiremock.mapping.WireMockMappingAdapter;
import local.zeta.wiremock.mapping.WireMockMappingPreparer;
import local.zeta.workspace.ScenarioDeletionPlan;
import local.zeta.workspace.ScenarioMappingBudget;
import local.zeta.workspace.ScenarioRenamePlan;
import local.zeta.workspace.WorkspaceService;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Coordinates a dedicated WireMock. Lock order: service -> Workspace; Workspace never calls back.
 */
public final class ZetaService {
    private final WorkspaceService workspace;
    private final WireMockMappingPreparer mappings;
    private final WireMockMappingAdapter adapter;
    private final ZetaJournal journal;

    private final ScenarioState scenarioState = new ScenarioState();

    public ZetaService(WorkspaceService workspace, WireMockMappingAdapter adapter, ZetaJournal journal) {
        this.workspace = workspace;
        this.mappings = new WireMockMappingPreparer();
        this.adapter = adapter;
        this.journal = journal;
    }

    public synchronized Map<String, Object> state() {
        return scenarioState.snapshot();
    }

    public synchronized Map<String, Object> scenarios() {
        List<String> paths = workspace.listScenarios();
        Map<String, Object> result = scenarioState.snapshot();
        result.put("scenarios", paths);
        return result;
    }

    public synchronized Map<String, Object> activate(String path) {
        // Validate the selected scenario before stopping; read and prepare its files only afterwards.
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

    public synchronized Map<String, Object> stop() {
        return stop(false);
    }

    private Map<String, Object> stop(boolean clearJournal) {
        try {
            if (scenarioState.activeScenario() != null || scenarioState.requiresRuntimeCleanup()) clear();
            if (clearJournal) {
                scenarioState.requireRuntimeCleanup();
                adapter.resetRequests();
                scenarioState.markRuntimeClean();
            }
        } catch (RuntimeException error) {
            throw failure(ScenarioErrorCode.CLEANUP_FAILED, "Runtime cleanup failed; retry stop. " + error.getMessage(), Map.of(), error);
        }
        return scenarioState.snapshot();
    }

    public synchronized Map<String, Object> saveScenarioFile(String path, String content) {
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
        if (previous != null) {
            if (prepared.getDeclaredId() != null && !previous.equals(prepared.getDeclaredId())) {
                throw failure(ScenarioErrorCode.MAPPING_ID_CHANGE, "Changing the UUID of an installed mapping is not supported", fileResult, null);
            }
            prepared.setId(previous);
        }
        if (scenarioState.isIdUsedByAnotherMapping(prepared.getId(), previous)) {
            throw failure(ScenarioErrorCode.MAPPING_ID_CONFLICT, "UUID belongs to another source file of the active scenario", fileResult, null);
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
        String message = error.getMessage() == null ? error.toString() : error.getMessage();
        try {
            clear();
        } catch (RuntimeException cleanup) {
            error.addSuppressed(cleanup);
            message += "; runtime cleanup failed: " + cleanup.getMessage();
        }
        return failure(code, message, fileResult, error);
    }

    private ScenarioException failure(ScenarioErrorCode code, String message, Map<String, Object> fileResult, Throwable cause) {
        return new ScenarioException(code, message, fileResult, scenarioState.snapshot(), cause);
    }
}
