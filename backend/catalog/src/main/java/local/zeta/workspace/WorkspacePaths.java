package local.zeta.workspace;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class WorkspacePaths {
    private WorkspacePaths() {}

    public static Path resolve(Path root, String relativePath, boolean allowRoot) throws IOException {
        Path target = targetPath(root, relativePath, allowRoot);
        SecureFileAccess.checkedAttributes(target);
        return target;
    }

    public static Path targetPath(Path root, String relativePath, boolean allowRoot) {
        String value = relativePath == null ? "" : relativePath;

        if (!allowRoot && value.isEmpty())
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "A file path is required");

        if (value.indexOf('\\') >= 0 || value.matches("^[A-Za-z]:.*")
                || value.chars().anyMatch(Character::isISOControl)) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Only relative slash-separated paths are allowed");
        }

        Path relative;
        try {
            relative = root.getFileSystem().getPath(value);
        } catch (InvalidPathException failure) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Invalid relative path", failure);
        }

        if (relative.isAbsolute())
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Absolute paths are not allowed");

        for (Path part : relative) {
            if (part.toString().equals(".."))
                throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Parent path components are not allowed");
        }

        Path target = root.resolve(relative).normalize();

        if (!target.startsWith(root))
            throw new WorkspaceException(WorkspaceErrorCode.FORBIDDEN_PATH, "The path escapes the selected area");

        return target;
    }

    public static String slashPath(Path path) {
        List<String> parts = new ArrayList<>();
        for (Path part : path) {
            parts.add(part.toString());
        }
        return String.join("/", parts);
    }
}