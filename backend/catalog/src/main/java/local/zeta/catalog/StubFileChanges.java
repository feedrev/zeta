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

import static local.zeta.catalog.CatalogMutationException.Outcome.APPLIED;
import static local.zeta.catalog.CatalogMutationException.Outcome.UNCHANGED;
import static local.zeta.catalog.CatalogMutationException.Outcome.UNKNOWN;

/** Temporary files and reversible moves for one synchronized Catalog operation. */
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
        CatalogFiles.moveEntry(source, target, () -> moves.add(new Move(source, target, false)));
    }

    void moveDirectory(Path source, Path target) throws IOException {
        CatalogFiles.moveDirectory(source, target, () -> moves.add(new Move(source, target, true)));
    }

    void retireDirectory(Path source) throws IOException {
        Path temporary = source.resolveSibling(CatalogFiles.TEMPORARY_PREFIX + UUID.randomUUID());
        moveDirectory(source, temporary);
        retiredSources.add(temporary);
    }

    void rollback(Throwable failure) {
        if (CatalogMutationException.reportedOutcome(failure) == UNKNOWN) return;
        boolean incomplete = false;
        boolean restoredWithError = false;
        for (int i = moves.size() - 1; i >= 0; i--) {
            Move move = moves.get(i);
            boolean[] restored = {false};
            try {
                Runnable onRestored = () -> restored[0] = true;
                if (move.directory) {
                    CatalogFiles.moveDirectory(move.target, move.source, onRestored);
                } else {
                    CatalogFiles.moveEntry(move.target, move.source, onRestored);
                }
            } catch (IOException | RuntimeException undoFailure) {
                if (undoFailure != failure) failure.addSuppressed(undoFailure);
                if (restored[0]) {
                    restoredWithError = true;
                } else if (move.directory || CatalogMutationException.reportedOutcome(undoFailure) == UNKNOWN) {
                    throw new CatalogMutationException(WorkspaceErrorCode.ROLLBACK_FAILED, UNKNOWN,
                            "Could not confirm restoration from " + move.target + " to " + move.source, failure);
                } else {
                    incomplete = true;
                }
            }
        }
        if (incomplete) {
            // Keep staging and retired paths available if any restoration failed.
            throw new CatalogMutationException(WorkspaceErrorCode.ROLLBACK_FAILED, UNKNOWN,
                    "The Catalog operation failed and some files could not be restored", failure);
        }
        CatalogFiles.rollbackCreation(failure, UNCHANGED, stagingDirectories.toArray(new Path[0]));
        if (restoredWithError) {
            throw new CatalogMutationException(WorkspaceErrorCode.ROLLBACK_FAILED, UNCHANGED,
                    "The Catalog objects were restored despite a filesystem error during rollback", failure);
        }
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
            return new CatalogMutationException(WorkspaceErrorCode.CLEANUP_FAILED, APPLIED,
                    "The Catalog operation was applied, but its cleanup failed", cause);
        }
        previous.addSuppressed(cause);
        return previous;
    }

    private static final class Move {
        private final Path source;
        private final Path target;
        private final boolean directory;

        private Move(Path source, Path target, boolean directory) {
            this.source = source;
            this.target = target;
            this.directory = directory;
        }
    }
}
