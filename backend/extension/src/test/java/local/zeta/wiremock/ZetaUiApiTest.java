package local.zeta.wiremock;

import static org.junit.Assert.*;
import local.zeta.api.common.ZetaRequestGuard;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.extension.ExtensionFactory;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import local.zeta.workspace.WorkspaceService;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ZetaUiApiTest {
    private static final String UI = "/__admin/zeta/";
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private WireMockServer server;
    private HttpClient client;

    @Before public void start() throws Exception {
        Path scenarios = temporary.newFolder("scenarios").toPath().toAbsolutePath();
        Path mappings = Files.createDirectories(scenarios.resolve("sample/mappings"));
        Files.writeString(mappings.resolve("stub.json"),
                "{\"request\":{\"method\":\"GET\",\"url\":\"/ui-mock\"},\"response\":{\"body\":\"reply\"}}");
        Path nativeRoot = temporary.newFolder("native").toPath();
        Files.createDirectory(nativeRoot.resolve("mappings"));
        Path responses = Files.createDirectory(nativeRoot.resolve("__files")).toAbsolutePath();
        WorkspaceService workspace = new WorkspaceService(scenarios, responses, 1048576);
        ExtensionFactory factory = services -> List.of(new ZetaExtension(workspace, services.getAdmin()), new ZetaRequestGuard("https://project.test"));
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort()
                .usingFilesUnderDirectory(nativeRoot.toString()).extensions(factory));
        server.start();
        client = HttpClient.newHttpClient();
    }

    @After public void stop() { if (server != null) server.stop(); }

    private HttpResponse<byte[]> request(String method, String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(server.baseUrl() + path)).header("X-Zeta-Request", "1")
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<byte[]> get(String path) throws Exception { return request("GET", path, null); }

    private byte[] fixture(String name) throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/zeta/ui/" + name)) {
            assertNotNull(stream);
            return stream.readAllBytes();
        }
    }

    @Test public void servesIndexAliasesWithoutCreatingRuntimeMappings() throws Exception {
        for (String path : List.of("", "index.html", "index.html?v=%2e%2e")) {
            HttpResponse<byte[]> response = get(UI + path);
            assertEquals(200, response.statusCode());
            assertArrayEquals(fixture("index.html"), response.body());
            assertEquals("text/html; charset=utf-8", response.headers().firstValue("Content-Type").orElse(""));
            assertEquals("no-cache", response.headers().firstValue("Cache-Control").orElse(""));
            assertEquals("nosniff", response.headers().firstValue("X-Content-Type-Options").orElse(""));
        }
        assertTrue(server.getStubMappings().isEmpty());
    }

    @Test public void servesTextImagesFontsAndBinaryResourcesWithExactBytesAndMime() throws Exception {
        Map<String, String> types = Map.ofEntries(
                Map.entry("app.js", "text/javascript; charset=utf-8"),
                Map.entry("app.css", "text/css; charset=utf-8"),
                Map.entry("UPPER.CSS", "text/css; charset=utf-8"),
                Map.entry("logo.svg", "image/svg+xml"),
                Map.entry("icon.png", "image/png"),
                Map.entry("font.woff2", "font/woff2"),
                Map.entry("data.bin", "application/octet-stream"),
                Map.entry("settings.json", "application/json"),
                Map.entry("empty.bin", "application/octet-stream"));
        for (Map.Entry<String, String> entry : types.entrySet()) {
            HttpResponse<byte[]> response = get(UI + "assets/" + entry.getKey());
            assertEquals(entry.getKey(), 200, response.statusCode());
            assertArrayEquals(fixture("assets/" + entry.getKey()), response.body());
            assertEquals(entry.getValue(), response.headers().firstValue("Content-Type").orElse(""));
            assertEquals("nosniff", response.headers().firstValue("X-Content-Type-Options").orElse(""));
            assertEquals("no-cache", response.headers().firstValue("Cache-Control").orElse(""));
        }
    }

    @Test public void missingAssetsDirectoriesAndClientRoutesReturn404() throws Exception {
        for (String path : List.of("missing.js", "assets/missing.css", "assets", "assets/", "client/route")) {
            assertEquals(path, 404, get(UI + path).statusCode());
        }
    }

    @Test public void existingAndMissingApiRoutesRemainApiResponses() throws Exception {
        for (String path : List.of("scenarios", "files/scenarios", "files/responses", "requests?noScenario=true")) {
            HttpResponse<byte[]> response = get(UI + "api/" + path);
            assertEquals(path, 200, response.statusCode());
            assertTrue(response.headers().firstValue("Content-Type").orElse("").contains("application/json"));
            assertFalse(new String(response.body(), StandardCharsets.UTF_8).contains("<html>"));
        }
        for (String path : List.of("api", "api/", "api/hidden.html", "api/unknown/path")) {
            HttpResponse<byte[]> response = get(UI + path);
            assertEquals(path, 404, response.statusCode());
            assertEquals(0, response.body().length);
            assertFalse(response.headers().firstValue("Content-Type").orElse("").contains("text/html"));
        }
        HttpResponse<byte[]> missingJournal = get(UI + "api/requests/00000000-0000-0000-0000-000000000000");
        assertEquals(404, missingJournal.statusCode());
        assertTrue(new String(missingJournal.body(), StandardCharsets.UTF_8).contains("NOT_FOUND"));
    }

    @Test public void unsafeHttpPathsNeverServePackagedOrClasspathData() throws Exception {
        for (String path : List.of("../index.html", "assets/../index.html", "assets//app.js",
                "%2e%2e/index.html", "%252e%252e/index.html", "assets%2fapp.js", "assets%5capp.js",
                "index%2ehtml", "assets/app.js;param=x", "../../META-INF/MANIFEST.MF")) {
            int status = get(UI + path).statusCode();
            assertTrue(path + " returned " + status, status == 400 || status == 404);
        }
    }

    @Test public void uiSurvivesActivationStopAndNativeReset() throws Exception {
        byte[] index = get(UI).body();
        assertEquals(200, request("POST", UI + "api/scenarios/activate", "{\"path\":\"sample\"}").statusCode());
        assertEquals(200, get("/ui-mock").statusCode());
        assertEquals(200, get(UI).statusCode());
        assertArrayEquals(index, get(UI).body());
        assertEquals(200, request("POST", UI + "api/scenarios/stop", null).statusCode());
        assertEquals(404, get("/ui-mock").statusCode());
        assertEquals(200, get(UI).statusCode());
        assertArrayEquals(index, get(UI).body());
        assertEquals(200, request("POST", "/__admin/reset", null).statusCode());
        assertEquals(200, get(UI).statusCode());
        assertArrayEquals(index, get(UI).body());
        assertArrayEquals(fixture("assets/app.js"), get(UI + "assets/app.js").body());
        assertTrue(server.getStubMappings().isEmpty());
    }

    @Test public void nativeAdminAndServiceLoaderRegistrationArePreserved() throws Exception {
        assertTrue(ServiceLoader.load(ExtensionFactory.class).stream()
                .anyMatch(provider -> provider.type().equals(ZetaExtensionFactory.class)));
        HttpResponse<byte[]> mappings = get("/__admin/mappings");
        assertEquals(200, mappings.statusCode());
        assertTrue(new String(mappings.body(), StandardCharsets.UTF_8).contains("\"mappings\""));
        assertEquals(200, get("/__admin/health").statusCode());
        assertEquals(404, get("/__zeta/").statusCode());
    }
}
