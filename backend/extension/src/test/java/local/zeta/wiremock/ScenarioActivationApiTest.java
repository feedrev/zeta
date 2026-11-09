package local.zeta.wiremock;

import static org.junit.Assert.*;
import local.zeta.api.common.ZetaRequestGuard;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.extension.ExtensionFactory;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import local.zeta.workspace.WorkspaceService;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ScenarioActivationApiTest {
    private static final String API = "/__admin/zeta/api/scenarios";
    private static final int FILE_LIMIT = 512;
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private Path scenarios;
    private Path responses;
    private WireMockServer server;
    private HttpClient client;

    @Before public void start() throws Exception {
        scenarios = temporary.newFolder("scenarios").toPath().toAbsolutePath();
        Path nativeRoot = temporary.newFolder("native").toPath();
        Files.createDirectories(nativeRoot.resolve("mappings"));
        responses = Files.createDirectories(nativeRoot.resolve("__files")).toAbsolutePath();
        writeMapping("active/mappings/first.json", UUID.randomUUID(), "/first", "first reply");
        writeMapping("active/mappings/second.json", UUID.randomUUID(), "/second", "second reply");
        WorkspaceService workspace = new WorkspaceService(scenarios, responses, FILE_LIMIT);
        ExtensionFactory factory = services -> List.of(new ZetaExtension(workspace, services.getAdmin()), new ZetaRequestGuard("https://project.test"));
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort()
                .usingFilesUnderDirectory(nativeRoot.toString()).extensions(factory));
        server.start();
        client = HttpClient.newHttpClient();
    }

    @After public void stop() {
        if (server != null) server.stop();
    }

    @Test public void invalidMappingReturns422AndLeavesRuntimeStopped() throws Exception {
        Path mappings = Files.createDirectories(scenarios.resolve("invalid/mappings"));
        writeMapping("invalid/mappings/a-valid.json", UUID.randomUUID(), "/not-installed", "unused");
        Files.writeString(mappings.resolve("z-broken.json"), "{broken");
        assertRejectedActivationStopsRuntimeAndAllowsRecovery("invalid", 422, "INVALID_MAPPING");
    }

    @Test public void duplicateMappingIdsReturn422AndLeaveRuntimeStopped() throws Exception {
        UUID id = UUID.randomUUID();
        writeMapping("duplicate/mappings/first.json", id, "/duplicate-first", "bad first");
        writeMapping("duplicate/mappings/second.json", id, "/duplicate-second", "bad second");
        assertRejectedActivationStopsRuntimeAndAllowsRecovery("duplicate", 422, "INVALID_MAPPING");
    }

    @Test public void oversizedMappingReturns413AndLeavesRuntimeStopped() throws Exception {
        writeMapping("oversized/mappings/rule.json", UUID.randomUUID(), "/oversized", "unused");
        Path file = scenarios.resolve("oversized/mappings/rule.json");
        Files.writeString(file, " ".repeat(FILE_LIMIT + 1 - (int) Files.size(file)),
                java.nio.file.StandardOpenOption.APPEND);
        assertEquals(FILE_LIMIT + 1, Files.size(file));
        assertRejectedActivationStopsRuntimeAndAllowsRecovery("oversized", 413, "FILE_TOO_LARGE");
    }

    @Test public void invalidUtf8DuringPreparationReturns415AndLeavesRuntimeStopped() throws Exception {
        Path mappings = Files.createDirectories(scenarios.resolve("invalid-utf8/mappings"));
        Files.write(mappings.resolve("rule.json"), new byte[] {(byte) 0xFF});
        assertRejectedActivationStopsRuntimeAndAllowsRecovery("invalid-utf8", 415, "UNSUPPORTED_TEXT");
    }

    @Test public void configuredMappingCountLimitReturns422AndAllowsRecovery() throws Exception {
        configureLimits(2, 20971520L);
        for (int i = 0; i < 3; i++) {
            writeMapping("count/mappings/nested/deep/" + i + ".json", UUID.randomUUID(), "/count-" + i, "ok");
        }
        assertRejectedActivationStopsRuntimeAndAllowsRecovery("count", 422, "SCENARIO_LIMIT_EXCEEDED");
    }

    @Test public void configuredByteLimitReturns422AndAllowsRecovery() throws Exception {
        long limit = Files.size(scenarios.resolve("active/mappings/first.json"))
                + Files.size(scenarios.resolve("active/mappings/second.json"));
        configureLimits(100, limit);
        for (String name : List.of("a", "nested/z")) {
            writeMapping("bytes/mappings/" + name + ".json", UUID.randomUUID(), "/bytes-" + name, "ж😀");
            Path file = scenarios.resolve("bytes/mappings/" + name + ".json");
            Files.writeString(file, " ".repeat(FILE_LIMIT - (int) Files.size(file)),
                    java.nio.file.StandardOpenOption.APPEND);
        }
        assertRejectedActivationStopsRuntimeAndAllowsRecovery("bytes", 422, "SCENARIO_LIMIT_EXCEEDED");
    }

    private void configureLimits(int mappings, long bytes) {
        server.stop();
        WorkspaceService workspace = WorkspaceService.fromEnvironment(Map.of(
                "ZETA_SCENARIOS_ROOT", scenarios.toString(), "ZETA_RESPONSES_ROOT", responses.toString(),
                "ZETA_MAX_FILE_BYTES", Integer.toString(FILE_LIMIT),
                "ZETA_MAX_SCENARIO_MAPPINGS", Integer.toString(mappings),
                "ZETA_MAX_SCENARIO_MAPPING_BYTES", Long.toString(bytes)));
        ExtensionFactory factory = services -> List.of(new ZetaExtension(workspace, services.getAdmin()), new ZetaRequestGuard("https://project.test"));
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort()
                .usingFilesUnderDirectory(responses.getParent().toString()).extensions(factory));
        server.start();
    }

    @Test public void invalidRequestsAndMissingScenariosDoNotStopTheActiveScenario() throws Exception {
        Files.createDirectories(scenarios.resolve("ordinary"));
        assertEquals(200, http("POST", API + "/activate", Json.write(Map.of("path", "active"))).statusCode());
        assertServingResponse("/first", "first reply");
        Map<?, ?> before = state();
        String definitions = Json.write(server.listAllStubMappings());
        UUID eventId = server.getServeEvents().getServeEvents().get(0).getId();
        for (String body : List.of("{}", "{broken", "{\"path\":1}")) {
            assertEquals(400, http("POST", API + "/activate", body).statusCode());
            assertEquals(before, state());
        }
        for (String path : List.of("missing", "ordinary", "../outside", "active/mappings")) {
            int expected = path.equals("missing") ? 404 : 400;
            assertEquals(expected, http("POST", API + "/activate", Json.write(Map.of("path", path))).statusCode());
            assertEquals(before, state());
            assertEquals(definitions, Json.write(server.listAllStubMappings()));
            assertTrue(server.getServedStub(eventId).isPresent());
        }
    }

    @Test public void workspaceReadsReturn413WhileNativeBodyFileNameStillServesTheFile() throws Exception {
        String content = "x".repeat(FILE_LIMIT + 1);
        for (String area : List.of("scenarios", "responses")) {
            Files.writeString((area.equals("scenarios") ? scenarios : responses).resolve("large.txt"), content);
            HttpResponse<String> rejected = http("GET", "/__admin/zeta/api/files/" + area
                    + "/content?path=large.txt", null);
            assertEquals(rejected.body(), 413, rejected.statusCode());
            assertEquals("FILE_TOO_LARGE", ((Map<?, ?>) Json.read(rejected.body(), Map.class).get("error")).get("code"));
        }
        Path mappings = Files.createDirectories(scenarios.resolve("file-response/mappings"));
        Files.writeString(mappings.resolve("rule.json"), Json.write(Map.of(
                "request", Map.of("method", "GET", "url", "/native-response"),
                "response", Map.of("status", 200, "bodyFileName", "large.txt"))));
        HttpResponse<String> activation = http("POST", API + "/activate", Json.write(Map.of("path", "file-response")));
        assertEquals(activation.body(), 200, activation.statusCode());
        assertServingResponse("/native-response", content);
    }

    private void assertRejectedActivationStopsRuntimeAndAllowsRecovery(String path, int status, String code) throws Exception {
        HttpResponse<String> activation = http("POST", API + "/activate", Json.write(Map.of("path", "active")));
        assertEquals(activation.body(), 200, activation.statusCode());
        Map<?, ?> state = state();
        assertEquals("active", state.get("activeScenario"));
        assertEquals(false, state.get("cleanupRequired"));
        assertEquals(2, ((List<?>) state.get("installedMappings")).size());
        List<StubMapping> installed = List.copyOf(server.listAllStubMappings().getMappings());
        assertEquals(2, installed.size());
        assertServingResponse("/first", "first reply");
        assertServingResponse("/second", "second reply");

        HttpResponse<String> rejected = http("POST", API + "/activate", Json.write(Map.of("path", path)));
        assertEquals(rejected.body(), status, rejected.statusCode());
        assertEquals(code, ((Map<?, ?>) Json.read(rejected.body(), Map.class).get("error")).get("code"));
        Map<?, ?> stopped = state();
        assertNull(stopped.get("activeScenario"));
        assertEquals(false, stopped.get("cleanupRequired"));
        assertEquals(List.of(), stopped.get("installedMappings"));
        assertTrue(server.listAllStubMappings().getMappings().isEmpty());
        assertTrue(server.getServeEvents().getServeEvents().isEmpty());
        for (StubMapping mapping : installed) assertFalse(server.getStubMapping(mapping.getId()).isPresent());
        HttpResponse<String> recovery = http("POST", API + "/activate", Json.write(Map.of("path", "active")));
        assertEquals(recovery.body(), 200, recovery.statusCode());
        assertEquals("active", state().get("activeScenario"));
        assertServingResponse("/first", "first reply");
        assertServingResponse("/second", "second reply");
    }

    private void assertServingResponse(String path, String body) throws Exception {
        HttpResponse<String> response = http("GET", path, null);
        assertEquals(response.body(), 200, response.statusCode());
        assertEquals(body, response.body());
    }

    private void writeMapping(String path, UUID id, String url, String body) throws Exception {
        Path file = scenarios.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, Json.write(Map.of("id", id.toString(),
                "request", Map.of("method", "GET", "url", url),
                "response", Map.of("status", 200, "body", body))));
    }

    private HttpResponse<String> http(String method, String path, String body) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(server.baseUrl() + path)).header("X-Zeta-Request", "1")
                .timeout(Duration.ofSeconds(5)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private Map<?, ?> state() throws Exception {
        HttpResponse<String> response = http("GET", API, null);
        assertEquals(response.body(), 200, response.statusCode());
        return Json.read(response.body(), Map.class);
    }
}
