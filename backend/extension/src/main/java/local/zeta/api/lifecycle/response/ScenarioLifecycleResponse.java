package local.zeta.api.lifecycle.response;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class ScenarioLifecycleResponse {
    private final String activeScenario;
    private final List<InstalledMappingResponse> installedMappings;
    private final boolean cleanupRequired;
    private final List<String> scenarios;

    private ScenarioLifecycleResponse(String activeScenario, List<InstalledMappingResponse> installedMappings,
                                      boolean cleanupRequired, List<String> scenarios) {
        this.activeScenario = activeScenario;
        this.installedMappings = List.copyOf(installedMappings);
        this.cleanupRequired = cleanupRequired;
        this.scenarios = scenarios == null ? null : List.copyOf(scenarios);
    }

    public static ScenarioLifecycleResponse from(Map<String, Object> state) {
        List<InstalledMappingResponse> installedMappings = new ArrayList<>();
        for (Object value : (List<?>) state.get("installedMappings")) {
            Map<?, ?> mapping = (Map<?, ?>) value;
            installedMappings.add(new InstalledMappingResponse(
                    (String) mapping.get("id"), (String) mapping.get("sourcePath")));
        }
        List<String> scenarios = null;
        if (state.containsKey("scenarios")) {
            scenarios = new ArrayList<>();
            for (Object value : (List<?>) state.get("scenarios")) {
                scenarios.add((String) value);
            }
        }
        return new ScenarioLifecycleResponse((String) state.get("activeScenario"), installedMappings,
                (Boolean) state.get("cleanupRequired"), scenarios);
    }

    public String getActiveScenario() {
        return activeScenario;
    }

    public List<InstalledMappingResponse> getInstalledMappings() {
        return installedMappings;
    }

    public boolean isCleanupRequired() {
        return cleanupRequired;
    }

    public List<String> getScenarios() {
        return scenarios;
    }
}
