package local.zeta.catalog;

import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceDeletion;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Set;
import java.util.UUID;

final class CatalogFiles {
    static final String TEMPORARY_PREFIX = ".zeta-";

    private CatalogFiles() {}

    @FunctionalInterface
    interface DirectoryInitializer {
        void initialize(Path directory) throws IOException;
    }

    static void publishDirectory(Path target, DirectoryInitializer initializer) throws IOException {
        Path parent = target.getParent();
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(parent)) {
            SecureFileAccess.requireAbsent(directory, target.getFileName());
            Path staging = Files.createTempDirectory(parent, TEMPORARY_PREFIX);
            try {
                initializer.initialize(staging);
                directory.move(staging.getFileName(), directory, target.getFileName());
            } catch (IOException | RuntimeException failure) {
                rollbackCreation(failure, staging);
                throw failure;
            }
        }
    }

    /** Finds the first path that needs publication, rejecting any collision before staging. */
    static Path firstAbsentPath(Path root, Path target) throws IOException {
        if (target.equals(root) || !target.startsWith(root)) {
            throw new IllegalArgumentException("Expected a path below the response root");
        }
        Path parent = root;
        for (Path name : root.relativize(target)) {
            Path current = parent.resolve(name);
            try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(parent)) {
                if (current.equals(target)) {
                    SecureFileAccess.requireAbsent(directory, name);
                    return current;
                }
                if (SecureFileAccess.attributesIfPresent(directory, name) == null) return current;
                SecureFileAccess.requireDirectory(directory, name);
            }
            parent = current;
        }
        throw new IllegalArgumentException("Expected a path below the response root");
    }

    static void rollbackCreation(Throwable failure, Path... paths) {
        boolean cleanupFailed = false;
        for (Path path : paths) {
            if (path == null) continue;
            try {
                WorkspaceDeletion.deleteTree(path);
            } catch (IOException | RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
                cleanupFailed = true;
            }
        }
        if (cleanupFailed) {
            throw new WorkspaceException(WorkspaceErrorCode.ROLLBACK_FAILED,
                    "Catalog creation failed and some files could not be removed during rollback", failure);
        }
    }

    static void moveDirectory(Path source, Path target) throws IOException {
        move(source, target, true);
    }

    static void moveEntry(Path source, Path target) throws IOException {
        move(source, target, false);
    }

    private static void move(Path source, Path target, boolean directory) throws IOException {
        try (SecureDirectoryStream<Path> from = SecureFileAccess.openSecureDirectory(source.getParent());
             SecureDirectoryStream<Path> to = SecureFileAccess.openSecureDirectory(target.getParent())) {
            Path name = source.getFileName();
            if (directory) {
                SecureFileAccess.requireDirectory(from, name);
            } else if (!SecureFileAccess.readAttributes(from, name).isDirectory()) {
                SecureFileAccess.requireRegularFile(from, name);
            }
            SecureFileAccess.requireAbsent(to, target.getFileName());
            from.move(name, to, target.getFileName());
        }
    }

    static void deleteDirectory(Path source) throws IOException {
        WorkspaceDeletion.validateTree(source);
        Path staging = source.resolveSibling(TEMPORARY_PREFIX + UUID.randomUUID());
        moveDirectory(source, staging);
        try {
            WorkspaceDeletion.deleteTree(staging);
        } catch (IOException | RuntimeException failure) {
            throw new WorkspaceException(WorkspaceErrorCode.CLEANUP_FAILED,
                    "The object was removed, but cleanup of its temporary directory failed", failure);
        }
    }

    static void copyDirectory(Path source, Path target) throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(source)) {
            publishDirectory(target, staging -> copyContents(directory, staging));
        }
    }

    private static void copyContents(SecureDirectoryStream<Path> directory, Path target) throws IOException {
        try {
            for (Path child : directory) {
                Path name = child.getFileName();
                if (name.toString().startsWith(TEMPORARY_PREFIX)) continue;
                Path destination = target.resolve(name);
                BasicFileAttributes attributes = SecureFileAccess.readAttributes(directory, name);
                if (attributes.isDirectory()) {
                    try (SecureDirectoryStream<Path> nested = directory.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                        Files.createDirectory(destination);
                        copyContents(nested, destination);
                    }
                } else if (attributes.isRegularFile()) {
                    try (InputStream input = Channels.newInputStream(directory.newByteChannel(name,
                            Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)))) {
                        Files.copy(input, destination);
                    }
                } else {
                    throw new WorkspaceException(attributes.isSymbolicLink()
                            ? WorkspaceErrorCode.FORBIDDEN_PATH : WorkspaceErrorCode.NOT_FILE,
                            "Only regular files and directories can be copied");
                }
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
    }
}
