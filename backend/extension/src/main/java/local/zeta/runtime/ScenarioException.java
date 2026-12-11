package local.zeta.runtime;

import local.zeta.workspace.WorkspaceException;
import java.util.LinkedHashMap;
import java.util.Map;

public final class ScenarioException extends RuntimeException {
    private final ScenarioErrorCode code;
    private final ScenarioFailurePhase phase;
    private final Map<String, Object> fileResult;
    private final Map<String, Object> state;

    ScenarioException(ScenarioErrorCode code, ScenarioFailurePhase phase, String message,
                      Map<String, Object> fileResult, Map<String, Object> state, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.phase = phase;
        this.state = state;
        this.fileResult = new LinkedHashMap<>(fileResult);
    }

    public ScenarioErrorCode getCode() {
        return code;
    }

    /** The failed phase, or null when the operation does not report a phase. */
    public ScenarioFailurePhase getPhase() {
        return phase;
    }

    public Map<String, Object> getState() {
        return state;
    }

    /**
     * The partial file result. A fileWarning records a confirmed publication independently of this exception's cause.
     * A present saved or changed key with a null value records an unknown outcome.
     */
    public Map<String, Object> getFileResult() {
        return new LinkedHashMap<>(fileResult);
    }

    public WorkspaceException getFileFailure() {
        return getCause() instanceof WorkspaceException ? (WorkspaceException) getCause() : null;
    }
}
