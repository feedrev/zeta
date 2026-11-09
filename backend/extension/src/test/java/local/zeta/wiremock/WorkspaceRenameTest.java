package local.zeta.wiremock;

import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.Permission;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;
import local.zeta.workspace.WorkspaceService;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class WorkspaceRenameTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private Path scenarios;
    private Path responses;
    private WorkspaceService workspace;

    @Before public void setup() throws Exception {
        scenarios = temporary.newFolder("scenarios").toPath();
        responses = temporary.newFolder("responses").toPath();
        workspace = new WorkspaceService(scenarios, responses, 64);
    }

    private Path root(String area) {
        return area.equals("scenarios") ? scenarios : responses;
    }

    private String rename(String area, String path, String newName) {
        return area.equals("scenarios") ? workspace.renameScenarioObject(path, newName)
                : workspace.renameResponseObject(path, newName);
    }

    private Path content(Path source, boolean directory) {
        return directory ? source.resolve("deep/body.bin") : source;
    }

    private void createSource(Path source, boolean directory, String text) throws IOException {
        if (directory) Files.createDirectories(source.resolve("deep/empty"));
        Files.writeString(content(source, directory), text);
    }

    @Test public void filesAndDirectoriesMoveWithinTheirParentWithoutChangingContentOrIdentity() throws Exception {
        for (String area : List.of("scenarios", "responses")) {
            Path parent = Files.createDirectory(root(area).resolve("parent"));
            for (boolean directory : List.of(false, true)) {
                String oldName = directory ? "old-directory" : "old-file";
                String newName = directory ? "new-directory" : "new-file";
                Path source = parent.resolve(oldName);
                createSource(source, directory, "\uFEFFж\r\n");
                Object key = Files.readAttributes(source, BasicFileAttributes.class).fileKey();
                assertEquals("parent/" + newName, rename(area, "parent/" + oldName, newName));
                Path target = parent.resolve(newName);
                assertFalse(Files.exists(source));
                assertEquals(key, Files.readAttributes(target, BasicFileAttributes.class).fileKey());
                assertArrayEquals("\uFEFFж\r\n".getBytes(StandardCharsets.UTF_8), Files.readAllBytes(content(target, directory)));
                if (directory) assertTrue(Files.isDirectory(target.resolve("deep/empty")));
            }
        }
    }

    @Test public void existingFileDirectoryAndSameNameTargetsAreNeverReplacedByApiOperations() throws Exception {
        for (String area : List.of("scenarios", "responses")) {
            Path root = root(area);
            Files.writeString(root.resolve("source-file"), "source bytes");
            createSource(root.resolve("source-directory"), true, "source child");
            Files.writeString(root.resolve("target-file"), "target bytes");
            createSource(root.resolve("target-directory"), true, "target child");
            Files.createDirectory(root.resolve("target-empty"));
            for (String source : List.of("source-file", "source-directory")) {
                Object sourceKey = Files.readAttributes(root.resolve(source), BasicFileAttributes.class).fileKey();
                for (String target : List.of("target-file", "target-directory", "target-empty", source)) {
                    Object targetKey = Files.readAttributes(root.resolve(target), BasicFileAttributes.class).fileKey();
                    WorkspaceException failure = assertThrows(WorkspaceException.class, () -> rename(area, source, target));
                    assertEquals(WorkspaceErrorCode.ALREADY_EXISTS, failure.getProblem());
                    assertEquals(sourceKey, Files.readAttributes(root.resolve(source), BasicFileAttributes.class).fileKey());
                    assertEquals(targetKey, Files.readAttributes(root.resolve(target), BasicFileAttributes.class).fileKey());
                }
            }
            assertEquals("source bytes", Files.readString(root.resolve("source-file")));
            assertEquals("source child", Files.readString(root.resolve("source-directory/deep/body.bin")));
            assertEquals("target bytes", Files.readString(root.resolve("target-file")));
            assertEquals("target child", Files.readString(root.resolve("target-directory/deep/body.bin")));
            try (var entries = Files.list(root.resolve("target-empty"))) { assertEquals(0L, entries.count()); }
        }
    }

    @Test public void sourceTargetAndParentLinksAreRejectedWithoutChangingTheirTargets() throws Exception {
        for (String area : List.of("scenarios", "responses")) {
            Path root = root(area);
            Path outside = temporary.newFolder(area + "-outside-links").toPath();
            Path external = Files.writeString(outside.resolve("external"), "outside bytes");
            Files.writeString(root.resolve("source"), "source bytes");
            Files.createSymbolicLink(root.resolve("file-link"), external);
            Files.createSymbolicLink(root.resolve("parent-link"), outside);
            Files.createSymbolicLink(root.resolve("dangling"), outside.resolve("missing"));
            for (String source : List.of("file-link", "parent-link", "parent-link/external", "dangling")) {
                assertEquals(WorkspaceErrorCode.FORBIDDEN_PATH,
                        assertThrows(WorkspaceException.class, () -> rename(area, source, "renamed")).getProblem());
            }
            for (String target : List.of("file-link", "parent-link", "dangling")) {
                assertEquals(WorkspaceErrorCode.FORBIDDEN_PATH,
                        assertThrows(WorkspaceException.class, () -> rename(area, "source", target)).getProblem());
                assertTrue(Files.isSymbolicLink(root.resolve(target)));
            }
            assertEquals("outside bytes", Files.readString(external));
            assertEquals("source bytes", Files.readString(root.resolve("source")));
            assertFalse(Files.exists(outside.resolve("renamed")));
        }
    }

    private void renameWithReplacedParent(boolean directory) throws Exception {
        for (String area : List.of("scenarios", "responses")) {
            Path root = root(area);
            Path parent = Files.createDirectory(root.resolve("parent"));
            Path source = parent.resolve("source");
            createSource(source, directory, "inside bytes");
            Path saved = root.resolve("saved-parent");
            Path outside = temporary.newFolder(area + "-outside-parent").toPath();
            Path externalSource = outside.resolve("source");
            createSource(externalSource, directory, "outside bytes");
            AtomicBoolean replaced = new AtomicBoolean();
            SecurityManager previous = System.getSecurityManager();
            try {
                System.setSecurityManager(new SecurityManager() {
                    @Override public void checkPermission(Permission permission) {
                        if (previous != null) previous.checkPermission(permission);
                    }
                    @Override public void checkWrite(String file) {
                        if (source.toString().equals(file) && replaced.compareAndSet(false, true)) {
                            try {
                                Files.move(parent, saved);
                                Files.createSymbolicLink(parent, outside);
                            } catch (IOException failure) {
                                throw new AssertionError("Parent replacement failed", failure);
                            }
                        }
                        if (previous != null) previous.checkWrite(file);
                    }
                });
                assertEquals("parent/renamed", rename(area, "parent/source", "renamed"));
                assertTrue(replaced.get());
                assertFalse(Files.exists(saved.resolve("source")));
                assertEquals("inside bytes", Files.readString(content(saved.resolve("renamed"), directory)));
                assertEquals("outside bytes", Files.readString(content(externalSource, directory)));
                assertFalse(Files.exists(outside.resolve("renamed")));
            } finally {
                System.setSecurityManager(previous);
                if (Files.isSymbolicLink(parent)) Files.delete(parent);
                if (Files.exists(saved)) Files.move(saved, parent);
            }
            assertEquals("inside bytes", Files.readString(content(parent.resolve("renamed"), directory)));
        }
    }

    @Test public void replacedParentDoesNotRedirectFileRenameOutsideEitherArea() throws Exception {
        renameWithReplacedParent(false);
    }

    @Test public void replacedParentDoesNotRedirectDirectoryRenameOutsideEitherArea() throws Exception {
        renameWithReplacedParent(true);
    }

    @Test public void scenarioMappingsAndTopologyRulesRemainScopedToScenarioArea() throws Exception {
        Files.createDirectories(scenarios.resolve("scenario/mappings/deep"));
        Files.writeString(scenarios.resolve("scenario/mappings/deep/keep.json"), "keep bytes");
        for (String target : List.of("renamed", "mappings")) {
            assertEquals(WorkspaceErrorCode.INVALID_PATH, assertThrows(WorkspaceException.class,
                    () -> workspace.renameScenarioObject("scenario/mappings", target)).getProblem());
        }
        Files.createDirectory(scenarios.resolve("candidate"));
        assertEquals(WorkspaceErrorCode.INVALID_PATH, assertThrows(WorkspaceException.class,
                () -> workspace.renameScenarioObject("candidate", "mappings")).getProblem());
        assertEquals("keep bytes", Files.readString(scenarios.resolve("scenario/mappings/deep/keep.json")));
        assertTrue(Files.isDirectory(scenarios.resolve("candidate")));
        assertFalse(Files.exists(scenarios.resolve("mappings")));
        Files.createDirectory(responses.resolve("mappings"));
        assertEquals("ordinary", workspace.renameResponseObject("mappings", "ordinary"));
        assertTrue(Files.isDirectory(responses.resolve("ordinary")));
    }
}
