package local.zeta.wiremock;

import static org.junit.Assert.*;
import static com.github.tomakehurst.wiremock.client.WireMock.*;
import wiremock.com.fasterxml.jackson.databind.DeserializationFeature;
import wiremock.com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import local.zeta.wiremock.mapping.MappingException;
import local.zeta.wiremock.mapping.PreparedMapping;
import local.zeta.wiremock.mapping.WireMockMappingPreparer;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;
import local.zeta.workspace.WorkspaceService;

public class WireMockMappingsTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private Path scenarios;
    private Path responses;
    private Path mappings;
    private WorkspaceService workspace;
    private WireMockMappingPreparer preparer;
    private static final String VALID = "{\"request\":{\"method\":\"GET\",\"url\":\"/test\"},\"response\":{\"status\":201,\"body\":\"OK\"}}";

    @Before public void setup() throws Exception {
        scenarios = temporary.newFolder("scenarios").toPath().toAbsolutePath();
        responses = temporary.newFolder("responses").toPath().toAbsolutePath();
        mappings = Files.createDirectories(scenarios.resolve("group/quote/mappings"));
        workspace = new WorkspaceService(scenarios, responses, 4096);
        preparer = new WireMockMappingPreparer();
    }

    private Path source(String name, String content) throws Exception {
        Path path = mappings.resolve(name);
        Files.createDirectories(path.getParent());
        return Files.writeString(path, content, StandardCharsets.UTF_8);
    }

    private List<PreparedMapping> prepareScenario() {
        return preparer.prepareMappings("group/quote", workspace.listScenarioMappingPaths("group/quote"),
                workspace::readMappingFile);
    }

    private PreparedMapping single() {
        List<PreparedMapping> result = prepareScenario();
        assertEquals(1, result.size());
        assertThrows(UnsupportedOperationException.class, () -> result.clear());
        return result.get(0);
    }

    private void problem(WorkspaceErrorCode expected, String path) {
        assertEquals(expected, assertThrows(WorkspaceException.class, () -> workspace.listScenarioMappingPaths(path)).getProblem());
    }

    @Test public void emptyMappingsIsValid() {
        assertTrue(prepareScenario().isEmpty());
    }

    @Test public void oneMappingHasCanonicalPathsNativeIdMetadataAndNoPersistence() throws Exception {
        source("one.json", VALID);
        List<String> paths = workspace.listScenarioMappingPaths("group/./quote/");
        assertEquals(List.of("group/quote/mappings/one.json"), paths);
        assertEquals(VALID, workspace.readMappingFile(paths.get(0)));
        PreparedMapping prepared = preparer.prepareMappings("group/quote", paths, workspace::readMappingFile).get(0);
        StubMapping mapping = prepared.getMapping();
        assertEquals("group/quote/mappings/one.json", prepared.getSourcePath());
        assertNotNull(prepared.getId());
        assertEquals(mapping.getId(), prepared.getId());
        assertEquals("GET", mapping.getRequest().getMethod().getName());
        assertEquals("/test", mapping.getRequest().getUrl());
        assertEquals(201, mapping.getResponse().getStatus());
        assertEquals("OK", mapping.getResponse().getBody());
        assertEquals(Boolean.FALSE, mapping.isPersistent());
        assertFalse(mapping.shouldBePersisted());
        assertNull(mapping.getMetadata());
    }

    @Test public void recursiveMappingsAreSortedAndOtherFilesAreNeverDecoded() throws Exception {
        source("z.json", VALID);
        source("auth/deep/a.json", VALID);
        source("auth/b.json", VALID);
        for (String name : List.of("note.txt", "readme.md", "script.js", "upper.JSON", "no-extension")) {
            Files.write(source(name, ""), new byte[] {0, (byte) 0xff});
        }
        Files.writeString(source("large.txt", ""), "x".repeat(5000));
        Files.writeString(scenarios.resolve("group/quote/outside.json"), "not a mapping");
        Files.createDirectories(scenarios.resolve("unrelated/mappings"));
        Files.createSymbolicLink(scenarios.resolve("unrelated/mappings/link.json"), mappings.resolve("z.json"));
        List<String> paths = workspace.listScenarioMappingPaths("group/quote");
        List<String> expectedPaths = List.of("group/quote/mappings/auth/b.json", "group/quote/mappings/auth/deep/a.json",
                "group/quote/mappings/z.json");
        assertEquals(expectedPaths, paths);
        for (String path : paths) assertEquals(VALID, workspace.readMappingFile(path));
        List<PreparedMapping> result = preparer.prepareMappings("group/quote", paths, workspace::readMappingFile);
        assertEquals(expectedPaths, result.stream().map(PreparedMapping::getSourcePath).collect(java.util.stream.Collectors.toList()));
        assertEquals(3, result.stream().map(PreparedMapping::getId).distinct().count());
    }

    @Test public void pathDiscoveryDoesNotDecodeOrSnapshotJsonContents() throws Exception {
        Path file = source("one.json", "");
        Files.write(file, new byte[] {(byte) 0xFF});
        List<String> paths = workspace.listScenarioMappingPaths("group/quote");
        assertEquals(List.of("group/quote/mappings/one.json"), paths);
        assertThrows(UnsupportedOperationException.class, () -> paths.clear());
        Files.writeString(file, VALID);
        assertEquals("OK", preparer.prepareMappings("group/quote", paths, workspace::readMappingFile)
                .get(0).getMapping().getResponse().getBody());
    }

    @Test public void eachFileIsParsedBeforeTheNextFileIsRead() throws Exception {
        source("a-first.json", "{broken");
        source("z-last.json", VALID);
        List<String> paths = workspace.listScenarioMappingPaths("group/quote");
        List<String> reads = new java.util.ArrayList<>();
        MappingException failure = assertThrows(MappingException.class,
                () -> preparer.prepareMappings("group/quote", paths, path -> {
                    reads.add(path);
                    return workspace.readMappingFile(path);
                }));
        assertEquals(paths.get(0), failure.getSourcePath());
        assertEquals(List.of(paths.get(0)), reads);
    }

    @Test public void mappingReadsRejectFinalAndParentLinksIntroducedAfterDiscovery() throws Exception {
        Path file = source("nested/a.json", VALID);
        String path = workspace.listScenarioMappingPaths("group/quote").get(0);
        Path outside = Files.writeString(responses.resolve("a.json"), VALID);
        Files.delete(file);
        Files.createSymbolicLink(file, outside);
        WorkspaceException finalLink = assertThrows(WorkspaceException.class, () -> workspace.readMappingFile(path));
        assertEquals(WorkspaceErrorCode.FORBIDDEN_PATH, finalLink.getProblem());
        Files.delete(file);
        Files.writeString(file, VALID);
        Files.move(file.getParent(), mappings.resolve("moved"));
        Files.createSymbolicLink(file.getParent(), responses);
        try {
            WorkspaceException parentLink = assertThrows(WorkspaceException.class, () -> workspace.readMappingFile(path));
            assertEquals(WorkspaceErrorCode.FORBIDDEN_PATH, parentLink.getProblem());
        } finally { Files.delete(file.getParent()); }
        assertEquals(VALID, Files.readString(outside));
    }

    @Test public void invalidJsonFailsWithSourceAndReasonWithoutPartialSuccess() throws Exception {
        source("a-valid.json", VALID);
        Path invalid = source("deep/z-broken.json", "{invalid");
        MappingException error = assertThrows(MappingException.class, () -> prepareScenario());
        assertEquals("group/quote/mappings/deep/z-broken.json", error.getSourcePath());
        assertTrue(error.getMessage().contains(error.getSourcePath()));
        assertNotNull(error.getCause());
        Files.writeString(invalid, VALID);
        assertEquals(2, prepareScenario().size());
    }

    @Test public void nativeDeserializationRejectsNonMappingsAndInvalidWireMockDefinitions() throws Exception {
        for (String json : List.of("null", "[]", "42", "", "{} {}", "{\"request\":42}",
                "{\"response\":{\"status\":[]}}", "{\"request\":{\"urlPattern\":\"[\"}}",
                "{\"request\":{\"bodyPatterns\":[{\"unknownMatcher\":\"x\"}]}}", "{\"unrecognizedField\":true}")) {
            source("bad.json", json);
            MappingException error = assertThrows(json, MappingException.class, () -> prepareScenario());
            assertEquals("group/quote/mappings/bad.json", error.getSourcePath());
            assertTrue(error.getMessage().contains("Invalid WireMock mapping"));
        }
    }

    @Test public void nativeDefaultsRemainValidAndSharedMapperIsNotChanged() throws Exception {
        boolean before = Json.getObjectMapper().isEnabled(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        source("default.json", "{}");
        StubMapping mapping = single().getMapping();
        assertEquals("ANY", mapping.getRequest().getMethod().getName());
        assertEquals(200, mapping.getResponse().getStatus());
        assertEquals(before, Json.getObjectMapper().isEnabled(DeserializationFeature.FAIL_ON_TRAILING_TOKENS));
        source("default.json", "/* native comment */ {'response':{'body':'native quotes'}}");
        assertEquals("native quotes", single().getMapping().getResponse().getBody());
    }

    @Test public void explicitUuidAndNativeUuidAliasArePreserved() throws Exception {
        UUID id = UUID.randomUUID();
        for (String key : List.of("id", "uuid")) {
            source("one.json", "{\"" + key + "\":\"" + id + "\",\"persistent\":true}");
            assertEquals(id, single().getId());
            assertFalse(single().getMapping().shouldBePersisted());
        }
    }

    @Test public void absentAndNullIdsUseNativeRuntimeUuidsWithoutWritingFiles() throws Exception {
        for (String json : List.of("{}", "{\"id\":null}", "{\"uuid\":null}")) {
            Path file = source("one.json", json);
            UUID first = single().getId();
            assertNotNull(first);
            assertNotEquals(first, single().getId());
            assertEquals(json, Files.readString(file));
        }
    }

    @Test public void malformedUuidIsAFileError() throws Exception {
        source("one.json", "{\"id\":\"invalid-uuid\"}");
        assertTrue(assertThrows(MappingException.class, () -> prepareScenario()).getMessage().contains("one.json"));
    }

    @Test public void duplicateEffectiveUuidsReportBothFiles() throws Exception {
        UUID id = UUID.randomUUID();
        source("a.json", "{\"id\":\"" + id + "\"}");
        source("nested/b.json", "{\"uuid\":\"" + id + "\"}");
        MappingException error = assertThrows(MappingException.class, () -> prepareScenario());
        assertTrue(error.getMessage().contains(id.toString()));
        assertTrue(error.getMessage().contains("mappings/a.json"));
        assertTrue(error.getMessage().contains("mappings/nested/b.json"));
    }

    @Test public void preservesRichNativeFieldsAndUserMetadataWithoutDtoRoundTrip() throws Exception {
        String json = "{\"name\":\"rich\",\"priority\":2,\"scenarioName\":\"native-flow\","
                + "\"requiredScenarioState\":\"Started\",\"newScenarioState\":\"Done\","
                + "\"request\":{\"method\":\"POST\",\"urlPathTemplate\":\"/users/{id}\","
                + "\"pathParameters\":{\"id\":{\"equalTo\":\"7\"}},\"bodyPatterns\":[{\"matchesJsonPath\":\"$.name\"}]},"
                + "\"response\":{\"status\":202,\"bodyFileName\":\"shared.xml\",\"headers\":{\"X-Test\":\"yes\"},"
                + "\"transformers\":[\"response-template\"],\"transformerParameters\":{\"custom\":{\"x\":[1,true]}},\"fixedDelayMilliseconds\":3},"
                + "\"metadata\":{\"owner\":\"user\",\"nested\":{\"list\":[1,true,null]},\"scenarioPath\":\"user data\"},"
                + "\"postServeActions\":[{\"name\":\"custom-action\",\"parameters\":{\"x\":1}}],"
                + "\"serveEventListeners\":[{\"name\":\"custom-listener\",\"parameters\":{\"y\":2}}]}";
        source("rich.json", json);
        StubMapping expected = StubMapping.buildFrom(json);
        StubMapping actual = single().getMapping();
        ObjectNode expectedJson = (ObjectNode) Json.node(Json.write(expected));
        ObjectNode actualJson = (ObjectNode) Json.node(Json.write(actual));
        expectedJson.remove(List.of("id", "uuid", "persistent"));
        actualJson.remove(List.of("id", "uuid", "persistent"));
        assertEquals(expectedJson, actualJson);
        assertEquals("user", actual.getMetadata().getString("owner"));
        assertEquals("native-flow", actual.getScenarioName());
        assertEquals("Started", actual.getRequiredScenarioState());
        assertEquals("Done", actual.getNewScenarioState());
    }

    @Test public void allUserMetadataIncludingZetaIsPreserved() throws Exception {
        for (String value : List.of("null", "\"user value\"", "{\"custom\":1}")) {
            String json = "{\"metadata\":{\"zeta\":" + value + "}}";
            Path file = source("one.json", json);
            assertEquals(StubMapping.buildFrom(json).getMetadata(), single().getMapping().getMetadata());
            assertEquals(json, Files.readString(file));
        }
    }

    @Test public void bomUnicodeAndCrLfAreReadWithoutChangingOriginalBytes() throws Exception {
        String json = "\uFEFF{\r\n\"response\":{\"body\":\"Привет\"}}\r\n";
        Path file = source("one.json", json);
        byte[] bytes = Files.readAllBytes(file);
        assertEquals("Привет", single().getMapping().getResponse().getBody());
        assertArrayEquals(bytes, Files.readAllBytes(file));
    }

    @Test public void invalidUtf8AndBinaryTextAreWorkspaceErrorsWithFilePaths() throws Exception {
        for (byte[] bytes : List.of(new byte[] {(byte) 0xc3, 0x28}, new byte[] {'{', 0, '}'})) {
            Path file = source("bad.json", ""); Files.write(file, bytes);
            WorkspaceException error = assertThrows(WorkspaceException.class,
                    () -> prepareScenario());
            assertEquals(WorkspaceErrorCode.UNSUPPORTED_TEXT, error.getProblem());
            assertTrue(error.getMessage().contains("group/quote/mappings/bad.json"));
        }
    }

    @Test public void mappingsAtTheLimitArePreparedAndLargerFilesAreRejectedBeforeParsing() throws Exception {
        String json = " ".repeat(4096 - VALID.length()) + VALID;
        Path file = source("one.json", json);
        byte[] bytes = Files.readAllBytes(file);
        assertEquals(4096, bytes.length);
        List<String> paths = workspace.listScenarioMappingPaths("group/quote");
        assertEquals(json, workspace.readMappingFile(paths.get(0)));
        List<PreparedMapping> prepared = preparer.prepareMappings("group/quote", paths, workspace::readMappingFile);
        assertEquals(1, prepared.size());
        assertEquals("OK", prepared.get(0).getMapping().getResponse().getBody());
        assertArrayEquals(bytes, Files.readAllBytes(file));
        for (String oversized : List.of(json + " ", " ".repeat(4097))) {
            Files.writeString(file, oversized);
            WorkspaceException error = assertThrows(WorkspaceException.class,
                    () -> prepareScenario());
            assertEquals(WorkspaceErrorCode.FILE_TOO_LARGE, error.getProblem());
            assertTrue(error.getMessage().contains("group/quote/mappings/one.json"));
            assertEquals(oversized, Files.readString(file));
        }
    }

    @Test public void unsafePathsMissingDirectoriesAndNonScenariosAreRejected() throws Exception {
        for (String path : List.of("", "../quote", "group/../quote", "/tmp", "C:/temp", "group\\quote", "group/quote\n")) {
            problem(WorkspaceErrorCode.INVALID_PATH, path);
        }
        problem(WorkspaceErrorCode.INVALID_PATH, ".");
        problem(WorkspaceErrorCode.NOT_FOUND, "missing");
        problem(WorkspaceErrorCode.INVALID_PATH, "group");
        Files.createDirectories(scenarios.resolve("ordinary"));
        Files.writeString(scenarios.resolve("ordinary/mappings"), "file");
        problem(WorkspaceErrorCode.NOT_DIRECTORY, "ordinary");
        Files.createDirectories(mappings.resolve("nested/mappings"));
        problem(WorkspaceErrorCode.INVALID_PATH, "group/quote/mappings/nested");
        Files.writeString(scenarios.resolve("file.txt"), "file");
        problem(WorkspaceErrorCode.NOT_DIRECTORY, "file.txt");
    }

    @Test public void symlinksInScenarioParentsAndImmediateMappingsAreRejected() throws Exception {
        Files.createSymbolicLink(scenarios.resolve("alias"), scenarios.resolve("group"));
        problem(WorkspaceErrorCode.FORBIDDEN_PATH, "alias/quote");
        Files.createDirectory(scenarios.resolve("linked"));
        Files.createSymbolicLink(scenarios.resolve("linked/mappings"), mappings);
        problem(WorkspaceErrorCode.FORBIDDEN_PATH, "linked");
    }

    @Test public void symlinksToJsonDirectoriesAndIgnoredExtensionsAreAllRejected() throws Exception {
        Path outside = temporary.newFile("outside.json").toPath(); Files.writeString(outside, VALID);
        for (String name : List.of("link.json", "link.txt", "cycle")) {
            Path link = mappings.resolve(name);
            Files.createSymbolicLink(link, name.equals("cycle") ? mappings : outside);
            problem(WorkspaceErrorCode.FORBIDDEN_PATH, "group/quote");
            Files.delete(link);
        }
    }

    private Map<String, String> snapshot(Path root) throws Exception {
        Map<String, String> snapshot = new HashMap<>();
        try (var paths = Files.walk(root)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                String value = Files.isDirectory(path) ? "directory" : java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(path));
                snapshot.put(root.relativize(path).toString(), value + ":" + Files.getLastModifiedTime(path));
            }
        }
        return snapshot;
    }

    @Test public void preparationDoesNotChangeFilesRegisteredMappingsNativeStateOrRequestJournal() throws Exception {
        Path nativeRoot = temporary.newFolder("wiremock").toPath();
        Files.createDirectories(nativeRoot.resolve("mappings"));
        Files.createDirectories(nativeRoot.resolve("__files"));
        WireMockServer server = new WireMockServer(WireMockConfiguration.options().dynamicPort().usingFilesUnderDirectory(nativeRoot.toString()));
        server.start();
        try {
            server.stubFor(get(urlEqualTo("/native")).inScenario("external")
                    .whenScenarioStateIs("Started").willSetStateTo("Done").willReturn(ok("native")));
            assertEquals(200, HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                    URI.create(server.baseUrl() + "/native")).GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode());
            source("one.json", VALID);
            Map<String, String> files = snapshot(temporary.getRoot().toPath());
            String rules = Json.write(server.listAllStubMappings());
            String states = Json.write(server.getAllScenarios());
            String journal = Json.write(server.getServeEvents());
            assertEquals(1, prepareScenario().size());
            assertEquals(rules, Json.write(server.listAllStubMappings()));
            assertEquals(states, Json.write(server.getAllScenarios()));
            assertEquals(journal, Json.write(server.getServeEvents()));
            assertEquals(files, snapshot(temporary.getRoot().toPath()));
            source("bad.json", "{broken");
            files = snapshot(temporary.getRoot().toPath());
            assertThrows(MappingException.class, () -> prepareScenario());
            assertEquals(files, snapshot(temporary.getRoot().toPath()));
            assertEquals(rules, Json.write(server.listAllStubMappings()));
            assertEquals(states, Json.write(server.getAllScenarios()));
            assertEquals(journal, Json.write(server.getServeEvents()));
        } finally { server.stop(); }
    }
}
