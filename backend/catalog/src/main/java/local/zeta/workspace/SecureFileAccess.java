package local.zeta.workspace;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;

public final class SecureFileAccess {
    private SecureFileAccess() {}

    public static BasicFileAttributes checkedAttributes(Path path) throws IOException {
        Path current = path.getRoot();
        BasicFileAttributes attributes = Files.readAttributes(
                current, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);

        for (Path part : path) {
            if (!attributes.isDirectory())
                throw new NotDirectoryException(current.toString());

            current = current.resolve(part);
            attributes = Files.readAttributes(
                    current, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);

            if (attributes.isSymbolicLink())
                throw new WorkspaceException(
                        WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
        }

        return attributes;
    }

    public static SecureDirectoryStream<Path> openSecureDirectory(Path path) throws IOException {
        DirectoryStream<Path> opened = Files.newDirectoryStream(path.getRoot());
        if (!(opened instanceof SecureDirectoryStream)) {
            opened.close();
            throw new IOException("Secure directory operations are not supported");
        }
        SecureDirectoryStream<Path> current = (SecureDirectoryStream<Path>) opened;
        try {
            for (Path part : path) {
                BasicFileAttributes attributes = current.getFileAttributeView(part,
                        BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS).readAttributes();
                if (attributes.isSymbolicLink())
                    throw new WorkspaceException(
                            WorkspaceErrorCode.FORBIDDEN_PATH,
                            "Symbolic links are not allowed");
                SecureDirectoryStream<Path> next = current.newDirectoryStream(part, LinkOption.NOFOLLOW_LINKS);
                SecureDirectoryStream<Path> previous = current;
                current = next;
                previous.close();
            }
            SecureDirectoryStream<Path> result = current;
            current = null;
            return result;
        } finally {
            if (current != null) current.close();
        }
    }

    public static BasicFileAttributes readAttributes(SecureDirectoryStream<Path> directory, Path name) throws IOException {
        return directory.getFileAttributeView(name, BasicFileAttributeView.class,
                LinkOption.NOFOLLOW_LINKS).readAttributes();
    }

    public static BasicFileAttributes attributesIfPresent(SecureDirectoryStream<Path> directory, Path name) throws IOException {
        try {
            return readAttributes(directory, name);
        } catch (NoSuchFileException absent) {
            return null;
        }
    }

    public static void requireAbsent(SecureDirectoryStream<Path> parent, Path name) throws IOException {
        BasicFileAttributes attributes = attributesIfPresent(parent, name);
        if (attributes == null) return;
        if (attributes.isSymbolicLink()) throw new WorkspaceException(WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
        throw new WorkspaceException(WorkspaceErrorCode.ALREADY_EXISTS, "An object with this name already exists");
    }

    public static void requireDirectory(SecureDirectoryStream<Path> directory, Path name) throws IOException {
        checkType(directory, name, true);
    }

    public static void requireRegularFile(SecureDirectoryStream<Path> directory, Path name) throws IOException {
        checkType(directory, name, false);
    }

    private static void checkType(SecureDirectoryStream<Path> directory, Path name, boolean requireDirectory) throws IOException {
        BasicFileAttributes attributes = readAttributes(directory, name);
        if (attributes.isSymbolicLink()) throw new WorkspaceException(WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
        if (requireDirectory && !attributes.isDirectory()) {
            throw new WorkspaceException(WorkspaceErrorCode.NOT_DIRECTORY, "The requested object is not a directory");
        }
        if (!requireDirectory && !attributes.isRegularFile()) {
            throw new WorkspaceException(WorkspaceErrorCode.NOT_FILE, "The requested object is not a regular file");
        }
    }
}