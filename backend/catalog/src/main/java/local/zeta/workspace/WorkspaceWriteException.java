package local.zeta.workspace;

import java.io.IOException;

/** Reports a failed write after the atomic replacement was attempted. */
public final class WorkspaceWriteException extends WorkspaceException {
    private final boolean published;

    WorkspaceWriteException(boolean published, Exception cause) {
        super(errorCode(cause), published ? "The file replacement completed despite a filesystem error"
                : "The outcome of the file replacement is unknown", cause);
        this.published = published;
    }

    public boolean isPublished() {
        return published;
    }

    private static WorkspaceErrorCode errorCode(Exception cause) {
        if (cause instanceof WorkspaceException) return ((WorkspaceException) cause).getProblem();
        if (cause instanceof IOException) return WorkspaceException.fromIOException((IOException) cause).getProblem();
        return WorkspaceErrorCode.IO_ERROR;
    }
}
