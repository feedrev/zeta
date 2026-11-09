package local.zeta.wiremock;

import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import local.zeta.workspace.FileTreeEntry;
import local.zeta.workspace.WorkspaceService;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

public class WorkspaceServiceTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private Path scenarios;
    private Path responses;
    private WorkspaceService workspace;

    @Before public void setup() throws Exception {
        scenarios = temporary.newFolder("scenarios").toPath().toAbsolutePath();
        responses = temporary.newFolder("responses").toPath().toAbsolutePath();
        workspace = new WorkspaceService(scenarios, responses, 64);
    }

    private void expect(WorkspaceErrorCode problem, Runnable operation) {
        WorkspaceException failure = assertThrows(WorkspaceException.class, operation::run);
        assertEquals(problem, failure.getProblem());
    }

    private FileTreeEntry dir(String name, boolean scenario, List<FileTreeEntry> children) {
        return FileTreeEntry.directory(name, children, scenario);
    }

    private List<FileTreeEntry> children(List<FileTreeEntry> entries, String name) {
        return entries.stream().filter(entry -> entry.getName().equals(name)).findFirst().orElseThrow().getChildren();
    }

    private void deleteScenarioPath(String path) {
        synchronized (workspace) {
            var plan = workspace.planScenarioDeletion(path);
            workspace.executeScenarioDeletion(plan);
        }
    }

    @Test public void completeTreeIncludesDeepAndEmptyDirectoriesWithStableSorting() throws Exception {
        Files.createDirectories(scenarios.resolve("team/quote/mappings/auth"));
        Files.writeString(scenarios.resolve("team/quote/mappings/auth/z.json"), "binary content is irrelevant");
        Files.writeString(scenarios.resolve("team/quote/mappings/a.json"), "a");
        Files.createDirectory(scenarios.resolve("empty"));
        Files.writeString(scenarios.resolve("note.txt"), "note");
        FileTreeEntry auth = FileTreeEntry.directory("auth", List.of(FileTreeEntry.file("z.json")), false);
        FileTreeEntry mappings = FileTreeEntry.directory("mappings", List.of(auth, FileTreeEntry.file("a.json")), false);
        FileTreeEntry quote = FileTreeEntry.directory("quote", List.of(mappings), true);
        FileTreeEntry team = FileTreeEntry.directory("team", List.of(quote), false);
        List<FileTreeEntry> expected = List.of(
                FileTreeEntry.directory("empty", List.of(), false), team, FileTreeEntry.file("note.txt"));
        assertEquals(expected, workspace.readScenarioTree());
        assertEquals(expected, workspace.readScenarioTree());
        assertEquals(List.of(), workspace.readResponseTree());
    }

    @Test public void mappingsDescendantsAreNotScenariosAndResponsesNeverAre() throws Exception {
        Files.createDirectories(scenarios.resolve("group/s/mappings/nested/mappings"));
        FileTreeEntry nestedMappings = FileTreeEntry.directory("mappings", List.of(), false);
        FileTreeEntry nested = FileTreeEntry.directory("nested", List.of(nestedMappings), false);
        FileTreeEntry mappings = FileTreeEntry.directory("mappings", List.of(nested), false);
        FileTreeEntry scenario = FileTreeEntry.directory("s", List.of(mappings), true);
        assertEquals(List.of(FileTreeEntry.directory("group", List.of(scenario), false)), workspace.readScenarioTree());
        Files.createDirectories(responses.resolve("template/mappings"));
        assertEquals(List.of(FileTreeEntry.directory("template",
                List.of(FileTreeEntry.directory("mappings", List.of(), false)), false)), workspace.readResponseTree());
    }

    @Test public void aFileNamedMappingsDoesNotMakeAScenario() throws Exception {
        Files.createDirectory(scenarios.resolve("plain"));
        Files.writeString(scenarios.resolve("plain/mappings"), "");
        assertEquals(Boolean.FALSE, workspace.readScenarioTree().get(0).getIsScenario());
    }

    @Test public void treeReadsOnlyMetadataNotFileContentsOrEncoding() throws Exception {
        Files.createDirectories(responses.resolve("nested/deep"));
        Files.write(responses.resolve("nested/deep/binary.bin"), new byte[] {0, (byte) 0xff});
        Files.writeString(responses.resolve("large.txt"), "x".repeat(65));
        FileTreeEntry deep = FileTreeEntry.directory("deep", List.of(FileTreeEntry.file("binary.bin")), false);
        FileTreeEntry nested = FileTreeEntry.directory("nested", List.of(deep), false);
        assertEquals(List.of(nested, FileTreeEntry.file("large.txt")), workspace.readResponseTree());
    }

    @Test public void nestedLinkBackToRootIsRejectedRatherThanRecursed() throws Exception {
        Files.createDirectories(responses.resolve("nested/deep"));
        Files.createSymbolicLink(responses.resolve("nested/deep/loop"), responses);
        expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.readResponseTree());
    }

    @Test public void readsJsonXmlUnicodeBomAndEmptyFilesWithoutReformatting() throws Exception {
        for (Path root : List.of(scenarios, responses)) {
            Files.createDirectories(root.resolve("nested/deep"));
            for (String text : List.of("{\r\n  \"value\": 1\r\n}\r\n", "\ufeff<r>\u041f\u0440\u0438\u0432\u0435\u0442</r>\n", "", "{ invalid json")) {
                Path file = Files.writeString(root.resolve("nested/deep/body.txt"), text, StandardCharsets.UTF_8);
                var modified = Files.getLastModifiedTime(file);
                String actual = root.equals(scenarios) ? workspace.readScenarioFile("nested/deep/body.txt")
                        : workspace.readResponseFile("nested/deep/body.txt");
                assertEquals(text, actual);
                assertArrayEquals(text.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(file));
                assertEquals(modified, Files.getLastModifiedTime(file));
            }
        }
    }

    @Test public void readsFreshDiskContentAndKeepsTheAreasSeparate() throws Exception {
        Files.writeString(scenarios.resolve("same.txt"), "scenario");
        Files.writeString(responses.resolve("same.txt"), "response");
        assertEquals("scenario", workspace.readScenarioFile("same.txt"));
        assertEquals("response", workspace.readResponseFile("same.txt"));
        Files.writeString(responses.resolve("same.txt"), "updated");
        assertEquals("updated", workspace.readResponseFile("same.txt"));
    }

    @Test public void readsUseTheSameUtf8ByteLimitInBothAreas() throws Exception {
        for (String text : List.of("", "x".repeat(64), "ж".repeat(32), "\uFEFF" + "x".repeat(61))) {
            Files.writeString(scenarios.resolve("body.txt"), text, StandardCharsets.UTF_8);
            Files.writeString(responses.resolve("body.txt"), text, StandardCharsets.UTF_8);
            assertEquals(text, workspace.readScenarioFile("body.txt"));
            assertEquals(text, workspace.readResponseFile("body.txt"));
        }
        for (String text : List.of("x".repeat(65), "ж".repeat(33), "\uFEFF" + "x".repeat(62))) {
            Files.writeString(scenarios.resolve("body.txt"), text, StandardCharsets.UTF_8);
            Files.writeString(responses.resolve("body.txt"), text, StandardCharsets.UTF_8);
            expect(WorkspaceErrorCode.FILE_TOO_LARGE, () -> workspace.readScenarioFile("body.txt"));
            expect(WorkspaceErrorCode.FILE_TOO_LARGE, () -> workspace.readResponseFile("body.txt"));
            assertEquals(text, Files.readString(scenarios.resolve("body.txt")));
            assertEquals(text, Files.readString(responses.resolve("body.txt")));
        }
    }

    @Test public void defaultLimitIsTwoMiBForReadingAndWriting() throws Exception {
        WorkspaceService defaults = WorkspaceService.fromEnvironment(Map.of(
                "ZETA_SCENARIOS_ROOT", scenarios.toString(), "ZETA_RESPONSES_ROOT", responses.toString()));
        Path file = Files.writeString(responses.resolve("default.txt"), "");
        String text = "x".repeat(2 * 1024 * 1024);
        defaults.writeResponseFile("default.txt", text);
        assertEquals(text, defaults.readResponseFile("default.txt"));
        WorkspaceException writeFailure = assertThrows(WorkspaceException.class,
                () -> defaults.writeResponseFile("default.txt", text + "x"));
        assertEquals(WorkspaceErrorCode.FILE_TOO_LARGE, writeFailure.getProblem());
        assertEquals(text.length(), Files.size(file));
        Files.writeString(file, "x", java.nio.file.StandardOpenOption.APPEND);
        WorkspaceException readFailure = assertThrows(WorkspaceException.class,
                () -> defaults.readResponseFile("default.txt"));
        assertEquals(WorkspaceErrorCode.FILE_TOO_LARGE, readFailure.getProblem());
    }

    @Test public void rejectsInvalidUtf8AndBinaryControlsButAllowsTextWhitespace() throws Exception {
        for (byte[] bytes : List.of(new byte[] {(byte) 0xc3, 0x28}, new byte[] {65, 0, 66}, new byte[] {0x7f})) {
            Files.write(scenarios.resolve("body.bin"), bytes);
            Files.write(responses.resolve("body.bin"), bytes);
            expect(WorkspaceErrorCode.UNSUPPORTED_TEXT, () -> workspace.readScenarioFile("body.bin"));
            expect(WorkspaceErrorCode.UNSUPPORTED_TEXT, () -> workspace.readResponseFile("body.bin"));
        }
        for (Path root : List.of(scenarios, responses)) Files.writeString(root.resolve("body.txt"), "line\r\n\tend");
        assertEquals("line\r\n\tend", workspace.readScenarioFile("body.txt"));
        assertEquals("line\r\n\tend", workspace.readResponseFile("body.txt"));
    }

    @Test public void rejectsParentComponentsAbsoluteAndNonPortablePaths() {
        for (String path : List.of("../other", "a/../../b", "a/../b", "/etc/passwd", "C:/file", "C:\\file", "\\\\server\\file", "a\\b", "a\u0000b", "a\nb")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.readScenarioFile(path));
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.readResponseFile(path));
        }
    }

    @Test public void distinguishesMissingObjectsAndWrongObjectTypes() throws Exception {
        for (Path root : List.of(scenarios, responses)) {
            Files.writeString(root.resolve("file.txt"), "file");
            Files.createDirectory(root.resolve("folder"));
        }
        for (Function<String, String> read : List.<Function<String, String>>of(
                workspace::readScenarioFile, workspace::readResponseFile)) {
            expect(WorkspaceErrorCode.NOT_FOUND, () -> read.apply("missing"));
            expect(WorkspaceErrorCode.NOT_FOUND, () -> read.apply("missing/child"));
            expect(WorkspaceErrorCode.INVALID_PATH, () -> read.apply(""));
            expect(WorkspaceErrorCode.INVALID_PATH, () -> read.apply(null));
            expect(WorkspaceErrorCode.NOT_FILE, () -> read.apply("."));
            expect(WorkspaceErrorCode.NOT_FILE, () -> read.apply("folder"));
            expect(WorkspaceErrorCode.NOT_DIRECTORY, () -> read.apply("file.txt/child"));
        }
    }

    @Test public void configuredFilesystemRootIsStillRejectedAsAFileInBothAreas() {
        Path filesystemRoot = scenarios.getRoot();
        WorkspaceService rootScenarios = new WorkspaceService(filesystemRoot, responses, 64);
        WorkspaceService rootResponses = new WorkspaceService(scenarios, filesystemRoot, 64);
        expect(WorkspaceErrorCode.NOT_FILE, () -> rootScenarios.readScenarioFile("."));
        expect(WorkspaceErrorCode.NOT_FILE, () -> rootResponses.readResponseFile("."));
    }

    @Test public void refusesFileDirectoryAndDanglingLinksIncludingInListings() throws Exception {
        Path outside = temporary.newFolder("outside").toPath();
        Path secret = Files.writeString(outside.resolve("secret.txt"), "secret");
        for (Path root : List.of(scenarios, responses)) {
            Files.writeString(root.resolve("inside.txt"), "inside");
            Files.createSymbolicLink(root.resolve("file-link"), secret);
            Files.createSymbolicLink(root.resolve("dir-link"), outside);
            Files.createSymbolicLink(root.resolve("broken-link"), outside.resolve("missing"));
            Files.createSymbolicLink(root.resolve("inside-link"), root.resolve("inside.txt"));
            Files.createSymbolicLink(root.resolve("loop"), root);
        }
        for (String path : List.of("file-link", "dir-link/secret.txt", "broken-link", "inside-link", "loop/inside.txt")) {
            expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.readScenarioFile(path));
            expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.readResponseFile(path));
        }
        expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.readScenarioTree());
        expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.readResponseTree());
        assertEquals("secret", Files.readString(secret));
    }

    @Test public void readsRejectReplacedParentLinksAndRecoverInBothAreas() throws Exception {
        Path outside = temporary.newFolder("outside-parent").toPath();
        Files.createDirectory(outside.resolve("deep"));
        Path secret = Files.writeString(outside.resolve("deep/body.txt"), "outside secret");
        for (Path root : List.of(scenarios, responses)) {
            Path parent = Files.createDirectories(root.resolve("parent/deep")).getParent();
            Files.writeString(parent.resolve("deep/body.txt"), "original");
            Function<String, String> read = root.equals(scenarios)
                    ? workspace::readScenarioFile : workspace::readResponseFile;
            assertEquals("original", read.apply("parent/deep/body.txt"));
            Path moved = root.resolve("moved-parent");
            Files.move(parent, moved);
            Files.createSymbolicLink(parent, outside);
            try {
                expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> read.apply("parent/deep/body.txt"));
                assertEquals("outside secret", Files.readString(secret));
            } finally {
                Files.delete(parent);
                Files.move(moved, parent);
            }
            assertEquals("original", read.apply("parent/deep/body.txt"));
        }
    }

    @Test public void refusesSymlinkedMappingsDuringScenarioDetection() throws Exception {
        Files.createDirectory(scenarios.resolve("candidate"));
        Files.createSymbolicLink(scenarios.resolve("candidate/mappings"), responses);
        expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.readScenarioTree());
    }

    @Test public void missingOrReplacedRootIsNeverAnEmptySuccessfulListing() throws Exception {
        Files.delete(responses);
        assertThrows(IllegalArgumentException.class, () -> workspace.readResponseTree());
        Files.createSymbolicLink(responses, scenarios);
        expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.readResponseTree());
    }

    @Test public void rejectsInvalidConfigurationWithoutCreatingRoots() throws Exception {
        Path missing = temporary.getRoot().toPath().resolve("missing");
        WorkspaceService missingRoot = new WorkspaceService(scenarios, missing, 64);
        assertThrows(IllegalArgumentException.class, () -> missingRoot.readResponseTree());
        assertFalse(Files.exists(missing));
        WorkspaceService relativeRoot = new WorkspaceService(Path.of("relative"), responses, 64);
        assertThrows(IllegalArgumentException.class, () -> relativeRoot.readScenarioTree());
        assertThrows(IllegalArgumentException.class, () -> new WorkspaceService(scenarios, responses, 0));
        assertThrows(IllegalArgumentException.class, () -> new WorkspaceService(scenarios, responses, Integer.MAX_VALUE));
        Path link = temporary.getRoot().toPath().resolve("linked-root");
        Files.createSymbolicLink(link, responses);
        WorkspaceService linkedRoot = new WorkspaceService(scenarios, link, 64);
        expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> linkedRoot.readResponseTree());
    }

    @Test public void environmentRejectsBlankRootsAndValidatesTheLimit() throws Exception {
        Map<String, String> valid = Map.of("ZETA_SCENARIOS_ROOT", scenarios.toString(), "ZETA_RESPONSES_ROOT", responses.toString());
        assertNotNull(WorkspaceService.fromEnvironment(valid));
        for (String root : List.of("ZETA_SCENARIOS_ROOT", "ZETA_RESPONSES_ROOT")) {
            Map<String, String> settings = new java.util.HashMap<>(valid);
            for (String blank : List.of("", " ")) {
                settings.put(root, blank);
                assertThrows(IllegalArgumentException.class, () -> WorkspaceService.fromEnvironment(settings));
            }
        }
        for (String limit : List.of("", " ", "0", "-1", "abc", "1.5", "2147483647", "2147483648")) {
            Map<String, String> settings = new java.util.HashMap<>(valid);
            settings.put("ZETA_MAX_FILE_BYTES", limit);
            assertThrows(IllegalArgumentException.class, () -> WorkspaceService.fromEnvironment(settings));
        }

        Files.writeString(scenarios.resolve("source.txt"), "sc", StandardCharsets.UTF_8);
        Files.writeString(responses.resolve("source.txt"), "resp", StandardCharsets.UTF_8);
        Map<String, String> settings = new java.util.HashMap<>(valid);
        settings.put("ZETA_MAX_FILE_BYTES", "4");
        WorkspaceService configured = WorkspaceService.fromEnvironment(settings);
        assertEquals("sc", configured.readScenarioFile("source.txt"));
        assertEquals("resp", configured.readResponseFile("source.txt"));
        configured.writeResponseFile("source.txt", "жж");
        assertEquals("жж", Files.readString(responses.resolve("source.txt"), StandardCharsets.UTF_8));
        WorkspaceException failure = assertThrows(WorkspaceException.class,
                () -> configured.writeResponseFile("source.txt", "жжж"));
        assertEquals(WorkspaceErrorCode.FILE_TOO_LARGE, failure.getProblem());
        assertEquals("жж", Files.readString(responses.resolve("source.txt"), StandardCharsets.UTF_8));
    }

    @Test public void environmentDefaultsToTwoMiBAndAllowsIndependentRootOverrides() throws Exception {
        WorkspaceService defaults = WorkspaceService.fromEnvironment(Map.of());
        String atLimit = "a".repeat(2097152);
        defaults.validateContent(atLimit);
        WorkspaceException failure = assertThrows(WorkspaceException.class,
                () -> defaults.validateContent(atLimit + "a"));
        assertEquals(WorkspaceErrorCode.FILE_TOO_LARGE, failure.getProblem());

        Files.writeString(scenarios.resolve("scenario.txt"), "scenario");
        Files.writeString(responses.resolve("response.txt"), "response");
        WorkspaceService scenarioOverride = WorkspaceService.fromEnvironment(
                Map.of("ZETA_SCENARIOS_ROOT", scenarios.toString()));
        WorkspaceService responseOverride = WorkspaceService.fromEnvironment(
                Map.of("ZETA_RESPONSES_ROOT", responses.toString()));
        assertEquals("scenario", scenarioOverride.readScenarioFile("scenario.txt"));
        assertEquals("response", responseOverride.readResponseFile("response.txt"));
    }

    @Test public void environmentRootOverridesPreserveFilesystemSafetyChecks() throws Exception {
        Path missing = temporary.getRoot().toPath().resolve("missing");
        Path file = temporary.newFile("not-a-directory").toPath();
        Path link = temporary.getRoot().toPath().resolve("linked-root");
        Files.createSymbolicLink(link, responses);
        Map<String, String> valid = Map.of("ZETA_SCENARIOS_ROOT", scenarios.toString(),
                "ZETA_RESPONSES_ROOT", responses.toString());
        for (String name : valid.keySet()) {
            for (Path invalid : List.of(missing, Path.of("relative"), file, link)) {
                Map<String, String> settings = new java.util.HashMap<>(valid);
                settings.put(name, invalid.toString());
                WorkspaceService configured = WorkspaceService.fromEnvironment(settings);
                Runnable read = name.equals("ZETA_SCENARIOS_ROOT")
                        ? () -> configured.readScenarioTree() : () -> configured.readResponseTree();
                if (invalid.equals(link)) {
                    expect(WorkspaceErrorCode.FORBIDDEN_PATH, read);
                } else {
                    assertThrows(IllegalArgumentException.class, read::run);
                }
                assertFalse(Files.exists(missing));
            }
        }
    }

    @Test public void environmentRejectsInvalidScenarioLimitsBeforeExtensionStartup() {
        Map<String, String> roots = Map.of("ZETA_SCENARIOS_ROOT", scenarios.toString(),
                "ZETA_RESPONSES_ROOT", responses.toString());
        for (String name : List.of("ZETA_MAX_SCENARIO_MAPPINGS", "ZETA_MAX_SCENARIO_MAPPING_BYTES")) {
            for (String value : List.of("", " ", "0", "-1", "abc", "1.5", "9223372036854775808")) {
                Map<String, String> settings = new java.util.HashMap<>(roots);
                settings.put(name, value);
                IllegalArgumentException failure = assertThrows(name + "=" + value,
                        IllegalArgumentException.class, () -> WorkspaceService.fromEnvironment(settings));
                assertTrue(failure.getMessage().contains("Invalid Zeta workspace configuration"));
            }
        }
        Map<String, String> settings = new java.util.HashMap<>(roots);
        settings.put("ZETA_MAX_SCENARIO_MAPPINGS", "2147483648");
        assertThrows(IllegalArgumentException.class, () -> WorkspaceService.fromEnvironment(settings));
        settings.put("ZETA_MAX_SCENARIO_MAPPINGS", "2147483647");
        settings.put("ZETA_MAX_SCENARIO_MAPPING_BYTES", "9223372036854775807");
        assertNotNull(WorkspaceService.fromEnvironment(settings));
        settings.put("ZETA_MAX_SCENARIO_MAPPINGS", "1");
        settings.put("ZETA_MAX_SCENARIO_MAPPING_BYTES", "1");
        assertNotNull(WorkspaceService.fromEnvironment(settings));
        assertThrows(IllegalArgumentException.class, () -> new WorkspaceService(scenarios, responses, 512, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new WorkspaceService(scenarios, responses, 512, 1, 0));
    }

    @Test public void readsDoNotChangeFileBytesNamesOrModificationTimes() throws Exception {
        Path file = responses.resolve("body.xml");
        Files.writeString(file, "<root />\n");
        byte[] before = Files.readAllBytes(file);
        java.nio.file.attribute.FileTime modified = Files.getLastModifiedTime(file);
        workspace.readResponseTree();
        workspace.readResponseFile("body.xml");
        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(modified, Files.getLastModifiedTime(file));
        assertEquals(List.of(FileTreeEntry.file("body.xml")), workspace.readResponseTree());
    }
    @Test public void savesExistingUtf8FilesExactlyWithoutParsingJsonOrXml() throws Exception {
        Files.createDirectory(responses.resolve("nested"));
        for (String name : List.of("response.xml", "response.json", "response.txt")) {
            Path file = responses.resolve("nested").resolve(name);
            Files.writeString(file, "old");
            for (String text : List.of("\ufeff<r>\u041f\u0440\u0438\u0432\u0435\u0442 \ud83d\ude80</r>\r\n\t\nend\r", "{ invalid json", "<unclosed", "")) {
                workspace.writeResponseFile("nested/" + name, text);
                assertArrayEquals(text.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(file));
                assertEquals(text, workspace.readResponseFile("nested/" + name));
            }
        }
        FileTreeEntry nested = workspace.readResponseTree().stream()
                .filter(entry -> entry.getName().equals("nested")).findFirst().orElseThrow();
        assertEquals(3, nested.getChildren().size());
    }

    @Test public void saveLimitCountsUtf8BytesAndFailureKeepsPreviousContent() throws Exception {
        Path file = responses.resolve("body.txt");
        Files.writeString(file, "old");
        workspace.writeResponseFile("body.txt", "\u0436".repeat(32));
        byte[] before = Files.readAllBytes(file);
        expect(WorkspaceErrorCode.FILE_TOO_LARGE, () -> workspace.writeResponseFile("body.txt", "\u0436".repeat(33)));
        expect(WorkspaceErrorCode.FILE_TOO_LARGE, () -> workspace.writeResponseFile("body.txt", "x".repeat(65)));
        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(1, workspace.readResponseTree().size());
    }

    @Test public void savingNeverCreatesMissingObjectsOrAcceptsUnsafePaths() throws Exception {
        for (String path : List.of("missing.txt", "missing/child.txt")) {
            expect(WorkspaceErrorCode.NOT_FOUND, () -> workspace.writeResponseFile(path, "new"));
            assertFalse(Files.exists(responses.resolve(path)));
        }
        for (String path : List.of("", "../secret", "/etc/passwd", "C:/file", "a\\b", "a\u0000b")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.writeResponseFile(path, "new"));
        }
        expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.writeResponseFile(null, "new"));
        expect(WorkspaceErrorCode.NOT_FILE, () -> workspace.writeResponseFile(".", "new"));
        Files.writeString(responses.resolve("body.txt"), "old");
        expect(WorkspaceErrorCode.NOT_DIRECTORY, () -> workspace.writeResponseFile("body.txt/child", "new"));
    }

    @Test public void savingRefusesFinalIntermediateAndDanglingSymlinks() throws Exception {
        Path outside = temporary.newFolder("outside-save").toPath();
        Files.writeString(outside.resolve("secret.txt"), "secret");
        Files.writeString(responses.resolve("body.txt"), "old");
        Files.createSymbolicLink(responses.resolve("outside"), outside);
        Files.createSymbolicLink(responses.resolve("inside"), responses.resolve("body.txt"));
        Files.createSymbolicLink(responses.resolve("dangling"), outside.resolve("missing"));
        for (String path : List.of("outside/secret.txt", "inside", "dangling")) {
            expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.writeResponseFile(path, "new"));
        }
        assertEquals("old", Files.readString(responses.resolve("body.txt")));
        assertEquals("secret", Files.readString(outside.resolve("secret.txt")));
    }

    @Test public void savingRejectsBinaryControlsAndUnpairedSurrogatesWithoutReplacement() throws Exception {
        Path file = responses.resolve("body.txt");
        Files.writeString(file, "old");
        for (String text : List.of("a\u0000b", "\u007f", "\u0085", "\ud800", "\udc00")) {
            expect(WorkspaceErrorCode.UNSUPPORTED_TEXT, () -> workspace.writeResponseFile("body.txt", text));
            assertEquals("old", Files.readString(file));
        }
    }

    @Test public void atomicSavePreservesPosixPermissionsAndLeavesNoTemporaryFiles() throws Exception {
        Path file = responses.resolve("body.txt");
        Files.writeString(file, "old");
        var permissions = java.nio.file.attribute.PosixFilePermissions.fromString("rw-r-----");
        Files.setPosixFilePermissions(file, permissions);
        Object before = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        workspace.writeResponseFile("body.txt", "new");
        assertEquals(permissions, Files.getPosixFilePermissions(file));
        assertNotEquals(before, Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class).fileKey());
        assertEquals(1, workspace.readResponseTree().size());
    }

    @Test public void unsupportedSecureReplacementFailsExplicitlyWithoutChangingTheFile() throws Exception {
        Path zip = temporary.getRoot().toPath().resolve("unsupported.zip");
        try (var filesystem = java.nio.file.FileSystems.newFileSystem(java.net.URI.create("jar:" + zip.toUri()), Map.of("create", "true"))) {
            Path scenarioRoot = Files.createDirectory(filesystem.getPath("/scenarios"));
            Path responseRoot = Files.createDirectory(filesystem.getPath("/responses"));
            Files.writeString(responseRoot.resolve("body.txt"), "old");
            WorkspaceService unsupported = new WorkspaceService(scenarioRoot, responseRoot, 64);
            expect(WorkspaceErrorCode.IO_ERROR, () -> unsupported.writeResponseFile("body.txt", "new"));
            assertEquals("old", Files.readString(responseRoot.resolve("body.txt")));
            try (var files = Files.list(responseRoot)) { assertEquals(1, files.count()); }
        }
    }

    @Test public void scenarioSaveWritesExactBytesForAnyExtensionWithoutChangingTreeOrResponses() throws Exception {
        Files.createDirectories(scenarios.resolve("group/s/mappings/deep"));
        Files.createDirectory(scenarios.resolve("group/s/aux"));
        Files.writeString(responses.resolve("keep.xml"), "response bytes");
        for (String path : List.of("root.config", "group/s/mappings/deep/calc.json", "group/s/body.xml",
                "group/s/aux/note.txt", "group/s/aux/mappings")) Files.writeString(scenarios.resolve(path), "old");
        var tree = workspace.readScenarioTree();
        for (String path : List.of("root.config", "group/s/mappings/deep/calc.json", "group/s/body.xml",
                "group/s/aux/note.txt", "group/s/aux/mappings")) {
            for (String text : List.of("{\"response\":{\"status\":200}}", "{invalid JSON", "<unclosed", "plain text", "", "line\n", "line\r\n", "line\r", "\ufeff\u041f\u0440\u0438\u0432\u0435\u0442 \ud83d\ude80\r\nnext\nlast\r")) {
                workspace.writeScenarioFile(path, text);
                assertArrayEquals(text.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(scenarios.resolve(path)));
                assertEquals(text, workspace.readScenarioFile(path));
                assertEquals(tree, workspace.readScenarioTree());
                assertEquals("response bytes", Files.readString(responses.resolve("keep.xml")));
            }
        }
    }

    @Test public void scenarioSaveValidatesUtf8AndSizeBeforeModifyingTheOriginal() throws Exception {
        Path file = scenarios.resolve("body.txt");
        Files.writeString(file, "old");
        workspace.writeScenarioFile("body.txt", "ж".repeat(32));
        byte[] before = Files.readAllBytes(file);
        Object identity = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        var modified = Files.getLastModifiedTime(file);
        for (String text : List.of("ж".repeat(33), "x".repeat(65), "\ufeff" + "x".repeat(62))) {
            expect(WorkspaceErrorCode.FILE_TOO_LARGE, () -> workspace.writeScenarioFile("body.txt", text));
            assertArrayEquals(before, Files.readAllBytes(file));
        }
        for (String text : List.of("a\u0000b", "\u007f", "\u0085", "\ud800", "\udc00")) {
            expect(WorkspaceErrorCode.UNSUPPORTED_TEXT, () -> workspace.writeScenarioFile("body.txt", text));
            assertArrayEquals(before, Files.readAllBytes(file));
        }
        assertEquals(identity, Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class).fileKey());
        assertEquals(modified, Files.getLastModifiedTime(file));
        assertEquals(1, workspace.readScenarioTree().size());
    }

    @Test public void scenarioSaveNeverCreatesObjectsAndRejectsDirectoriesUnsafePathsAndOtherTypes() throws Exception {
        Files.createDirectory(scenarios.resolve("folder"));
        Files.writeString(scenarios.resolve("body.txt"), "keep");
        for (String path : List.of("missing.txt", "missing/child.txt")) {
            expect(WorkspaceErrorCode.NOT_FOUND, () -> workspace.writeScenarioFile(path, "new"));
            assertFalse(Files.exists(scenarios.resolve(path)));
        }
        for (String path : List.of("", "../responses/keep", "/etc/passwd", "C:/file", "a\\b", "a\u0000b", "folder/../body.txt")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.writeScenarioFile(path, "new"));
        }
        expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.writeScenarioFile(null, "new"));
        for (String path : List.of(".", "folder")) expect(WorkspaceErrorCode.NOT_FILE, () -> workspace.writeScenarioFile(path, "new"));
        expect(WorkspaceErrorCode.NOT_DIRECTORY, () -> workspace.writeScenarioFile("body.txt/child", "new"));
        assertEquals("keep", Files.readString(scenarios.resolve("body.txt")));
        assertEquals(2, workspace.readScenarioTree().size());
    }

    @Test public void scenarioSaveRefusesFinalIntermediateDanglingAndCyclicLinks() throws Exception {
        Files.writeString(responses.resolve("keep.txt"), "response bytes");
        Files.writeString(scenarios.resolve("body.txt"), "scenario bytes");
        Files.createSymbolicLink(scenarios.resolve("outside"), responses);
        Files.createSymbolicLink(scenarios.resolve("inside"), scenarios.resolve("body.txt"));
        Files.createSymbolicLink(scenarios.resolve("dangling"), scenarios.resolve("missing"));
        Files.createSymbolicLink(scenarios.resolve("loop"), scenarios);
        for (String path : List.of("outside/keep.txt", "inside", "dangling", "loop/body.txt")) {
            expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.writeScenarioFile(path, "new"));
        }
        assertEquals("scenario bytes", Files.readString(scenarios.resolve("body.txt")));
        assertEquals("response bytes", Files.readString(responses.resolve("keep.txt")));
    }

    @Test public void scenarioAtomicSavePreservesPermissionsReplacesBinaryFileAndLeavesNoTemporaryFiles() throws Exception {
        Path file = scenarios.resolve("body.any");
        Files.write(file, new byte[] {0, (byte) 0xff});
        var permissions = java.nio.file.attribute.PosixFilePermissions.fromString("rw-r-----");
        Files.setPosixFilePermissions(file, permissions);
        Object before = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        workspace.writeScenarioFile("body.any", "valid text\r\n");
        assertEquals(permissions, Files.getPosixFilePermissions(file));
        assertNotEquals(before, Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class).fileKey());
        assertEquals("valid text\r\n", workspace.readScenarioFile("body.any"));
        assertEquals(1, workspace.readScenarioTree().size());
    }

    @Test public void scenarioSaveFailsWithoutSecureReplacementAndPreservesTheOriginal() throws Exception {
        Path zip = temporary.getRoot().toPath().resolve("unsupported-scenario.zip");
        try (var filesystem = java.nio.file.FileSystems.newFileSystem(java.net.URI.create("jar:" + zip.toUri()), Map.of("create", "true"))) {
            Path scenarioRoot = Files.createDirectory(filesystem.getPath("/scenarios"));
            Path responseRoot = Files.createDirectory(filesystem.getPath("/responses"));
            Files.writeString(scenarioRoot.resolve("body.txt"), "old");
            WorkspaceService unsupported = new WorkspaceService(scenarioRoot, responseRoot, 64);
            expect(WorkspaceErrorCode.IO_ERROR, () -> unsupported.writeScenarioFile("body.txt", "new"));
            assertEquals("old", Files.readString(scenarioRoot.resolve("body.txt")));
            try (var files = Files.list(scenarioRoot)) { assertEquals(1, files.count()); }
        }
    }

    @Test public void createsEmptyFilesAtRootAndInAnExistingDirectory() throws Exception {
        Files.createDirectory(responses.resolve("nested"));
        for (String path : List.of("root.json", "nested/body.xml")) {
            workspace.createResponseObject(path, false);
            assertEquals(0, Files.size(responses.resolve(path)));
            assertEquals("", workspace.readResponseFile(path));
        }
        assertEquals(List.of(FileTreeEntry.file("body.xml")), children(workspace.readResponseTree(), "nested"));
    }

    @Test public void createsEmptyDirectoriesAndTreatsNamesAsLiteralArguments() throws Exception {
        workspace.createResponseObject("nested", true);
        for (String name : List.of("empty", "space + \u043f\u0430\u043f\u043a\u0430", "--flag", "$(touch injected)")) {
            workspace.createResponseObject("nested/" + name, true);
            try (var entries = Files.list(responses.resolve("nested").resolve(name))) { assertEquals(0, entries.count()); }
        }
        assertFalse(Files.exists(responses.resolve("nested/injected")));
        assertEquals(4, children(workspace.readResponseTree(), "nested").size());
    }

    @Test public void creationDoesNotCreateParentsAndRejectsNonDirectoryParents() throws Exception {
        for (boolean directory : List.of(false, true)) {
            expect(WorkspaceErrorCode.NOT_FOUND, () -> workspace.createResponseObject("missing/child", directory));
            assertFalse(Files.exists(responses.resolve("missing")));
        }
        Files.writeString(responses.resolve("file"), "original");
        expect(WorkspaceErrorCode.NOT_DIRECTORY, () -> workspace.createResponseObject("file/child", true));
        assertEquals("original", Files.readString(responses.resolve("file")));
    }

    @Test public void existingObjectsAreNeverReplacedByEitherCreationType() throws Exception {
        Files.writeString(responses.resolve("file"), "keep exact bytes\r\n");
        Files.createDirectory(responses.resolve("folder"));
        Files.writeString(responses.resolve("folder/child"), "keep");
        Object fileKey = Files.readAttributes(responses.resolve("file"), java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        Object dirKey = Files.readAttributes(responses.resolve("folder"), java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        for (boolean directory : List.of(false, true)) {
            for (String path : List.of("file", "folder")) expect(WorkspaceErrorCode.ALREADY_EXISTS, () -> workspace.createResponseObject(path, directory));
        }
        assertEquals(fileKey, Files.readAttributes(responses.resolve("file"), java.nio.file.attribute.BasicFileAttributes.class).fileKey());
        assertEquals(dirKey, Files.readAttributes(responses.resolve("folder"), java.nio.file.attribute.BasicFileAttributes.class).fileKey());
        assertEquals("keep exact bytes\r\n", Files.readString(responses.resolve("file")));
        assertEquals("keep", Files.readString(responses.resolve("folder/child")));
    }

    @Test public void creationRejectsUnsafeNamesPathsAndSymbolicLinks() throws Exception {
        for (boolean directory : List.of(false, true)) {
            for (String path : List.of("", ".", "..", "../outside", "/tmp/file", "C:/file", "a\\b", "a\u0000b", "a\nb", "a//b", "a/./b", "a/", "   ")) {
                expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.createResponseObject(path, directory));
            }
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.createResponseObject(null, directory));
        }
        Path outside = temporary.newFolder("create-outside").toPath();
        Files.createSymbolicLink(responses.resolve("linked-parent"), outside);
        Files.createSymbolicLink(responses.resolve("dangling"), outside.resolve("missing"));
        Files.createSymbolicLink(responses.resolve("inside"), responses);
        for (boolean directory : List.of(false, true)) {
            for (String path : List.of("linked-parent/new", "dangling", "inside/new")) {
                expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.createResponseObject(path, directory));
            }
        }
        try (var entries = Files.list(outside)) { assertEquals(0, entries.count()); }
    }

    @Test public void simultaneousCreatorsCannotReplaceTheWinningObject() throws Exception {
        WorkspaceService other = new WorkspaceService(scenarios, responses, 64);
        for (boolean directory : List.of(false, true)) {
            String name = directory ? "race-dir" : "race-file";
            var start = new java.util.concurrent.CountDownLatch(1);
            var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                var results = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
                for (WorkspaceService service : List.of(workspace, other)) {
                    results.add(executor.submit(() -> {
                        start.await();
                        try { service.createResponseObject(name, directory); return true; }
                        catch (WorkspaceException failure) { assertEquals(WorkspaceErrorCode.ALREADY_EXISTS, failure.getProblem()); return false; }
                    }));
                }
                start.countDown();
                int successes = 0;
                for (var result : results) if (result.get()) successes++;
                assertEquals(1, successes);
            } finally { executor.shutdownNow(); }
        }
    }


    @Test public void renamesRootAndNestedFilesWithoutChangingBytesOrIdentity() throws Exception {
        Files.createDirectory(responses.resolve("nested"));
        byte[] bytes = "\ufeff<r>\u0414\u0430</r>\r\n".getBytes(StandardCharsets.UTF_8);
        for (String path : List.of("old.xml", "nested/old.xml")) {
            Path source = responses.resolve(path);
            Files.write(source, bytes);
            Object key = Files.readAttributes(source, java.nio.file.attribute.BasicFileAttributes.class).fileKey();
            String renamed = workspace.renameResponseObject(path, "space + \u043d\u043e\u0432\u044b\u0439.xml");
            Path target = source.resolveSibling("space + \u043d\u043e\u0432\u044b\u0439.xml");
            assertEquals(responses.relativize(target).toString(), renamed);
            assertFalse(Files.exists(source));
            assertArrayEquals(bytes, Files.readAllBytes(target));
            assertEquals(key, Files.readAttributes(target, java.nio.file.attribute.BasicFileAttributes.class).fileKey());
            expect(WorkspaceErrorCode.NOT_FOUND, () -> workspace.readResponseFile(path));
            assertEquals(new String(bytes, StandardCharsets.UTF_8), workspace.readResponseFile(renamed));
            workspace.writeResponseFile(renamed, "updated\r\n");
            assertEquals("updated\r\n", workspace.readResponseFile(renamed));
        }
        assertEquals(List.of(FileTreeEntry.file("space + \u043d\u043e\u0432\u044b\u0439.xml")),
                children(workspace.readResponseTree(), "nested"));
        Files.write(responses.resolve("binary"), new byte[] {0, (byte) 0xff});
        workspace.renameResponseObject("binary", "%2e%2e");
        assertArrayEquals(new byte[] {0, (byte) 0xff}, Files.readAllBytes(responses.resolve("%2e%2e")));
    }

    @Test public void renamesEmptyAndNonEmptyDirectoriesWithTheirEntireStructure() throws Exception {
        Files.createDirectory(responses.resolve("empty"));
        assertEquals("renamed-empty", workspace.renameResponseObject("empty", "renamed-empty"));
        Files.createDirectories(responses.resolve("parent/old/deep/empty"));
        Files.writeString(responses.resolve("parent/old/deep/body.xml"), "exact\r\n");
        Object key = Files.readAttributes(responses.resolve("parent/old"), java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        assertEquals("parent/new", workspace.renameResponseObject("parent/old", "new"));
        assertFalse(Files.exists(responses.resolve("parent/old")));
        assertTrue(Files.isDirectory(responses.resolve("parent/new/deep/empty")));
        assertEquals("exact\r\n", Files.readString(responses.resolve("parent/new/deep/body.xml")));
        assertEquals(key, Files.readAttributes(responses.resolve("parent/new"), java.nio.file.attribute.BasicFileAttributes.class).fileKey());
        assertEquals(List.of(dir("renamed-empty", false, List.of())),
                workspace.readResponseTree().stream().filter(e -> e.getName().equals("renamed-empty")).collect(java.util.stream.Collectors.toList()));
        assertEquals(1, children(workspace.readResponseTree(), "parent").size());
    }

    @Test public void renameConflictsNeverReplaceObjectsOrDamageDirectoryContents() throws Exception {
        Files.writeString(responses.resolve("source"), "source bytes\r\n");
        Files.writeString(responses.resolve("target"), "target bytes\r\n");
        Files.createDirectory(responses.resolve("source-dir"));
        Files.writeString(responses.resolve("source-dir/child"), "source child");
        Files.createDirectory(responses.resolve("target-dir"));
        Files.writeString(responses.resolve("target-dir/child"), "target child");
        var tree = workspace.readResponseTree();
        for (String source : List.of("source", "source-dir")) {
            for (String target : List.of("target", "target-dir", source)) {
                expect(WorkspaceErrorCode.ALREADY_EXISTS, () -> workspace.renameResponseObject(source, target));
            }
        }
        assertEquals(tree, workspace.readResponseTree());
        assertEquals("source bytes\r\n", Files.readString(responses.resolve("source")));
        assertEquals("target bytes\r\n", Files.readString(responses.resolve("target")));
        assertEquals("source child", Files.readString(responses.resolve("source-dir/child")));
        assertEquals("target child", Files.readString(responses.resolve("target-dir/child")));
    }

    @Test public void renameRequiresAnExistingSourceAndParent() throws Exception {
        expect(WorkspaceErrorCode.NOT_FOUND, () -> workspace.renameResponseObject("missing", "new"));
        expect(WorkspaceErrorCode.NOT_FOUND, () -> workspace.renameResponseObject("missing/child", "new"));
        Files.writeString(responses.resolve("file"), "keep");
        expect(WorkspaceErrorCode.NOT_DIRECTORY, () -> workspace.renameResponseObject("file/child", "new"));
        assertFalse(Files.exists(responses.resolve("new")));
        assertFalse(Files.exists(responses.resolve("missing")));
        assertEquals("keep", Files.readString(responses.resolve("file")));
    }

    @Test public void renameRejectsTheRootUnsafePathsAndNamesThatCouldMoveObjects() throws Exception {
        Files.writeString(responses.resolve("source"), "keep");
        for (String path : List.of("", ".", "..", "./", "../outside", "/tmp/source", "C:/source", "a\\b", "a\u0000b", "a\nb", "a//b", "a/./b", "a/", "   ")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.renameResponseObject(path, "new"));
        }
        for (String name : List.of("", " ", ".", "..", "../other", "dir/new", "/tmp/new", "C:new", "a\\b", "a\u0000b", "a\nb", "a\ud800")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.renameResponseObject("source", name));
        }
        expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.renameResponseObject(null, "new"));
        expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.renameResponseObject("source", null));
        assertEquals("keep", Files.readString(responses.resolve("source")));
        assertEquals(1, workspace.readResponseTree().size());
    }

    @Test public void renameRejectsExistingSourceParentAndTargetLinksWithoutFollowingThem() throws Exception {
        Path outside = temporary.newFolder("rename-outside").toPath();
        Files.writeString(outside.resolve("external"), "outside bytes");
        Files.writeString(responses.resolve("source"), "inside bytes");
        Files.createSymbolicLink(responses.resolve("parent-link"), outside);
        Files.createSymbolicLink(responses.resolve("file-link"), responses.resolve("source"));
        Files.createSymbolicLink(responses.resolve("dangling"), outside.resolve("missing"));
        for (String path : List.of("parent-link/external", "file-link", "dangling")) {
            expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.renameResponseObject(path, "new"));
        }
        for (String name : List.of("parent-link", "file-link", "dangling")) {
            expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.renameResponseObject("source", name));
            assertTrue(Files.isSymbolicLink(responses.resolve(name)));
        }
        assertEquals("outside bytes", Files.readString(outside.resolve("external")));
        assertEquals("inside bytes", Files.readString(responses.resolve("source")));
        assertFalse(Files.exists(outside.resolve("new")));
        assertFalse(Files.exists(responses.resolve("new")));
    }


    @Test public void deletesRootAndNestedFilesWithoutReadingTheirContentsOrDeletingSiblings() throws Exception {
        Files.createDirectory(responses.resolve("nested"));
        Files.writeString(responses.resolve("keep"), "outside target");
        Files.writeString(scenarios.resolve("keep.json"), "scenario bytes");
        for (String path : List.of("root.bin", "nested/body.bin")) {
            Files.write(responses.resolve(path), new byte[1024]);
            workspace.deleteResponseObject(path);
            assertFalse(Files.exists(responses.resolve(path)));
            expect(WorkspaceErrorCode.NOT_FOUND, () -> workspace.readResponseFile(path));
        }
        assertTrue(Files.isDirectory(responses.resolve("nested")));
        assertEquals(List.of(), children(workspace.readResponseTree(), "nested"));
        assertEquals("outside target", Files.readString(responses.resolve("keep")));
        assertEquals("scenario bytes", Files.readString(scenarios.resolve("keep.json")));
    }

    @Test public void deletesEmptyAndDeepNonemptyDirectoriesButPreservesTheirParentAndNeighbors() throws Exception {
        Files.createDirectory(responses.resolve("empty"));
        workspace.deleteResponseObject("empty");
        Files.createDirectories(responses.resolve("parent/target/a/b/empty"));
        Files.createDirectories(responses.resolve("parent/target/other"));
        Files.writeString(responses.resolve("parent/target/root.txt"), "root bytes");
        Files.writeString(responses.resolve("parent/target/a/b/body.xml"), "\ufeff<r/>\r\n");
        Files.write(responses.resolve("parent/target/other/binary"), new byte[] {0, (byte) 0xff});
        Files.writeString(responses.resolve("parent/sibling"), "keep sibling");
        Object key = Files.readAttributes(responses.resolve("parent/sibling"), java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        workspace.deleteResponseObject("parent/target");
        assertFalse(Files.exists(responses.resolve("empty")));
        assertFalse(Files.exists(responses.resolve("parent/target")));
        assertEquals(List.of(dir("parent", false, List.of(FileTreeEntry.file("sibling")))), workspace.readResponseTree());
        assertEquals("keep sibling", Files.readString(responses.resolve("parent/sibling")));
        assertEquals(key, Files.readAttributes(responses.resolve("parent/sibling"), java.nio.file.attribute.BasicFileAttributes.class).fileKey());
    }

    @Test public void deletionRejectsMissingObjectsTheRootAndUnsafePathsWithoutChangingTheWorkspace() throws Exception {
        Files.writeString(responses.resolve("keep"), "keep bytes");
        var tree = workspace.readResponseTree();
        for (String path : List.of("missing", "missing/child")) {
            expect(WorkspaceErrorCode.NOT_FOUND, () -> workspace.deleteResponseObject(path));
        }
        expect(WorkspaceErrorCode.NOT_DIRECTORY, () -> workspace.deleteResponseObject("keep/child"));
        for (String path : List.of("", ".", "..", "./", "../scenarios", "/tmp/file", "C:/file", "a\\b", "a\u0000b", "a\nb", "a//b", "a/./b", "a/", "   ")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.deleteResponseObject(path));
        }
        expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.deleteResponseObject(null));
        assertEquals(tree, workspace.readResponseTree());
        assertEquals("keep bytes", Files.readString(responses.resolve("keep")));
        assertTrue(Files.isDirectory(responses));
    }

    @Test public void deletionRefusesExistingPathLinksAndPreservesTheirTargets() throws Exception {
        Path outside = temporary.newFolder("delete-outside").toPath();
        Files.writeString(outside.resolve("body.txt"), "outside bytes");
        Files.writeString(responses.resolve("keep"), "inside bytes");
        Files.createSymbolicLink(responses.resolve("parent-link"), outside);
        Files.createSymbolicLink(responses.resolve("inside-link"), responses.resolve("keep"));
        Files.createSymbolicLink(responses.resolve("dangling"), outside.resolve("missing"));
        for (String path : List.of("parent-link", "parent-link/body.txt", "inside-link", "dangling")) {
            expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.deleteResponseObject(path));
        }
        for (String name : List.of("parent-link", "inside-link", "dangling")) assertTrue(Files.isSymbolicLink(responses.resolve(name)));
        assertEquals("outside bytes", Files.readString(outside.resolve("body.txt")));
        assertEquals("inside bytes", Files.readString(responses.resolve("keep")));
    }

    @Test public void deletionPreflightFindsNestedLinksBeforeRemovingAnyOrdinaryFiles() throws Exception {
        Path outside = temporary.newFolder("nested-delete-outside").toPath();
        Files.writeString(outside.resolve("external"), "outside bytes");
        Files.createDirectories(responses.resolve("target/deep/empty"));
        Files.writeString(responses.resolve("target/first.txt"), "first bytes");
        Files.writeString(responses.resolve("target/deep/body.xml"), "nested bytes");
        Path link = responses.resolve("target/deep/link");
        for (Path destination : List.of(outside, responses.resolve("target"), outside.resolve("missing"))) {
            Files.createSymbolicLink(link, destination);
            Object key = Files.readAttributes(responses.resolve("target/first.txt"), java.nio.file.attribute.BasicFileAttributes.class).fileKey();
            expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.deleteResponseObject("target"));
            assertTrue(Files.isSymbolicLink(link));
            assertTrue(Files.isDirectory(responses.resolve("target/deep/empty")));
            assertEquals("first bytes", Files.readString(responses.resolve("target/first.txt")));
            assertEquals("nested bytes", Files.readString(responses.resolve("target/deep/body.xml")));
            assertEquals(key, Files.readAttributes(responses.resolve("target/first.txt"), java.nio.file.attribute.BasicFileAttributes.class).fileKey());
            assertEquals("outside bytes", Files.readString(outside.resolve("external")));
            Files.delete(link);
        }
    }


    @Test public void createsGroupsAndScenariosAtRootAndAtAnyExistingGroupDepth() throws Exception {
        Files.writeString(responses.resolve("keep.xml"), "response bytes");
        workspace.createScenarioObject("team", "directory");
        workspace.createScenarioObject("team/deep", "directory");
        workspace.createScenarioObject("root-scenario", "scenario");
        workspace.createScenarioObject("team/deep/success", "scenario");
        assertEquals(List.of(dir("root-scenario", true, List.of(dir("mappings", false, List.of()))),
                dir("team", false, List.of(dir("deep", false, List.of(dir("success", true,
                        List.of(dir("mappings", false, List.of())))))))), workspace.readScenarioTree());
        assertEquals("response bytes", Files.readString(responses.resolve("keep.xml")));
        try (var entries = Files.list(scenarios.resolve("root-scenario/mappings"))) { assertEquals(0, entries.count()); }
    }

    @Test public void createsEmptyMappingFilesNestedDirectoriesAndAuxiliaryFilesBesideMappings() throws Exception {
        workspace.createScenarioObject("success", "scenario");
        for (String path : List.of("success/mappings/auth", "success/aux", "success/aux/deep")) {
            workspace.createScenarioObject(path, "directory");
        }
        for (String path : List.of("root.txt", "success/readme.txt", "success/mappings/calc.json",
                "success/mappings/auth/calc.json", "success/aux/config.xml", "success/aux/deep/mappings")) {
            workspace.createScenarioObject(path, "file");
            assertEquals(0, Files.size(scenarios.resolve(path)));
            assertEquals("", workspace.readScenarioFile(path));
        }
        var scenario = workspace.readScenarioTree().get(0);
        assertEquals(Boolean.TRUE, scenario.getIsScenario());
        assertEquals(List.of(FileTreeEntry.file("calc.json")),
                children(children(children(workspace.readScenarioTree(), "success"), "mappings"), "auth"));
    }

    @Test public void manuallyCreatingMappingsPromotesAGroupWithOnlyOrdinaryDescendants() throws Exception {
        Files.createDirectories(scenarios.resolve("group/deep/empty"));
        Files.writeString(scenarios.resolve("group/readme.txt"), "keep bytes");
        workspace.createScenarioObject("group/mappings", "directory");
        assertEquals(Boolean.TRUE, workspace.readScenarioTree().get(0).getIsScenario());
        assertEquals(Boolean.FALSE, children(workspace.readScenarioTree(), "group").get(0).getIsScenario());
        assertEquals("keep bytes", Files.readString(scenarios.resolve("group/readme.txt")));
        expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.createScenarioObject("group/deep/nested", "scenario"));
        expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.createScenarioObject("group/deep/mappings", "directory"));
        assertFalse(Files.exists(scenarios.resolve("group/deep/nested")));
    }

    @Test public void rejectsNestedScenariosAndMappingsDirectoriesAnywhereWithinAnExistingScenario() throws Exception {
        workspace.createScenarioObject("outer", "scenario");
        Files.createDirectories(scenarios.resolve("outer/aux/deep"));
        Files.createDirectories(scenarios.resolve("outer/mappings/auth"));
        Files.writeString(scenarios.resolve("outer/mappings/keep.json"), "keep JSON bytes");
        var before = workspace.readScenarioTree();
        for (String parent : List.of("outer", "outer/aux", "outer/aux/deep", "outer/mappings", "outer/mappings/auth")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.createScenarioObject(parent + "/nested", "scenario"));
            if (!parent.equals("outer")) {
                expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.createScenarioObject(parent + "/mappings", "directory"));
            }
        }
        expect(WorkspaceErrorCode.ALREADY_EXISTS, () -> workspace.createScenarioObject("outer/mappings", "directory"));
        expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.createScenarioObject("mappings", "scenario"));
        assertEquals(before, workspace.readScenarioTree());
        assertEquals("keep JSON bytes", Files.readString(scenarios.resolve("outer/mappings/keep.json")));
    }

    @Test public void rejectsPromotingAGroupWhoseDescendantsAlreadyIncludeScenarios() throws Exception {
        Files.createDirectories(scenarios.resolve("groups/a/deep"));
        Files.createDirectory(scenarios.resolve("groups/b"));
        workspace.createScenarioObject("groups/a/deep/existing", "scenario");
        var before = workspace.readScenarioTree();
        for (String path : List.of("groups/mappings", "groups/a/mappings", "mappings")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.createScenarioObject(path, "directory"));
            assertFalse(Files.exists(scenarios.resolve(path)));
        }
        assertEquals(before, workspace.readScenarioTree());
        workspace.createScenarioObject("groups/b/mappings", "directory");
        assertEquals(Boolean.TRUE, children(workspace.readScenarioTree(), "groups").get(1).getIsScenario());
    }

    @Test public void scenarioCreationRejectsInvalidPathsMissingParentsAndExistingNames() throws Exception {
        Files.writeString(scenarios.resolve("existing"), "keep bytes");
        Files.createDirectory(scenarios.resolve("folder"));
        Object key = Files.readAttributes(scenarios.resolve("existing"), java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        for (String type : List.of("file", "directory", "scenario")) {
            for (String path : List.of("", ".", "..", "./", "../__files/new", "/tmp/new", "C:/new", "a\\b", "a\u0000b", "a\nb", "a//b", "a/./b", "a/", "   ")) {
                expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.createScenarioObject(path, type));
            }
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.createScenarioObject(null, type));
            expect(WorkspaceErrorCode.NOT_FOUND, () -> workspace.createScenarioObject("missing/child", type));
            expect(WorkspaceErrorCode.NOT_DIRECTORY, () -> workspace.createScenarioObject("existing/child", type));
            for (String path : List.of("existing", "folder")) expect(WorkspaceErrorCode.ALREADY_EXISTS, () -> workspace.createScenarioObject(path, type));
        }
        expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.createScenarioObject("new", "other"));
        expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.createScenarioObject("new", null));
        assertFalse(Files.exists(scenarios.resolve("missing")));
        assertEquals("keep bytes", Files.readString(scenarios.resolve("existing")));
        assertEquals(key, Files.readAttributes(scenarios.resolve("existing"), java.nio.file.attribute.BasicFileAttributes.class).fileKey());
        try (var entries = Files.list(scenarios.resolve("folder"))) { assertEquals(0, entries.count()); }
    }

    @Test public void scenarioCreationRejectsLinksInPathsMarkersAndPromotedSubtrees() throws Exception {
        Path outside = temporary.newFolder("scenario-create-outside").toPath();
        Files.writeString(outside.resolve("keep"), "outside bytes");
        Files.createSymbolicLink(scenarios.resolve("parent-link"), outside);
        Files.createSymbolicLink(scenarios.resolve("dangling"), outside.resolve("missing"));
        for (String type : List.of("file", "directory", "scenario")) {
            for (String path : List.of("parent-link/new", "parent-link", "dangling")) {
                expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.createScenarioObject(path, type));
            }
        }
        Files.createDirectory(scenarios.resolve("marker-link"));
        Files.createSymbolicLink(scenarios.resolve("marker-link/mappings"), outside);
        expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.createScenarioObject("marker-link/new", "scenario"));
        Files.createDirectories(scenarios.resolve("group/deep"));
        Files.createSymbolicLink(scenarios.resolve("group/deep/link"), outside);
        expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.createScenarioObject("group/mappings", "directory"));
        assertFalse(Files.exists(scenarios.resolve("group/mappings")));
        assertFalse(Files.exists(outside.resolve("new")));
        assertEquals("outside bytes", Files.readString(outside.resolve("keep")));
    }

    @Test public void rootMappingsDirectoriesAreRejectedEvenInAnEmptyWorkspaceButFilesAreAllowed() throws Exception {
        for (String type : List.of("directory", "scenario")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.createScenarioObject("mappings", type));
            assertFalse(Files.exists(scenarios.resolve("mappings")));
            assertEquals(List.of(), workspace.readScenarioTree());
        }
        workspace.createScenarioObject("mappings", "file");
        workspace.createScenarioObject("group", "directory");
        workspace.createScenarioObject("group/mappings", "directory");
        assertEquals(Boolean.TRUE, workspace.readScenarioTree().get(0).getIsScenario());
    }


    @Test public void scenarioRenamePreservesFileBytesIdentityAndSimilarlyNamedSiblings() throws Exception {
        Files.createDirectories(scenarios.resolve("group/deep"));
        Files.write(scenarios.resolve("group/deep/old.bin"), new byte[] {0, (byte) 0xff, 13, 10});
        Files.writeString(scenarios.resolve("group/deep/old.bin.backup"), "sibling");
        Object key = Files.readAttributes(scenarios.resolve("group/deep/old.bin"), java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        assertEquals("group/deep/new.bin", workspace.renameScenarioObject("group/deep/old.bin", "new.bin"));
        assertArrayEquals(new byte[] {0, (byte) 0xff, 13, 10}, Files.readAllBytes(scenarios.resolve("group/deep/new.bin")));
        assertEquals(key, Files.readAttributes(scenarios.resolve("group/deep/new.bin"), java.nio.file.attribute.BasicFileAttributes.class).fileKey());
        assertEquals("sibling", Files.readString(scenarios.resolve("group/deep/old.bin.backup")));
        assertFalse(Files.exists(scenarios.resolve("group/deep/old.bin")));
    }

    @Test public void scenarioRenameSupportsNestedAuxiliaryDirectoriesScenariosAndGroups() throws Exception {
        Files.createDirectories(scenarios.resolve("group/a/mappings/auth"));
        Files.createDirectories(scenarios.resolve("group/a/aux/deep"));
        Files.createDirectories(scenarios.resolve("group/b/mappings"));
        Files.writeString(scenarios.resolve("group/a/mappings/auth/calc.json"), "unchanged");
        Files.writeString(scenarios.resolve("group/a/aux/deep/note"), "auxiliary");
        assertEquals("group/a/aux/renamed", workspace.renameScenarioObject("group/a/aux/deep", "renamed"));
        assertEquals("group/a/mappings/v2", workspace.renameScenarioObject("group/a/mappings/auth", "v2"));
        assertEquals("group/success-v2", workspace.renameScenarioObject("group/a", "success-v2"));
        assertEquals("group-v2", workspace.renameScenarioObject("group", "group-v2"));
        assertEquals("unchanged", Files.readString(scenarios.resolve("group-v2/success-v2/mappings/v2/calc.json")));
        assertEquals("auxiliary", Files.readString(scenarios.resolve("group-v2/success-v2/aux/renamed/note")));
        var entries = children(workspace.readScenarioTree(), "group-v2");
        assertEquals(2, entries.size());
        assertTrue(entries.stream().allMatch(entry -> entry.getIsScenario().equals(true)));
    }

    @Test public void renamingAnOrdinaryDirectoryToMappingsPromotesItsParent() throws Exception {
        Files.createDirectories(scenarios.resolve("group/plain/deep"));
        Files.createDirectories(scenarios.resolve("group/aux"));
        Files.writeString(scenarios.resolve("group/plain/deep/calc.json"), "unparsed JSON bytes");
        assertEquals("group/mappings", workspace.renameScenarioObject("group/plain", "mappings"));
        assertEquals(Boolean.TRUE, workspace.readScenarioTree().get(0).getIsScenario());
        assertEquals(Boolean.FALSE, children(workspace.readScenarioTree(), "group").get(0).getIsScenario());
        assertEquals("unparsed JSON bytes", Files.readString(scenarios.resolve("group/mappings/deep/calc.json")));
    }

    @Test public void serviceMappingsCannotBeRenamedEvenToTheSameName() throws Exception {
        Files.createDirectories(scenarios.resolve("group/s/mappings/deep"));
        Files.writeString(scenarios.resolve("group/s/mappings/keep.json"), "keep");
        var before = workspace.readScenarioTree();
        for (String name : List.of("new", "mappings", "aux")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.renameScenarioObject("group/s/mappings", name));
        }
        assertEquals(before, workspace.readScenarioTree());
        assertEquals("keep", Files.readString(scenarios.resolve("group/s/mappings/keep.json")));
    }

    @Test public void scenarioRenameRejectsAllWaysToCreateNestedScenariosAndRootMappings() throws Exception {
        Files.createDirectories(scenarios.resolve("empty"));
        Files.createDirectories(scenarios.resolve("group/candidate/deep/s/mappings"));
        Files.createDirectories(scenarios.resolve("siblings/candidate"));
        Files.createDirectories(scenarios.resolve("siblings/other/s/mappings"));
        Files.createDirectories(scenarios.resolve("outer/mappings/auth/empty"));
        Files.createDirectories(scenarios.resolve("outer/aux/deep/empty"));
        var before = workspace.readScenarioTree();
        for (String path : List.of("empty", "group/candidate", "group/candidate/deep/s", "siblings/candidate",
                "outer/mappings/auth/empty", "outer/aux/deep/empty")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.renameScenarioObject(path, "mappings"));
        }
        assertEquals(before, workspace.readScenarioTree());
        assertFalse(Files.exists(scenarios.resolve("mappings")));
    }

    @Test public void ordinaryFilesCanBeRenamedToAndFromMappingsWithoutCreatingScenarios() throws Exception {
        Files.createDirectories(scenarios.resolve("group"));
        Files.writeString(scenarios.resolve("group/source"), "keep");
        assertEquals("group/mappings", workspace.renameScenarioObject("group/source", "mappings"));
        assertEquals(Boolean.FALSE, workspace.readScenarioTree().get(0).getIsScenario());
        assertEquals("group/source", workspace.renameScenarioObject("group/mappings", "source"));
        Files.writeString(scenarios.resolve("root-file"), "root");
        assertEquals("mappings", workspace.renameScenarioObject("root-file", "mappings"));
        assertEquals("root", Files.readString(scenarios.resolve("mappings")));
    }

    @Test public void scenarioRenameRejectsInvalidPathsNamesMissingObjectsAndConflictsWithoutDamage() throws Exception {
        Files.createDirectories(scenarios.resolve("folder"));
        Files.writeString(scenarios.resolve("source"), "source bytes");
        Files.writeString(scenarios.resolve("target"), "target bytes");
        var before = workspace.readScenarioTree();
        for (String name : List.of("", " ", ".", "..", "dir/new", "/new", "a\\b", "C:new", "a\u0000b", "a\nb")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.renameScenarioObject("source", name));
        }
        expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.renameScenarioObject("source", null));
        for (String path : List.of("", ".", "..", "../source", "/tmp/source", "C:/source", "a\\b", "folder//source", "folder/./source", "folder/", " ")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.renameScenarioObject(path, "new"));
        }
        expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.renameScenarioObject(null, "new"));
        expect(WorkspaceErrorCode.NOT_FOUND, () -> workspace.renameScenarioObject("missing/child", "new"));
        expect(WorkspaceErrorCode.NOT_DIRECTORY, () -> workspace.renameScenarioObject("source/child", "new"));
        for (String target : List.of("source", "target", "folder")) {
            expect(WorkspaceErrorCode.ALREADY_EXISTS, () -> workspace.renameScenarioObject("source", target));
        }
        assertEquals(before, workspace.readScenarioTree());
        assertEquals("source bytes", Files.readString(scenarios.resolve("source")));
        assertEquals("target bytes", Files.readString(scenarios.resolve("target")));
    }

    @Test public void scenarioRenameRejectsLinksInSourceTargetParentsAndMovedOrPromotedSubtrees() throws Exception {
        Path outside = temporary.newFolder("rename-outside").toPath();
        Files.writeString(outside.resolve("keep"), "outside bytes");
        Files.writeString(scenarios.resolve("source"), "keep");
        Files.createSymbolicLink(scenarios.resolve("link"), outside);
        Files.createSymbolicLink(scenarios.resolve("dangling"), outside.resolve("missing"));
        for (String path : List.of("link", "dangling", "link/keep")) {
            expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.renameScenarioObject(path, "new"));
        }
        for (String name : List.of("link", "dangling")) {
            expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.renameScenarioObject("source", name));
        }
        Files.createDirectories(scenarios.resolve("group/candidate"));
        Files.createDirectories(scenarios.resolve("group/other/deep"));
        Path nested = scenarios.resolve("group/other/deep/link");
        Files.createSymbolicLink(nested, outside);
        expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.renameScenarioObject("group/other", "new"));
        expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.renameScenarioObject("group/candidate", "mappings"));
        Files.createDirectories(scenarios.resolve("marker/candidate"));
        Files.createSymbolicLink(scenarios.resolve("marker/mappings"), outside);
        expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.renameScenarioObject("marker/candidate", "mappings"));
        assertTrue(Files.isDirectory(scenarios.resolve("group/candidate")));
        assertTrue(Files.isSymbolicLink(nested));
        assertEquals("outside bytes", Files.readString(outside.resolve("keep")));
    }


    @Test public void scenarioDeleteRemovesRootAndNestedFilesIncludingAFileNamedMappings() throws Exception {
        Files.createDirectories(scenarios.resolve("s/mappings"));
        Files.writeString(scenarios.resolve("keep"), "neighbor");
        Files.writeString(responses.resolve("keep.xml"), "response bytes");
        for (String path : List.of("root.bin", "mappings", "s/readme.txt", "s/mappings/calc.json")) {
            Files.write(scenarios.resolve(path), new byte[] {0, (byte) 0xff});
            deleteScenarioPath(path);
            assertFalse(Files.exists(scenarios.resolve(path)));
            expect(WorkspaceErrorCode.NOT_FOUND, () -> workspace.readScenarioFile(path));
            expect(WorkspaceErrorCode.NOT_FOUND, () -> deleteScenarioPath(path));
        }
        assertTrue(Files.isDirectory(scenarios.resolve("s/mappings")));
        assertEquals(Boolean.TRUE, workspace.readScenarioTree().get(0).getIsScenario());
        assertEquals("neighbor", Files.readString(scenarios.resolve("keep")));
        assertEquals("response bytes", Files.readString(responses.resolve("keep.xml")));
    }

    @Test public void scenarioDeleteRemovesEmptyNonemptyAndNestedUserFoldersButKeepsTheScenario() throws Exception {
        Files.createDirectories(scenarios.resolve("s/mappings/auth/deep/empty"));
        Files.createDirectories(scenarios.resolve("s/aux/deep"));
        Files.createDirectory(scenarios.resolve("empty"));
        Files.writeString(scenarios.resolve("s/mappings/auth/deep/calc.json"), "mapping bytes");
        Files.writeString(scenarios.resolve("s/aux/deep/note"), "auxiliary");
        Files.writeString(scenarios.resolve("s/mappings/keep.json"), "keep");
        for (String path : List.of("empty", "s/mappings/auth", "s/aux")) deleteScenarioPath(path);
        assertEquals(List.of(dir("s", true, List.of(dir("mappings", false,
                List.of(FileTreeEntry.file("keep.json")))))), workspace.readScenarioTree());
        assertEquals("keep", Files.readString(scenarios.resolve("s/mappings/keep.json")));
    }

    @Test public void scenarioDeleteRemovesWholeScenariosAndGroupsWithMultipleScenariosOnlyWithinTheTarget() throws Exception {
        Files.createDirectories(scenarios.resolve("group/a/mappings/deep"));
        Files.createDirectories(scenarios.resolve("group/b/mappings"));
        Files.createDirectories(scenarios.resolve("group/deep/c/mappings"));
        Files.createDirectories(scenarios.resolve("group-backup/s/mappings"));
        Files.writeString(scenarios.resolve("group/a/mappings/deep/calc.json"), "delete");
        Files.writeString(scenarios.resolve("group-backup/s/mappings/keep.json"), "neighbor");
        Object key = Files.readAttributes(scenarios.resolve("group-backup/s/mappings/keep.json"), java.nio.file.attribute.BasicFileAttributes.class).fileKey();
        deleteScenarioPath("group/a");
        assertFalse(Files.exists(scenarios.resolve("group/a")));
        assertTrue(Files.isDirectory(scenarios.resolve("group/b/mappings")));
        deleteScenarioPath("group");
        assertFalse(Files.exists(scenarios.resolve("group")));
        assertEquals(List.of(dir("group-backup", false, List.of(dir("s", true,
                List.of(dir("mappings", false, List.of(FileTreeEntry.file("keep.json")))))))), workspace.readScenarioTree());
        assertEquals("neighbor", Files.readString(scenarios.resolve("group-backup/s/mappings/keep.json")));
        assertEquals(key, Files.readAttributes(scenarios.resolve("group-backup/s/mappings/keep.json"), java.nio.file.attribute.BasicFileAttributes.class).fileKey());
    }

    @Test public void scenarioDeleteRejectsSeparateServiceMappingsDeletionEvenWhenEmpty() throws Exception {
        Files.createDirectories(scenarios.resolve("group/s/mappings/deep"));
        Files.createDirectories(scenarios.resolve("empty-scenario/mappings"));
        Files.writeString(scenarios.resolve("group/s/mappings/deep/keep.json"), "keep");
        var before = workspace.readScenarioTree();
        for (String path : List.of("group/s/mappings", "empty-scenario/mappings")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> deleteScenarioPath(path));
        }
        assertEquals(before, workspace.readScenarioTree());
        assertEquals("keep", Files.readString(scenarios.resolve("group/s/mappings/deep/keep.json")));
        deleteScenarioPath("empty-scenario");
        assertFalse(Files.exists(scenarios.resolve("empty-scenario")));
    }

    @Test public void scenarioDeleteRejectsMissingObjectsRootAndUnsafePathsWithoutChangingAnything() throws Exception {
        Files.writeString(scenarios.resolve("keep"), "keep");
        var before = workspace.readScenarioTree();
        for (String path : List.of("", ".", "..", "./", "../__files", "/tmp/file", "C:/file", "a\\b", "a\u0000b", "a\nb", "a//b", "a/./b", "a/", " ")) {
            expect(WorkspaceErrorCode.INVALID_PATH, () -> deleteScenarioPath(path));
        }
        expect(WorkspaceErrorCode.INVALID_PATH, () -> deleteScenarioPath(null));
        for (String path : List.of("missing", "missing/child")) {
            expect(WorkspaceErrorCode.NOT_FOUND, () -> deleteScenarioPath(path));
        }
        expect(WorkspaceErrorCode.NOT_DIRECTORY, () -> deleteScenarioPath("keep/child"));
        assertEquals(before, workspace.readScenarioTree());
        assertEquals("keep", Files.readString(scenarios.resolve("keep")));
        assertTrue(Files.isDirectory(scenarios));
    }

    @Test public void scenarioDeleteRejectsLinksInTheTargetAndParentsWithoutTouchingTheirDestinations() throws Exception {
        Path outside = temporary.newFolder("scenario-delete-outside").toPath();
        Files.writeString(outside.resolve("keep"), "outside");
        Files.writeString(scenarios.resolve("keep"), "inside");
        Files.createSymbolicLink(scenarios.resolve("parent-link"), outside);
        Files.createSymbolicLink(scenarios.resolve("inside-link"), scenarios.resolve("keep"));
        Files.createSymbolicLink(scenarios.resolve("dangling"), outside.resolve("missing"));
        for (String path : List.of("parent-link", "parent-link/keep", "inside-link", "dangling")) {
            expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> deleteScenarioPath(path));
        }
        assertTrue(Files.isSymbolicLink(scenarios.resolve("parent-link")));
        assertEquals("outside", Files.readString(outside.resolve("keep")));
        assertEquals("inside", Files.readString(scenarios.resolve("keep")));
    }

    @Test public void scenarioDeletePreflightRejectsNestedLinksBeforeRemovingAnythingFromTheScenarioOrGroup() throws Exception {
        Files.createDirectories(scenarios.resolve("group/s/mappings/deep"));
        Files.writeString(scenarios.resolve("group/s/readme"), "first");
        Files.writeString(scenarios.resolve("group/s/mappings/deep/calc.json"), "keep");
        Files.writeString(responses.resolve("keep.xml"), "outside");
        Path link = scenarios.resolve("group/s/mappings/deep/link");
        for (Path destination : List.of(responses, scenarios.resolve("group"), responses.resolve("missing"))) {
            Files.createSymbolicLink(link, destination);
            for (String path : List.of("group/s", "group")) {
                expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> deleteScenarioPath(path));
            }
            assertTrue(Files.isSymbolicLink(link));
            assertEquals("first", Files.readString(scenarios.resolve("group/s/readme")));
            assertEquals("keep", Files.readString(scenarios.resolve("group/s/mappings/deep/calc.json")));
            assertEquals("outside", Files.readString(responses.resolve("keep.xml")));
            Files.delete(link);
        }
    }

    @Test public void mappingMembershipUsesExistingSafeScenarioLocationAndFileRules() throws Exception {
        Files.createDirectories(scenarios.resolve("group/s/mappings/deep/mappings"));
        for (String file : List.of("group/s/mappings/a.json", "group/s/mappings/deep/mappings/b.json")) {
            Files.writeString(scenarios.resolve(file), ""); assertEquals("group/s", workspace.findMappingScenario(file));
        }
        for (String file : List.of("group/s/settings.json", "group/s/mappings/note.txt")) {
            Files.writeString(scenarios.resolve(file), ""); assertNull(workspace.findMappingScenario(file));
        }
        expect(WorkspaceErrorCode.NOT_FOUND, () -> workspace.findMappingScenario("group/s/mappings/missing.json"));
        expect(WorkspaceErrorCode.NOT_FILE, () -> workspace.findMappingScenario("group/s/mappings"));
        expect(WorkspaceErrorCode.INVALID_PATH, () -> workspace.findMappingScenario("../escape.json"));
        Files.createSymbolicLink(scenarios.resolve("alias"), scenarios.resolve("group"));
        expect(WorkspaceErrorCode.FORBIDDEN_PATH, () -> workspace.findMappingScenario("alias/s/mappings/a.json"));
    }

}
