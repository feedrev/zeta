package local.zeta.workspace;

/** Actual JSON bytes remaining in one activation; never shared with individual file edits. */
public final class ScenarioMappingBudget {
    private final long maxBytes;
    private long remainingBytes;

    public ScenarioMappingBudget(long maxBytes) {
        if (maxBytes < 1) throw new IllegalArgumentException("Scenario mapping byte limit must be positive");
        this.maxBytes = maxBytes;
        this.remainingBytes = maxBytes;
    }

    long remainingBytes() {
        return remainingBytes;
    }

    void consume(int bytes) {
        if (bytes > remainingBytes) {
            throw new WorkspaceException(WorkspaceErrorCode.SCENARIO_LIMIT_EXCEEDED,
                    "Scenario exceeds ZETA_MAX_SCENARIO_MAPPING_BYTES (" + maxBytes + " bytes)");
        }
        remainingBytes -= bytes;
    }
}
