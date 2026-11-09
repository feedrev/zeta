package local.zeta.workspace;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;

public class WorkspaceException extends RuntimeException {
    private final WorkspaceErrorCode problem;

    public WorkspaceException(WorkspaceErrorCode problem, String message) {
        this(problem, message, null);
    }

    public WorkspaceException(WorkspaceErrorCode problem, String message, Throwable cause) {
        super(message, cause);
        this.problem = problem;
    }

    public static WorkspaceException fromIOException(IOException failure) {
        if (failure instanceof NoSuchFileException)
            return new WorkspaceException(WorkspaceErrorCode.NOT_FOUND, "The requested object was not found", failure);
        if (failure instanceof NotDirectoryException)
            return new WorkspaceException(WorkspaceErrorCode.NOT_DIRECTORY, "A path component is not a directory", failure);
        if (failure instanceof AccessDeniedException)
            return new WorkspaceException(WorkspaceErrorCode.ACCESS_DENIED, "Access to the requested object is denied", failure);
        return new WorkspaceException(WorkspaceErrorCode.IO_ERROR, "Unable to access the requested filesystem object", failure);
    }

    public WorkspaceErrorCode getProblem() {
        return problem;
    }
}
