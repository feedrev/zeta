package local.zeta.workspace;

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
}
