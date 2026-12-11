package local.zeta.catalog;

import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceDeletion;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Temporary files and reversible moves for one synchronized stub operation. */
final class StubFileChanges {
    private final List<Path> stagingDirectories = new ArrayList<>();
    private final List<Path> retiredSources = new ArrayList<>();
    private final List<Move> moves = new ArrayList<>();

    Path prepare(Path target, CatalogFiles.DirectoryInitializer initializer) throws IOException {
        Path parent = target.getParent();
        Path directory = Files.createTempDirectory(parent, CatalogFiles.TEMPORARY_PREFIX);
        stagingDirectories.add(directory);
        Path item = directory.resolve("item");
        initializer.initialize(item);
        return item;
    }

    void publish(Path staged, Path target) throws IOException {
        move(staged, target);
    }

    void retire(Path source) throws IOException {
        Path temporary = source.resolveSibling(CatalogFiles.TEMPORARY_PREFIX + UUID.randomUUID());
        move(source, temporary);
        retiredSources.add(temporary);
    }

    private void move(Path source, Path target) throws IOException {
        CatalogFiles.moveEntry(source, target);
        moves.add(new Move(source, target));
    }

    void rollback(Throwable failure) {
        boolean incomplete = false;
        for (int i = moves.size() - 1; i >= 0; i--) {
            Move move = moves.get(i);
            try {
                CatalogFiles.moveEntry(move.target, move.source);
            } catch (IOException | RuntimeException undoFailure) {
                incomplete = true;
                failure.addSuppressed(undoFailure);
            }
        }
        if (incomplete) {
            // Keep staging and retired paths available if any restoration failed.
            throw new WorkspaceException(WorkspaceErrorCode.ROLLBACK_FAILED,
                    "The stub operation failed and some files could not be restored", failure);
        }
        CatalogFiles.rollbackCreation(failure, stagingDirectories.toArray(new Path[0]));
    }

    void cleanup(Path sourceBodyParent, Path bodyRoot) {
        WorkspaceException failure = null;
        List<Path> directories = new ArrayList<>(stagingDirectories);
        directories.addAll(retiredSources);
        for (Path path : directories) {
            try {
                WorkspaceDeletion.deleteTree(path);
            } catch (IOException | RuntimeException cleanupFailure) {
                failure = cleanupFailure(failure, cleanupFailure);
            }
        }
        if (sourceBodyParent != null) {
            try {
                pruneEmptyParents(sourceBodyParent, bodyRoot);
            } catch (IOException | RuntimeException cleanupFailure) {
                failure = cleanupFailure(failure, cleanupFailure);
            }
        }
        if (failure != null) throw failure;
    }

    private static void pruneEmptyParents(Path directory, Path root) throws IOException {
        if (!directory.startsWith(root)) {
            throw new IllegalArgumentException("The response cleanup path is outside the response root");
        }
        for (Path current = directory; !current.equals(root); current = current.getParent()) {
            try (SecureDirectoryStream<Path> parent = SecureFileAccess.openSecureDirectory(current.getParent())) {
                SecureFileAccess.requireDirectory(parent, current.getFileName());
                parent.deleteDirectory(current.getFileName());
            } catch (DirectoryNotEmptyException | NoSuchFileException end) {
                return;
            }
        }
    }

    private static WorkspaceException cleanupFailure(WorkspaceException previous, Throwable cause) {
        if (previous == null) {
            return new WorkspaceException(WorkspaceErrorCode.CLEANUP_FAILED,
                    "The stub operation was applied, but its cleanup failed", cause);
        }
        previous.addSuppressed(cause);
        return previous;
    }

    private static final class Move {
        private final Path source;
        private final Path target;

        private Move(Path source, Path target) {
            this.source = source;
            this.target = target;
        }
    }
}
