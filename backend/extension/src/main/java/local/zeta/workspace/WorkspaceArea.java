package local.zeta.workspace;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

public class WorkspaceArea {
    private final Path root;
    private final boolean isScenario;

    protected WorkspaceArea(Path path, boolean isScenario) {
        root = configuredRoot(path);
        this.isScenario = isScenario;
    }

    public boolean isScenario() {
        return isScenario;
    }

    public static WorkspaceArea scenarios(Path root) {
        return new WorkspaceArea(root, true);
    }
    public static WorkspaceArea responses(Path root) {
        return new WorkspaceArea(root, false);
    }

    public Path getRoot() {
        return root;
    }

    private static Path configuredRoot(Path path) {
        if (path == null || !path.isAbsolute())
            throw new IllegalArgumentException("Workspace roots must be absolute paths");
        Path root = path.normalize();
        try {
            BasicFileAttributes attributes = SecureFileAccess.checkedAttributes(root);
            if (!attributes.isDirectory())
                throw new IllegalArgumentException("Workspace root is not a directory: " + root);
            try (DirectoryStream<Path> ignored = Files.newDirectoryStream(root)) {
                // Fail at startup when the configured root cannot be opened.
            }
            return root;
        } catch (IOException failure) {
            throw new IllegalArgumentException("Workspace root is not accessible: " + root, failure);
        }
    }
}
