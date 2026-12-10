package local.zeta.workspace;

import java.nio.file.Path;
import java.util.Map;

public class WorkspaceEnvironment {
    public static final int DEFAULT_MAX_FILE_BYTES = 2 * 1024 * 1024;

    public static int maxFileBytes(Map<String, String> environment) {
        return Integer.parseInt(environment.getOrDefault("ZETA_MAX_FILE_BYTES",
                Integer.toString(DEFAULT_MAX_FILE_BYTES)));
    }

    public static int maxScenarioMappings(Map<String, String> environment) {
        return Integer.parseInt(environment.getOrDefault("ZETA_MAX_SCENARIO_MAPPINGS", "100"));
    }

    public static long maxScenarioMappingBytes(Map<String, String> environment) {
        return Long.parseLong(environment.getOrDefault("ZETA_MAX_SCENARIO_MAPPING_BYTES", "20971520"));
    }

    public static long maxScenarioBodyBytes(Map<String, String> environment) {
        return Long.parseLong(environment.getOrDefault("ZETA_MAX_SCENARIO_BODY_BYTES", "20971520"));
    }

    public static WorkspaceService fromEnvironment(Map<String, String> environment) {
        try {
            int limit = maxFileBytes(environment);
            int mappings = maxScenarioMappings(environment);
            long mappingBytes = maxScenarioMappingBytes(environment);
            Path scenariosRoot = rootPath(environment, "ZETA_SCENARIOS_ROOT", "/opt/zeta/workspace/scenarios");
            Path responsesRoot = rootPath(environment, "ZETA_RESPONSES_ROOT", "/opt/zeta/workspace/__files");
            return new WorkspaceService(scenariosRoot, responsesRoot, limit, mappings, mappingBytes);
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("Invalid Zeta workspace configuration: " + failure.getMessage(), failure);
        }
    }

    private static Path rootPath(Map<String, String> environment, String name, String defaultValue) {
        String value = environment.getOrDefault(name, defaultValue);
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return Path.of(value);
    }
}
