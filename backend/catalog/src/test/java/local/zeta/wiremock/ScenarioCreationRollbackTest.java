package local.zeta.wiremock;

import static org.junit.Assert.*;

import java.io.IOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Permission;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import local.zeta.workspace.WorkspaceService;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;
import org.junit.rules.TemporaryFolder;

public class ScenarioCreationRollbackTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private Path scenarios;
    private Path responses;
    private WorkspaceService workspace;

    @Before public void setup() throws Exception {
        scenarios = temporary.newFolder("scenarios").toPath();
        responses = temporary.newFolder("responses").toPath();
        workspace = new WorkspaceService(scenarios, responses, 64);
    }

    private SecurityException failMappingsCreation(String path, ThrowingRunnable beforeFailure,
                                                   Consumer<String> onDelete) {
        Path mappings = scenarios.resolve(path).resolve("mappings");
        SecurityException original = new SecurityException("Injected mappings creation failure");
        AtomicInteger attempts = new AtomicInteger();
        SecurityManager previous = System.getSecurityManager();
        try {
            System.setSecurityManager(new SecurityManager() {
                @Override public void checkPermission(Permission permission) {
                    if (previous != null) previous.checkPermission(permission);
                }
                @Override public void checkWrite(String file) {
                    if (mappings.toString().equals(file)) {
                        attempts.incrementAndGet();
                        try { beforeFailure.run(); }
                        catch (Throwable failure) { throw new AssertionError("Fixture mutation failed", failure); }
                        throw original;
                    }
                    if (previous != null) previous.checkWrite(file);
                }
                @Override public void checkDelete(String file) {
                    onDelete.accept(file);
                    if (previous != null) previous.checkDelete(file);
                }
            });
            SecurityException failure = assertThrows(SecurityException.class,
                    () -> workspace.createScenarioObject(path, "scenario"));
            assertSame(original, failure);
            assertEquals(1, attempts.get());
            return failure;
        } finally {
            System.setSecurityManager(previous);
        }
    }

    @Test public void successfulCreationKeepsScenarioAndEmptyMappingsAtRootAndNestedPaths() throws Exception {
        Files.createDirectories(scenarios.resolve("team/deep"));
        Files.writeString(responses.resolve("keep.txt"), "response bytes");
        for (String path : List.of("root-scenario", "team/deep/scenario")) {
            workspace.createScenarioObject(path, "scenario");
            assertTrue(Files.isDirectory(scenarios.resolve(path)));
            Path mappings = scenarios.resolve(path).resolve("mappings");
            assertTrue(Files.isDirectory(mappings));
            try (var children = Files.list(mappings)) { assertEquals(0L, children.count()); }
        }
        assertEquals(List.of("root-scenario", "team/deep/scenario"), workspace.listScenarios());
        assertEquals("response bytes", Files.readString(responses.resolve("keep.txt")));
    }

    @Test public void mappingsFailureRemovesOnlyEmptyScenarioAndPreservesOriginalError() throws Exception {
        Path parent = Files.createDirectories(scenarios.resolve("team/deep"));
        Path neighbor = Files.writeString(parent.resolve("keep.txt"), "neighbor bytes");
        Path target = parent.resolve("scenario");
        AtomicInteger cleanupAttempts = new AtomicInteger();
        SecurityException failure = failMappingsCreation("team/deep/scenario", () -> {}, file -> {
            assertEquals(target.toString(), file);
            cleanupAttempts.incrementAndGet();
        });
        assertEquals(0, failure.getSuppressed().length);
        assertEquals(1, cleanupAttempts.get());
        assertFalse(Files.exists(target));
        assertTrue(Files.isDirectory(parent));
        assertEquals("neighbor bytes", Files.readString(neighbor));
    }

    @Test public void failedRollbackIsSuppressedAndNeverReplacesOriginalErrorOrRetries() throws Exception {
        Path target = scenarios.resolve("scenario");
        SecurityException cleanup = new SecurityException("Injected rollback failure");
        AtomicInteger cleanupAttempts = new AtomicInteger();
        SecurityException failure = failMappingsCreation("scenario", () -> {}, file -> {
            assertEquals(target.toString(), file);
            cleanupAttempts.incrementAndGet();
            throw cleanup;
        });
        assertEquals(1, cleanupAttempts.get());
        assertArrayEquals(new Throwable[] {cleanup}, failure.getSuppressed());
        assertTrue(Files.isDirectory(target));
        assertFalse(Files.exists(target.resolve("mappings")));
        try (var children = Files.list(target)) { assertEquals(0L, children.count()); }
    }

    @Test public void rollbackDoesNotRecursivelyRemoveNonemptyScenario() throws Exception {
        Path target = scenarios.resolve("scenario");
        Path keep = target.resolve("keep.txt");
        SecurityException failure = failMappingsCreation("scenario",
                () -> Files.writeString(keep, "preserve concurrent data"), file -> {});
        assertEquals(1, failure.getSuppressed().length);
        assertTrue(failure.getSuppressed()[0] instanceof DirectoryNotEmptyException);
        assertEquals("preserve concurrent data", Files.readString(keep));
        assertFalse(Files.exists(target.resolve("mappings")));
    }

    @Test public void rollbackDoesNotDeleteReplacementFileOrSymbolicLink() throws Exception {
        Path outside = temporary.newFolder("outside-replacement").toPath();
        Path keep = Files.writeString(outside.resolve("keep.txt"), "outside bytes");
        for (boolean link : List.of(false, true)) {
            String path = link ? "replacement-link" : "replacement-file";
            Path target = scenarios.resolve(path);
            SecurityException failure = failMappingsCreation(path, () -> {
                Files.delete(target);
                if (link) Files.createSymbolicLink(target, outside);
                else Files.writeString(target, "replacement bytes");
            }, file -> {});
            assertEquals(1, failure.getSuppressed().length);
            assertTrue(failure.getSuppressed()[0] instanceof IOException);
            if (link) assertTrue(Files.isSymbolicLink(target));
            else assertEquals("replacement bytes", Files.readString(target));
            assertEquals("outside bytes", Files.readString(keep));
        }
    }

    @Test public void rollbackUsesOpenedParentAfterItsPathIsReplacedByLink() throws Exception {
        Path parent = Files.createDirectory(scenarios.resolve("team"));
        Path moved = scenarios.resolve("saved-team");
        Path outside = temporary.newFolder("outside-parent").toPath();
        Path externalScenario = Files.createDirectory(outside.resolve("scenario"));
        Path keep = Files.writeString(outside.resolve("keep.txt"), "outside bytes");
        AtomicInteger cleanupAttempts = new AtomicInteger();
        try {
            SecurityException failure = failMappingsCreation("team/scenario", () -> {
                Files.move(parent, moved);
                Files.createSymbolicLink(parent, outside);
            }, file -> {
                assertEquals(parent.resolve("scenario").toString(), file);
                cleanupAttempts.incrementAndGet();
            });
            assertEquals(0, failure.getSuppressed().length);
            assertEquals(1, cleanupAttempts.get());
            assertFalse(Files.exists(moved.resolve("scenario")));
            assertTrue(Files.isDirectory(externalScenario));
            assertEquals("outside bytes", Files.readString(keep));
            try (var children = Files.list(externalScenario)) { assertEquals(0L, children.count()); }
        } finally {
            if (Files.isSymbolicLink(parent)) Files.delete(parent);
            if (Files.exists(moved)) Files.move(moved, parent);
        }
    }
}
