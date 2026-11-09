package local.zeta.workspace;

import java.io.IOException;
import java.nio.file.AccessMode;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;

public final class WorkspaceDeletion {
    private WorkspaceDeletion() {}

    public static Path targetForDeletion(WorkspaceArea area, String relativePath) {
        Path target = WorkspacePaths.targetPath(area.getRoot(), relativePath, false);
        for (String part : relativePath.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..")) {
                throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "A non-empty object name is required in every path component");
            }
        }
        return target;
    }

    public static void validateTree(Path target) throws IOException {
        // Complete validation before any entry is removed.
        walkTree(target, false);
    }

    public static void deleteTree(Path target) throws IOException {
        // Reopen safely and recheck every entry; preflight is not a filesystem snapshot.
        walkTree(target, true);
    }

    private static void walkTree(Path target, boolean delete) throws IOException {
        try (SecureDirectoryStream<Path> parent = SecureFileAccess.openSecureDirectory(target.getParent())) {
            walkEntry(parent, target.getFileName(), target, delete);
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
    }

    private static void walkEntry(SecureDirectoryStream<Path> parent, Path name, Path path,
                                  boolean delete) throws IOException {
        BasicFileAttributes attributes = parent.getFileAttributeView(name, BasicFileAttributeView.class,
                LinkOption.NOFOLLOW_LINKS).readAttributes();
        checkDeleteEntry(path, attributes);
        if (attributes.isDirectory()) {
            try (SecureDirectoryStream<Path> directory = parent.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                for (Path child : directory) {
                    Path childName = child.getFileName();
                    walkEntry(directory, childName, path.resolve(childName), delete);
                }
            }
            if (delete) parent.deleteDirectory(name);
        } else if (delete) {
            parent.deleteFile(name);
        }
    }

    private static void checkDeleteEntry(Path path, BasicFileAttributes attributes) throws IOException {
        if (attributes.isSymbolicLink()) throw new WorkspaceException(WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
        if (!attributes.isRegularFile() && !attributes.isDirectory()) {
            throw new WorkspaceException(WorkspaceErrorCode.NOT_FILE, "The requested object is not a regular file or directory");
        }
        // Keep the existing access precheck. Traversal and deletion use only open-directory-relative names.
        path.getFileSystem().provider().checkAccess(path.getParent(), AccessMode.WRITE, AccessMode.EXECUTE);
    }
}
