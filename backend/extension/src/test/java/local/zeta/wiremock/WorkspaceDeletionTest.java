package local.zeta.wiremock;

import static org.junit.Assert.*;

import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import local.zeta.workspace.WorkspaceDeletion;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;
import org.junit.Rule;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;
import org.junit.rules.TemporaryFolder;

public class WorkspaceDeletionTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    private void forbidden(ThrowingRunnable operation) {
        assertEquals(WorkspaceErrorCode.FORBIDDEN_PATH,
                assertThrows(WorkspaceException.class, operation).getProblem());
    }

    @Test public void bothPassesRejectParentLinksIntroducedAfterPreflight() throws Exception {
        for (String area : List.of("scenarios", "responses")) {
            Path root = temporary.newFolder(area).toPath();
            Path outside = temporary.newFolder(area + "-outside").toPath();
            Path target = Files.createDirectories(root.resolve("parent/target/deep")).getParent();
            Files.writeString(target.resolve("deep/inside.txt"), "inside");
            Path external = Files.createDirectories(outside.resolve("target/deep")).resolve("inside.txt");
            Files.writeString(external, "outside");
            WorkspaceDeletion.validateTree(target);
            Path parent = target.getParent();
            Path moved = root.resolve("saved-parent");
            Files.move(parent, moved);
            Files.createSymbolicLink(parent, outside);
            try {
                forbidden(() -> WorkspaceDeletion.validateTree(target));
                forbidden(() -> WorkspaceDeletion.deleteTree(target));
                assertEquals("outside", Files.readString(external));
                assertEquals("inside", Files.readString(moved.resolve("target/deep/inside.txt")));
                assertTrue(Files.isSymbolicLink(parent));
            } finally {
                Files.delete(parent);
                Files.move(moved, parent);
            }
            WorkspaceDeletion.deleteTree(target);
            assertFalse(Files.exists(target));
            assertEquals("outside", Files.readString(external));
        }
    }

    @Test public void deletePassRejectsFinalFileAndDirectoryLinksIntroducedAfterPreflight() throws Exception {
        for (String area : List.of("scenarios", "responses")) {
            Path root = temporary.newFolder(area).toPath();
            Path outside = temporary.newFolder(area + "-outside").toPath();
            Path external = Files.writeString(outside.resolve("keep.txt"), "outside");
            for (boolean directory : List.of(false, true)) {
                Path target = root.resolve(directory ? "directory" : "file");
                if (directory) Files.createDirectory(target);
                else Files.writeString(target, "inside");
                WorkspaceDeletion.validateTree(target);
                Path moved = target.resolveSibling(target.getFileName() + "-saved");
                Files.move(target, moved);
                Files.createSymbolicLink(target, directory ? outside : external);
                try {
                    forbidden(() -> WorkspaceDeletion.deleteTree(target));
                    assertTrue(Files.exists(moved));
                    assertTrue(Files.isSymbolicLink(target));
                    assertEquals("outside", Files.readString(external));
                } finally {
                    Files.delete(target);
                    Files.move(moved, target);
                }
            }
        }
    }

    @Test public void deletePassRejectsNestedLinksAddedAfterPreflightWithoutFollowingThem() throws Exception {
        for (String area : List.of("scenarios", "responses")) {
            Path root = temporary.newFolder(area).toPath();
            Path outside = temporary.newFolder(area + "-outside").toPath();
            Path target = Files.createDirectories(root.resolve("target/deep")).getParent();
            Files.writeString(target.resolve("deep/keep.txt"), "inside");
            Path external = Files.writeString(outside.resolve("keep.txt"), "outside");
            WorkspaceDeletion.validateTree(target);
            Path nested = target.resolve("deep");
            Path moved = root.resolve("saved-deep");
            Files.move(nested, moved);
            Files.createSymbolicLink(nested, outside);
            try {
                forbidden(() -> WorkspaceDeletion.deleteTree(target));
                assertEquals("outside", Files.readString(external));
                assertEquals("inside", Files.readString(moved.resolve("keep.txt")));
                assertTrue(Files.isSymbolicLink(nested));
            } finally {
                Files.delete(nested);
                Files.move(moved, nested);
            }
        }
    }

    @Test public void deletePassRechecksTypesAndReportsTargetsRemovedAfterPreflight() throws Exception {
        for (String area : List.of("scenarios", "responses")) {
            Path root = temporary.newFolder(area).toPath();
            Path target = Files.writeString(root.resolve("target"), "file at preflight");
            WorkspaceDeletion.validateTree(target);
            Files.delete(target);
            Files.createDirectories(target.resolve("deep/empty"));
            Files.write(target.resolve("deep/body.bin"), new byte[] {0, (byte) 0xff});
            WorkspaceDeletion.deleteTree(target);
            assertFalse(Files.exists(target));

            Files.createDirectory(target);
            WorkspaceDeletion.validateTree(target);
            Files.delete(target);
            Files.writeString(target, "now a file");
            WorkspaceDeletion.deleteTree(target);
            assertFalse(Files.exists(target));

            Files.writeString(target, "removed externally");
            WorkspaceDeletion.validateTree(target);
            Files.delete(target);
            assertThrows(NoSuchFileException.class, () -> WorkspaceDeletion.deleteTree(target));
        }
    }
}
