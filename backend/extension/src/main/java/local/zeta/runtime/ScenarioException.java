package local.zeta.runtime;

import local.zeta.workspace.WorkspaceException;
import java.util.LinkedHashMap;
import java.util.Map;

public final class ScenarioException extends RuntimeException {
    private final ScenarioErrorCode code;
    private final Map<String, Object> fileResult;
    private final Map<String, Object> state;

    ScenarioException(ScenarioErrorCode code, String message, Map<String, Object> fileResult,
                      Map<String, Object> state, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.state = state;
        this.fileResult = new LinkedHashMap<>(fileResult);
    }

    public ScenarioErrorCode getCode() {
        return code;
    }

    public Map<String, Object> getState() {
        return state;
    }

    public Map<String, Object> getFileResult() {
        return new LinkedHashMap<>(fileResult);
    }

    public WorkspaceException getFileFailure() {
        return getCause() instanceof WorkspaceException ? (WorkspaceException) getCause() : null;
    }
}
