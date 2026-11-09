package local.zeta.wiremock;

import static org.junit.Assert.*;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ZetaRequestGuardHttpTest {
    private static final String API = "/__admin/zeta/api/";
    private static final String ORIGIN = "https://project.test";
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private WireMockServer server;
    private HttpClient client;
    private Path scenarios;
    private Path responses;

    @Before public void start() throws Exception {
        Path root = temporary.newFolder("native").toPath();
        Files.createDirectory(root.resolve("mappings"));
        responses = Files.createDirectory(root.resolve("__files"));
        scenarios = temporary.newFolder("scenarios").toPath();
        Path mappings = Files.createDirectories(scenarios.resolve("sample/mappings"));
        Files.writeString(mappings.resolve("rule.json"), "{\"request\":{\"url\":\"/guard-mock\"},\"response\":{\"body\":\"ok\"},"
                + "\"scenarioName\":\"guard-flow\",\"requiredScenarioState\":\"Started\",\"newScenarioState\":\"NEXT\"}");
        for (String file : List.of("notes.txt", "rename.txt", "delete.txt")) {
            Files.writeString(scenarios.resolve("sample/" + file), "original");
            Files.writeString(responses.resolve(file), "original");
        }
        Map<String, String> environment = Map.of("ZETA_SCENARIOS_ROOT", scenarios.toString(),
                "ZETA_RESPONSES_ROOT", responses.toString(), "ZETA_ALLOWED_ORIGINS", ORIGIN);
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort()
                .usingFilesUnderDirectory(root.toString()).extensions(new ZetaExtensionFactory(environment)));
        server.start();client = HttpClient.newHttpClient();
        assertEquals(200, send("POST", API + "scenarios/activate", "{\"path\":\"sample\"}", "X-Zeta-Request", "1").statusCode());
        assertEquals(200, send("GET", "/guard-mock", null).statusCode());
    }

    @After public void stop() { if (server != null) server.stop(); }

    private HttpResponse<String> send(String method, String path, String body, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(server.baseUrl() + path)).timeout(Duration.ofSeconds(5));
        if (body != null) request.header("Content-Type", "application/json");
        if (headers.length > 0) request.headers(headers);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private Map<String, Object> snapshot() throws Exception {
        Map<String, String> files = new TreeMap<>();
        for (Path root : List.of(scenarios, responses)) {
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path p : paths.sorted().collect(Collectors.toList())) {
                    files.put(root.getFileName() + "/" + root.relativize(p), Files.isDirectory(p) ? "directory" : Base64.getEncoder().encodeToString(Files.readAllBytes(p)));
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();result.put("files", files);
        result.put("state", send("GET", API + "scenarios", null).body());
        result.put("mappings", send("GET", "/__admin/mappings", null).body());
        result.put("nativeStates", send("GET", "/__admin/scenarios", null).body());
        result.put("journal", send("GET", "/__admin/requests", null).body());
        return result;
    }

    private String[][] mutations() {
        return new String[][] {
            {"POST", "scenarios/activate", "{\"path\":\"sample\"}", "200"},
            {"POST", "scenarios/stop", null, "200"},
            {"PUT", "files/scenarios/content", "{\"path\":\"sample/notes.txt\",\"content\":\"changed\"}", "200"},
            {"POST", "files/scenarios", "{\"path\":\"sample/new.txt\",\"type\":\"file\"}", "201"},
            {"PATCH", "files/scenarios", "{\"path\":\"sample/rename.txt\",\"newName\":\"renamed.txt\"}", "200"},
            {"DELETE", "files/scenarios?path=sample/delete.txt", null, "204"},
            {"PUT", "files/responses/content", "{\"path\":\"notes.txt\",\"content\":\"changed\"}", "200"},
            {"POST", "files/responses", "{\"path\":\"new.txt\",\"type\":\"file\"}", "201"},
            {"PATCH", "files/responses", "{\"path\":\"rename.txt\",\"newName\":\"renamed.txt\"}", "200"},
            {"DELETE", "files/responses?path=delete.txt", null, "204"},
            {"DELETE", "requests?scenario=sample", null, "204"}
        };
    }

    private void denied(HttpResponse<String> response) {
        assertEquals(response.body(), 403, response.statusCode());
        assertEquals(Map.of("error", Map.of("code", "REQUEST_ORIGIN_DENIED", "message", "Request origin is not permitted")), Json.read(response.body(), Map.class));
    }

    @Test public void rejectsEveryMutationBeforeDtoParsingWithoutAnySideEffects() throws Exception {
        Map<String, Object> before = snapshot();
        for (String[] route : mutations()) {
            denied(send(route[0], API + route[1], route[2], "Origin", "https://evil.test", "X-Zeta-Request", "1"));
            denied(send(route[0], API + route[1], route[2] == null ? null : "{broken", "Origin", "null"));
            denied(send(route[0], API + route[1], route[2]));
            denied(send(route[0], API + route[1], route[2], "Sec-Fetch-Site", "same-origin", "X-Zeta-Request", "1"));
            assertEquals(route[0] + " " + route[1], before, snapshot());
        }
    }

    @Test public void permitsAllElevenMutationsForExplicitClients() throws Exception {
        for (String[] route : mutations()) {
            HttpResponse<String> response = send(route[0], API + route[1], route[2], "X-Zeta-Request", "1");
            assertEquals(route[0] + " " + route[1] + ": " + response.body(), Integer.parseInt(route[3]), response.statusCode());
        }
    }

    @Test public void permitsAllElevenMutationsForSameOriginBrowserHeadersWithoutMarker() throws Exception {
        for (String[] route : mutations()) {
            HttpResponse<String> response = send(route[0], API + route[1], route[2], "Origin", ORIGIN, "Sec-Fetch-Site", "same-origin");
            assertEquals(route[1] + ": " + response.body(), Integer.parseInt(route[3]), response.statusCode());
        }
    }

    @Test public void protectsAllReadRoutesAndLeavesStaticReadsOpen() throws Exception {
        String id = server.getAllServeEvents().get(0).getId().toString();
        List<String> routes = List.of("scenarios", "files/scenarios", "files/scenarios/content?path=sample/notes.txt",
                "files/responses", "files/responses/content?path=notes.txt", "requests?scenario=sample", "requests/" + id);
        Map<String, Object> before = snapshot();
        for (String route : routes) {
            assertEquals(route, 200, send("GET", API + route, null).statusCode());
            assertEquals(route, 200, send("GET", API + route, null, "Sec-Fetch-Site", "same-origin").statusCode());
            assertEquals(route, 200, send("GET", API + route, null, "Origin", ORIGIN).statusCode());
            for (String[] headers : List.of(new String[]{"Origin", "https://evil.test"}, new String[]{"Origin", "null"},
                    new String[]{"Sec-Fetch-Site", "cross-site"}, new String[]{"Sec-Fetch-Site", "same-site"},
                    new String[]{"Sec-Fetch-Site", "none"}, new String[]{"Origin", ORIGIN, "Sec-Fetch-Site", "cross-site", "X-Zeta-Request", "1"})) {
                denied(send("GET", API + route, null, headers));
            }
        }
        assertEquals(before, snapshot());
        for (String path : List.of("", "index.html", "assets/app.js", "assets/app.css")) {
            assertEquals(200, send("GET", "/__admin/zeta/" + path, null, "Origin", "https://evil.test", "Sec-Fetch-Site", "cross-site").statusCode());
        }
        assertEquals(403, send("HEAD", API + "scenarios", null, "Origin", "null").statusCode());
    }

    @Test public void successfulCorsPreflightNeverAuthorizesActualRequest() throws Exception {
        Map<String, Object> before = snapshot();
        HttpResponse<String> preflight = send("OPTIONS", API + "files/responses?path=delete.txt", null,
                "Origin", "https://evil.test", "Access-Control-Request-Method", "DELETE", "Access-Control-Request-Headers", "x-zeta-request");
        assertEquals(200, preflight.statusCode());
        assertTrue(preflight.headers().firstValue("Access-Control-Allow-Origin").isPresent());
        denied(send("DELETE", API + "files/responses?path=delete.txt", null, "Origin", "https://evil.test", "X-Zeta-Request", "1"));
        assertEquals(before, snapshot());
    }

    @Test public void rejectsDuplicateHeadersAndMethodOverridesOnRealHttp() throws Exception {
        Map<String, Object> before = snapshot();
        for (String[] headers : List.of(new String[]{"Origin", ORIGIN, "origin", ORIGIN},
                new String[]{"Origin", ORIGIN, "Origin", "https://evil.test"},
                new String[]{"X-Zeta-Request", "1", "X-Zeta-Request", "1"},
                new String[]{"Origin", ORIGIN, "Sec-Fetch-Site", "same-origin", "Sec-Fetch-Site", "same-origin"},
                new String[]{"X-Zeta-Request", "1, 1"})) {
            denied(send("POST", API + "scenarios/stop", null, headers));
        }
        for (String header : List.of("X-HTTP-Method", "X-HTTP-Method-Override", "X-Method-Override")) {
            denied(send("GET", API + "scenarios", null, header, "DELETE"));
            denied(send("POST", API + "scenarios/stop", null, header, "GET", "X-Zeta-Request", "1"));
        }
        denied(send("GET", API + "scenarios?_method=DELETE", null));
        assertEquals(before, snapshot());
    }

    @Test public void alternateUrlsCannotBypassReadOrMutationChecks() throws Exception {
        Map<String, Object> before = snapshot();
        for (String path : List.of("/__admin/zeta/api/scenarios/stop?x=1", "/__admin/zeta/api/scenarios/stop/",
                "/__admin/__admin/zeta/api/scenarios/stop", "/__admin/zeta/__admin/api/scenarios/stop",
                "/__admin//zeta/api/scenarios/stop", "/__admin/zeta/api/./scenarios/stop",
                "/__admin/zeta/api/../api/scenarios/stop", "/__admin/%73hmitrix/api/scenarios/stop",
                "/__admin/zeta%2fapi/scenarios/stop", "/__admin/zeta%252fapi/scenarios/stop", "/__admin/Zeta/api/scenarios/stop")) {
            int status = send("POST", path, null).statusCode();
            assertTrue(path + ": " + status, List.of(400, 403, 404, 405).contains(status));
            assertEquals(path, before, snapshot());
        }
        for (String path : List.of("/__admin/zeta/api/scenarios?x=1", "/__admin/zeta/api/scenarios/",
                "/__admin/__admin/zeta/api/scenarios", "/__admin/zeta/__admin/api/scenarios",
                "/__admin/zeta/api/./scenarios", "/__admin/%73hmitrix/api/scenarios",
                "/__admin/zeta%2fapi/scenarios", "/__admin/zeta%252fapi/scenarios")) {
            int status = send("GET", path, null, "Origin", "https://evil.test").statusCode();
            assertTrue(path + ": " + status, List.of(400, 403, 404, 405).contains(status));
        }
        denied(send("POST", "/__admin/zeta/future", null));
        assertEquals(before, snapshot());
    }

    @Test public void nativeAdminAndMockEndpointsAreNotGuarded() throws Exception {
        assertEquals(200, send("GET", "/__admin/mappings", null, "Origin", "null", "Sec-Fetch-Site", "cross-site").statusCode());
        assertEquals(200, send("POST", "/__admin/reset", null, "Origin", "https://evil.test").statusCode());
        server.stubFor(com.github.tomakehurst.wiremock.client.WireMock.post("/ordinary-mock")
                .willReturn(com.github.tomakehurst.wiremock.client.WireMock.aResponse().withStatus(203)));
        assertEquals(203, send("POST", "/ordinary-mock", "hello", "Origin", "https://evil.test").statusCode());
    }

    @Test public void factoryRequiresExplicitValidConfigurationWithoutReadingMachineEnvironment() {
        for (Map<String, String> config : List.of(Map.<String, String>of(), Map.of("ZETA_ALLOWED_ORIGINS", "null"))) {
            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> new ZetaExtensionFactory(config).create(null));
            assertTrue(failure.getMessage().contains("ZETA_ALLOWED_ORIGINS"));
        }
    }
}
