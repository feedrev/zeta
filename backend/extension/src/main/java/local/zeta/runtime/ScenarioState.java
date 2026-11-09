package local.zeta.runtime;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Scenario state, accessed only under the owning ZetaService's monitor.
 */
final class ScenarioState {
    // Only the live scenario's normal file identity index. Discarded on every stop or failure.
    private final Map<String, UUID> installed = new LinkedHashMap<>();
    private String activeScenario;
    private boolean cleanupRequired = true;

    Map<String, Object> snapshot() {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("activeScenario", activeScenario());
        List<Map<String, Object>> rules = new ArrayList<>();
        installed.forEach((path, id) -> rules.add(Map.of("id", id.toString(), "sourcePath", path)));
        state.put("installedMappings", rules);
        state.put("cleanupRequired", requiresRuntimeCleanup());
        return state;
    }

    String activeScenario() {
        return activeScenario;
    }

    boolean isActiveScenario(String scenario) {
        return activeScenario != null && activeScenario.equals(scenario);
    }

    void markScenarioActive(String scenario) {
        activeScenario = scenario;
    }

    void clearActiveScenario() {
        activeScenario = null;
    }

    boolean requiresRuntimeCleanup() {
        return cleanupRequired;
    }

    void requireRuntimeCleanup() {
        cleanupRequired = true;
    }

    void markRuntimeClean() {
        cleanupRequired = false;
    }

    UUID findInstalledId(String path) {
        return installed.get(path);
    }

    boolean isIdUsedByAnotherMapping(UUID id, UUID previous) {
        return installed.containsValue(id) && !id.equals(previous);
    }

    void recordInstalledMapping(String path, UUID id) {
        installed.put(path, id);
    }

    void removeInstalledMapping(String path) {
        installed.remove(path);
    }

    void clearInstalledMappings() {
        installed.clear();
    }

    List<String> installedPaths() {
        return new ArrayList<>(installed.keySet());
    }

    void renameInstalledPaths(String sourcePath, String targetPath) {
        Map<String, UUID> moved = new LinkedHashMap<>();
        installed.forEach((source, id) -> moved.put(source.equals(sourcePath) || source.startsWith(sourcePath + "/")
                ? targetPath + source.substring(sourcePath.length()) : source, id));
        installed.clear();
        installed.putAll(moved);
    }

    Map<String, UUID> installedSnapshot() {
        return new LinkedHashMap<>(installed);
    }
}
