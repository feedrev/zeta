package local.zeta.catalog;

import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceDeletion;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.file.AccessMode;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Set;
import java.util.UUID;

import static local.zeta.catalog.CatalogMutationException.Outcome.APPLIED;
import static local.zeta.catalog.CatalogMutationException.Outcome.UNCHANGED;
import static local.zeta.catalog.CatalogMutationException.Outcome.UNKNOWN;

final class CatalogFiles {
    static final String TEMPORARY_PREFIX = ".zeta-";

    private CatalogFiles() {}

    @FunctionalInterface
    interface DirectoryInitializer {
        void initialize(Path directory) throws IOException;
    }

    static void publishDirectory(Path target, DirectoryInitializer initializer) throws IOException {
        Path parent = target.getParent();
        boolean published = false;
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(parent)) {
            SecureFileAccess.requireAbsent(directory, target.getFileName());
            Path staging = Files.createTempDirectory(parent, TEMPORARY_PREFIX);
            try {
                initializer.initialize(staging);
                publishEntry(directory, staging, target);
                published = true;
            } catch (IOException | RuntimeException failure) {
                CatalogMutationException.Outcome outcome = CatalogMutationException.reportedOutcome(failure);
                if (outcome == null || outcome == UNCHANGED) {
                    rollbackCreation(failure, UNCHANGED, staging);
                }
                throw failure;
            }
        } catch (IOException | RuntimeException failure) {
            if (published) throw publicationFailure(failure);
            throw failure;
        }
    }

    static void publishEntry(SecureDirectoryStream<Path> directory, Path staging, Path target) throws IOException {
        boolean[] published = {false};
        try {
            moveAndRecord(directory, directory, staging, target, () -> published[0] = true);
        } catch (IOException | RuntimeException failure) {
            if (published[0]) throw publicationFailure(failure);
            throw failure;
        }
    }

    static CatalogMutationException publicationFailure(Throwable cause) {
        return new CatalogMutationException(WorkspaceErrorCode.CLEANUP_FAILED, APPLIED,
                "The Catalog object was published, but the filesystem reported an additional failure", cause);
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

    static void rollbackCreation(Throwable failure, CatalogMutationException.Outcome outcome, Path... paths) {
        boolean cleanupFailed = false;
        for (Path path : paths) {
            if (path == null) continue;
            try {
                WorkspaceDeletion.deleteTree(path);
            } catch (IOException | RuntimeException cleanupFailure) {
                if (cleanupFailure != failure) failure.addSuppressed(cleanupFailure);
                cleanupFailed = true;
            }
        }
        if (cleanupFailed) {
            throw new CatalogMutationException(WorkspaceErrorCode.ROLLBACK_FAILED, outcome,
                    "Catalog creation failed and some files could not be removed during rollback", failure);
        }
    }

    static void checkMoveParents(Path source, Path target) throws IOException {
        Path sourceParent = source.getParent();
        Path targetParent = target.getParent();
        var provider = source.getFileSystem().provider();
        provider.checkAccess(sourceParent, AccessMode.WRITE, AccessMode.EXECUTE);
        if (!sourceParent.equals(targetParent)) {
            provider.checkAccess(targetParent, AccessMode.WRITE, AccessMode.EXECUTE);
        }
    }

    static void moveDirectory(Path source, Path target) throws IOException {
        move(source, target, true, null);
    }

    static void moveDirectory(Path source, Path target, Runnable onMoved) throws IOException {
        move(source, target, true, onMoved);
    }

    static void moveEntry(Path source, Path target, Runnable onMoved) throws IOException {
        move(source, target, false, onMoved);
    }

    private static void move(Path source, Path target, boolean directory, Runnable onMoved) throws IOException {
        try (SecureDirectoryStream<Path> from = SecureFileAccess.openSecureDirectory(source.getParent());
             SecureDirectoryStream<Path> to = SecureFileAccess.openSecureDirectory(target.getParent())) {
            Path name = source.getFileName();
            if (directory) {
                SecureFileAccess.requireDirectory(from, name);
            } else if (!SecureFileAccess.readAttributes(from, name).isDirectory()) {
                SecureFileAccess.requireRegularFile(from, name);
            }
            SecureFileAccess.requireAbsent(to, target.getFileName());
            if (onMoved == null) {
                from.move(name, to, target.getFileName());
            } else {
                moveAndRecord(from, to, source, target, onMoved);
            }
        }
    }

    private static void moveAndRecord(SecureDirectoryStream<Path> from, SecureDirectoryStream<Path> to,
                                      Path source, Path target, Runnable onMoved) throws IOException {
        Path sourceName = source.getFileName();
        Path targetName = target.getFileName();
        BasicFileAttributes original = SecureFileAccess.readAttributes(from, sourceName);
        try {
            from.move(sourceName, to, targetName);
        } catch (IOException | RuntimeException failure) {
            BasicFileAttributes sourceAfter;
            BasicFileAttributes targetAfter;
            try {
                sourceAfter = SecureFileAccess.attributesIfPresent(from, sourceName);
                targetAfter = SecureFileAccess.attributesIfPresent(to, targetName);
            } catch (IOException | RuntimeException inspectionFailure) {
                if (inspectionFailure != failure) failure.addSuppressed(inspectionFailure);
                throw uncertainMove(source, target, failure);
            }
            if (sourceAfter == null && matchesEntry(original, targetAfter)) {
                onMoved.run();
            } else if (targetAfter != null || !matchesEntry(original, sourceAfter)) {
                throw uncertainMove(source, target, failure);
            }
            throw failure;
        }
        onMoved.run();
    }

    private static boolean matchesEntry(BasicFileAttributes original, BasicFileAttributes attributes) {
        return original.fileKey() != null && attributes != null
                && original.isDirectory() == attributes.isDirectory()
                && original.isRegularFile() == attributes.isRegularFile()
                && original.fileKey().equals(attributes.fileKey());
    }

    private static WorkspaceException uncertainMove(Path source, Path target, Throwable cause) {
        return new CatalogMutationException(WorkspaceErrorCode.ROLLBACK_FAILED, UNKNOWN,
                "Cannot determine whether the Catalog entry moved from " + source + " to " + target, cause);
    }

    static void validateOwnedDirectory(Path path) throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(path)) {
            for (Path entry : directory) {
                Path name = entry.getFileName();
                Path child = path.resolve(name);
                if (name.toString().startsWith(TEMPORARY_PREFIX)) {
                    throw new WorkspaceException(WorkspaceErrorCode.FORBIDDEN_PATH,
                            "Unowned temporary entry at " + child);
                }
                BasicFileAttributes attributes = SecureFileAccess.readAttributes(directory, name);
                if (attributes.isDirectory()) {
                    validateOwnedDirectory(child);
                } else {
                    SecureFileAccess.requireRegularFile(directory, name);
                }
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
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

    static void stageDirectoryCopy(Path source, Path target) throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(source)) {
            Files.createDirectory(target);
            copyContents(directory, target);
        }
    }

    private static void copyContents(SecureDirectoryStream<Path> directory, Path target) throws IOException {
        try {
            for (Path child : directory) {
                Path name = child.getFileName();
                if (name.toString().startsWith(TEMPORARY_PREFIX)) {
                    throw new WorkspaceException(WorkspaceErrorCode.DAMAGED_SCENARIO,
                            "Unowned temporary entry in a directory being copied: " + name);
                }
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
