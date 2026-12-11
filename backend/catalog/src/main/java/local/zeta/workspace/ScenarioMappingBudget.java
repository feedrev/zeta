package local.zeta.workspace;

/** Remaining bytes of one file category in a scenario read. */
public final class ScenarioMappingBudget {
    private final String limitName;
    private final long maxBytes;
    private long remainingBytes;

    public ScenarioMappingBudget(long maxBytes) {
        this("ZETA_MAX_SCENARIO_MAPPING_BYTES", maxBytes);
    }

    public static ScenarioMappingBudget forBodies(long maxBytes) {
        return new ScenarioMappingBudget("ZETA_MAX_SCENARIO_BODY_BYTES", maxBytes);
    }

    private ScenarioMappingBudget(String limitName, long maxBytes) {
        if (maxBytes < 1) throw new IllegalArgumentException(limitName + " must be positive");
        this.limitName = limitName;
        this.maxBytes = maxBytes;
        this.remainingBytes = maxBytes;
    }

    long remainingBytes() {
        return remainingBytes;
    }

    void checkSize(long bytes) {
        if (bytes > remainingBytes) {
            throw new WorkspaceException(WorkspaceErrorCode.SCENARIO_LIMIT_EXCEEDED,
                    "Scenario exceeds " + limitName + " (" + maxBytes + " bytes)");
        }
    }

    public void consume(long bytes) {
        checkSize(bytes);
        remainingBytes -= bytes;
    }
}
