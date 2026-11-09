package local.zeta.wiremock;

import static org.junit.Assert.*;
import local.zeta.api.common.ZetaRequestGuard;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.extension.ExtensionFactory;
import com.github.tomakehurst.wiremock.extension.Parameters;
import com.github.tomakehurst.wiremock.extension.ServeEventListener;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import com.github.tomakehurst.wiremock.verification.diff.DiffEventData;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import local.zeta.workspace.WorkspaceService;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.xml.sax.InputSource;

public class JournalSanitizationApiTest {
    private static final String SCENARIO = "masking";
    private static final String API = "/__admin/zeta/api";
    private static final String REQUEST_ONLY_SECRET = "REQUEST_ONLY_SECRET";
    private static final String MAPPING_KEEP_SECRET = "MAPPING_KEEP_SECRET";
    private static final String RESPONSE_KEEP_SECRET = "RESPONSE_KEEP_SECRET";
    private static final String URL_SECRET = REQUEST_ONLY_SECRET + "_url";
    private static final String ENCODED_URL_SECRET = REQUEST_ONLY_SECRET + "_encoded_url";
    private static final String AUTH_SECRET = REQUEST_ONLY_SECRET + "_authorization";
    private static final String COOKIE_SECRET = REQUEST_ONLY_SECRET + "_cookie";
    private static final String SET_COOKIE_SECRET = REQUEST_ONLY_SECRET + "_set_cookie";
    private static final String REFERER_SECRET = REQUEST_ONLY_SECRET + "_referer";
    private static final String BODY_SECRET = REQUEST_ONLY_SECRET + "_body";
    private static final String NESTED_SECRET = REQUEST_ONLY_SECRET + "_nested_body";
    private static final String QUERY = "?visible=a%20b&token=" + URL_SECRET + "&visible=second&api%5Fkey=" + ENCODED_URL_SECRET;
    private static final String MASKED_QUERY = "?visible=a%20b&token=%5BREDACTED%5D&visible=second&api%5Fkey=%5BREDACTED%5D";
    private static final String REFERER = "https://example.test/start?token=" + REFERER_SECRET + "&visible=keep";
    private static final String RESPONSE_COOKIE = "session=" + RESPONSE_KEEP_SECRET + "_cookie; HttpOnly";

    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private final BlockingQueue<UUID> completed = new LinkedBlockingQueue<>();
    private final UUID mappingId = UUID.randomUUID();
    private WireMockServer server;
    private HttpClient client;
    private Path mappingFile;
    private String requestBody;
    private String responseBody;

    @Before public void start() throws Exception {
        Path scenarios = temporary.newFolder("scenarios").toPath().toAbsolutePath();
        Path responses = temporary.newFolder("responses").toPath().toAbsolutePath();
        Path nativeRoot = temporary.newFolder("native").toPath().toAbsolutePath();
        Files.createDirectories(nativeRoot.resolve("mappings"));
        Files.createDirectories(nativeRoot.resolve("__files"));
        Path mappings = Files.createDirectories(scenarios.resolve(SCENARIO + "/mappings"));
        requestBody = Json.write(Map.of("password", BODY_SECRET, "nested", Map.of("token", NESTED_SECRET),
                "visible", "ordinary-body", "count", 7));
        responseBody = Json.write(Map.of("password", RESPONSE_KEEP_SECRET, "visible", "ordinary-response"));
        mappingFile = Files.writeString(mappings.resolve("rule.json"), Json.write(Map.of(
                "id", mappingId.toString(), "priority", 2,
                "request", Map.of("method", "POST", "urlPath", "/service",
                        "headers", Map.of("Authorization", Map.of("matches", "Bearer .+"))),
                "response", Map.of("status", 201, "body", responseBody,
                        "headers", Map.of("Content-Type", "application/json", "Set-Cookie", RESPONSE_COOKIE,
                                "X-Response-Visible", "ordinary-response-header")),
                "metadata", Map.of("password", MAPPING_KEEP_SECRET, "visible", "ordinary-mapping"))));
        WorkspaceService workspace = new WorkspaceService(scenarios, responses, 1048576);
        assertTrue(ServiceLoader.load(ExtensionFactory.class).stream()
                .anyMatch(provider -> provider.type().equals(ZetaExtensionFactory.class)));
        ExtensionFactory factory = services -> List.of(new ZetaExtension(workspace, services.getAdmin()), new ZetaRequestGuard("https://project.test"),
                new ServeEventListener() {
                    @Override public String getName() { return "sanitization-test-completion"; }
                    @Override public void afterComplete(ServeEvent event, Parameters parameters) {
                        completed.add(event.getId());
                    }
                });
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort()
                .usingFilesUnderDirectory(nativeRoot.toString()).extensions(factory));
        server.start();
        client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        HttpResponse<String> activation = client.send(HttpRequest.newBuilder(URI.create(server.baseUrl() + API + "/scenarios/activate")).header("X-Zeta-Request", "1")
                .timeout(Duration.ofSeconds(5)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"path\":\"masking\"}")).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(activation.body(), 200, activation.statusCode());
        assertTrue(server.getServeEvents().getServeEvents().isEmpty());
    }

    @After public void stop() { if (server != null) server.stop(); }

    private Map<?, ?> get(String path) throws Exception {
        HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create(server.baseUrl() + API + path)).header("X-Zeta-Request", "1")
                .timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(response.body(), 200, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));
        return Json.read(response.body(), Map.class);
    }

    private ServeEvent service(String path, String body, String contentType, int expectedStatus) throws Exception {
        HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create(server.baseUrl() + path)).header("X-Zeta-Request", "1")
                .timeout(Duration.ofSeconds(5)).header("Content-Type", contentType)
                .header("Authorization", "Bearer " + AUTH_SECRET)
                .header("Cookie", "session=" + COOKIE_SECRET + "; theme=light")
                .header("Set-Cookie", "request-session=" + SET_COOKIE_SECRET + "; Path=/")
                .header("Referer", REFERER).header("X-Visible", "ordinary-request-header")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(response.body(), expectedStatus, response.statusCode());
        // The native journal has completed its update before snapshots are compared.
        UUID id = completed.poll(5, TimeUnit.SECONDS);
        assertNotNull("ServeEvent did not complete", id);
        var stored = server.getServedStub(id);
        assertTrue(stored.isPresent());
        ServeEvent event = stored.getItem();
        assertNativeRequest(event, path, body, contentType);
        if (expectedStatus == 201) {
            assertEquals(response.body(), event.getResponse().getBodyAsString());
            assertEquals(responseBody, response.body());
            assertEquals(RESPONSE_COOKIE, response.headers().firstValue("Set-Cookie").orElseThrow());
            assertEquals("ordinary-response-header", response.headers().firstValue("X-Response-Visible").orElseThrow());
        } else {
            // Native unmatched diagnostics live in DIFF, separately from LoggedResponse.body.
            assertTrue(event.getDiffSubEvent().isPresent());
            DiffEventData diff = event.getDiffSubEvent().get().getDataAs(DiffEventData.class);
            assertEquals(response.statusCode(), diff.getStatus());
            assertEquals(response.body(), diff.getReport());
        }
        return event;
    }

    private ServeEvent matchedRequest() throws Exception {
        return service("/service" + QUERY, requestBody, "application/json", 201);
    }

    private void assertNativeRequest(ServeEvent event, String path, String body, String contentType) {
        assertEquals(path, event.getRequest().getUrl());
        assertArrayEquals(body.getBytes(StandardCharsets.UTF_8), event.getRequest().getBody());
        assertEquals(contentType, event.getRequest().getHeader("Content-Type"));
        assertEquals("Bearer " + AUTH_SECRET, event.getRequest().getHeader("Authorization"));
        assertEquals("session=" + COOKIE_SECRET + "; theme=light", event.getRequest().getHeader("Cookie"));
        assertEquals("request-session=" + SET_COOKIE_SECRET + "; Path=/", event.getRequest().getHeader("Set-Cookie"));
        assertEquals(REFERER, event.getRequest().getHeader("Referer"));
    }

    private List<?> header(Map<?, ?> headers, String name) {
        return (List<?>) headers.entrySet().stream().filter(entry -> name.equalsIgnoreCase(entry.getKey().toString()))
                .findFirst().orElseThrow().getValue();
    }

    private Map<?, ?> assertMaskedRequest(Map<?, ?> detail, String maskedUrl, byte[] originalBody, String contentType) {
        assertEquals(maskedUrl, detail.get("url"));
        Map<?, ?> request = (Map<?, ?>) detail.get("request");
        assertEquals(Set.of("timestamp", "method", "url", "headers", "body"), request.keySet());
        assertEquals(maskedUrl, request.get("url"));
        assertEquals("POST", request.get("method"));
        assertEquals(detail.get("timestamp"), request.get("timestamp"));
        Map<?, ?> headers = (Map<?, ?>) request.get("headers");
        assertEquals(List.of(contentType), header(headers, "Content-Type"));
        assertEquals(List.of("[REDACTED]"), header(headers, "Authorization"));
        assertEquals(List.of("session=[REDACTED]; theme=[REDACTED]"), header(headers, "Cookie"));
        assertEquals(List.of("[REDACTED]"), header(headers, "Set-Cookie"));
        assertEquals(List.of("https://example.test/start?token=%5BREDACTED%5D&visible=keep"), header(headers, "Referer"));
        assertEquals(List.of("ordinary-request-header"), header(headers, "X-Visible"));
        assertFalse(request.containsKey("bodyAsBase64"));
        assertFalse(((Map<?, ?>) detail.get("response")).containsKey("bodyAsBase64"));
        assertFalse(Json.write(request).contains(REQUEST_ONLY_SECRET));
        assertFalse(Json.write(request).contains(Base64.getEncoder().encodeToString(originalBody)));
        return request;
    }

    private void assertMaskedJsonBody(Map<?, ?> request) {
        assertEquals(Map.of("password", "[REDACTED]", "nested", Map.of("token", "[REDACTED]"),
                "visible", "ordinary-body", "count", 7), Json.read((String) request.get("body"), Map.class));
    }

    private void assertUnchangedDefinitionAndResponse(Map<?, ?> detail, StubMapping nativeMapping) {
        Map<?, ?> mapping = (Map<?, ?>) detail.get("mapping");
        assertEquals(mappingId.toString(), mapping.get("id"));
        assertEquals(Map.of("path", "masking/mappings/rule.json", "available", true), mapping.get("file"));
        Map<?, ?> definition = (Map<?, ?>) mapping.get("definition");
        assertEquals(Json.read(Json.write(nativeMapping), Map.class), definition);
        assertEquals(MAPPING_KEEP_SECRET, ((Map<?, ?>) definition.get("metadata")).get("password"));
        assertEquals("ordinary-mapping", ((Map<?, ?>) definition.get("metadata")).get("visible"));
        assertEquals(responseBody, ((Map<?, ?>) definition.get("response")).get("body"));
        Map<?, ?> response = (Map<?, ?>) detail.get("response");
        assertEquals(201, response.get("status"));
        assertEquals(responseBody, response.get("body"));
        assertEquals(Map.of("password", RESPONSE_KEEP_SECRET, "visible", "ordinary-response"),
                Json.read((String) response.get("body"), Map.class));
        assertEquals(List.of(RESPONSE_COOKIE), header((Map<?, ?>) response.get("headers"), "Set-Cookie"));
        assertEquals(List.of("ordinary-response-header"), header((Map<?, ?>) response.get("headers"), "X-Response-Visible"));
    }

    @Test public void matchedListAndDetailMaskRequestsButKeepDefinitionAndActualResponse() throws Exception {
        byte[] source = Files.readAllBytes(mappingFile);
        ServeEvent event = matchedRequest();
        StubMapping nativeMapping = server.getStubMapping(mappingId).getItem();
        String nativeJournal = Json.write(server.getServeEvents());
        String nativeDefinition = Json.write(nativeMapping);
        Map<?, ?> listing = get("/requests?scenario=masking");
        assertEquals(1, listing.get("total"));
        assertEquals(List.of("masking"), listing.get("scenarios"));
        List<?> rows = (List<?>) listing.get("requests");
        assertEquals(1, rows.size());
        Map<?, ?> row = (Map<?, ?>) rows.get(0);
        assertEquals(Set.of("id", "timestamp", "scenario", "noScenario", "method", "url", "status", "matched"), row.keySet());
        assertEquals(event.getId().toString(), row.get("id"));
        assertEquals("/service" + MASKED_QUERY, row.get("url"));
        assertEquals("masking", row.get("scenario"));
        assertEquals(false, row.get("noScenario"));
        assertEquals(true, row.get("matched"));
        assertEquals("POST", row.get("method"));
        assertEquals(201, row.get("status"));
        assertFalse(Json.write(row).contains(REQUEST_ONLY_SECRET));
        Map<?, ?> detail = get("/requests/" + event.getId());
        assertEquals(row.get("url"), detail.get("url"));
        assertEquals(row.get("scenario"), detail.get("scenario"));
        assertEquals(row.get("matched"), detail.get("matched"));
        assertMaskedJsonBody(assertMaskedRequest(detail, "/service" + MASKED_QUERY, event.getRequest().getBody(), "application/json"));
        assertUnchangedDefinitionAndResponse(detail, nativeMapping);
        assertEquals(nativeJournal, Json.write(server.getServeEvents()));
        assertEquals(nativeDefinition, Json.write(server.getStubMapping(mappingId).getItem()));
        assertArrayEquals(source, Files.readAllBytes(mappingFile));
    }

    @Test public void suspiciousUnmatchedDiagnosticsAreHiddenWithoutChangingTheNativeEvent() throws Exception {
        ServeEvent event = service("/missing" + QUERY, requestBody, "application/json", 404);
        assertTrue(event.getDiffSubEvent().orElseThrow().getDataAs(DiffEventData.class).getReport().contains(URL_SECRET));
        String nativeJournal = Json.write(server.getServeEvents());
        Map<?, ?> detail = get("/requests/" + event.getId());
        assertEquals(false, detail.get("matched"));
        assertEquals("masking", detail.get("scenario"));
        assertNull(detail.get("mapping"));
        assertMaskedJsonBody(assertMaskedRequest(detail, "/missing" + MASKED_QUERY, event.getRequest().getBody(), "application/json"));
        Map<?, ?> response = (Map<?, ?>) detail.get("response");
        assertEquals(404, response.get("status"));
        assertEquals(Map.of("Content-Type", List.of("text/plain;charset=utf-8")), response.get("headers"));
        assertEquals("[REDACTED]", response.get("body"));
        assertFalse(Json.write(response).contains(REQUEST_ONLY_SECRET));
        assertEquals(detail, get("/requests/" + event.getId()));
        assertEquals(nativeJournal, Json.write(server.getServeEvents()));
        assertNativeRequest(event, "/missing" + QUERY, requestBody, "application/json");
    }

    @Test public void repeatedReadsPreserveNativeObjectsFilesAndSubsequentServingBehavior() throws Exception {
        ServeEvent event = matchedRequest();
        StubMapping nativeMapping = server.getStubMapping(mappingId).getItem();
        byte[] source = Files.readAllBytes(mappingFile);
        var modified = Files.getLastModifiedTime(mappingFile);
        String nativeJournal = Json.write(server.getServeEvents());
        String nativeEvent = Json.write(event);
        String nativeDefinition = Json.write(nativeMapping);
        Map<?, ?> listing = get("/requests?scenario=masking");
        Map<?, ?> detail = get("/requests/" + event.getId());
        for (int i = 0; i < 3; i++) {
            assertEquals(listing, get("/requests?scenario=masking"));
            Map<?, ?> reread = get("/requests/" + event.getId());
            assertEquals(detail, reread);
            assertMaskedJsonBody(assertMaskedRequest(reread, "/service" + MASKED_QUERY, event.getRequest().getBody(), "application/json"));
            assertUnchangedDefinitionAndResponse(reread, nativeMapping);
            assertEquals(nativeJournal, Json.write(server.getServeEvents()));
            assertEquals(nativeDefinition, Json.write(server.getStubMapping(mappingId).getItem()));
            assertSame(nativeMapping, server.getStubMapping(mappingId).getItem());
            assertSame(event, server.getServedStub(event.getId()).getItem());
            assertArrayEquals(source, Files.readAllBytes(mappingFile));
            assertEquals(modified, Files.getLastModifiedTime(mappingFile));
        }
        ServeEvent later = matchedRequest();
        assertNotEquals(event.getId(), later.getId());
        assertEquals(2, server.getServeEvents().getServeEvents().size());
        assertEquals(nativeEvent, Json.write(server.getServedStub(event.getId()).getItem()));
        assertEquals(nativeDefinition, Json.write(server.getStubMapping(mappingId).getItem()));
        assertArrayEquals(source, Files.readAllBytes(mappingFile));
        assertEquals(modified, Files.getLastModifiedTime(mappingFile));
    }

    @Test public void xmlAndFormRequestBodiesUseTheHttpContentTypeInTheApiProjection() throws Exception {
        String xml = "<r><password>" + BODY_SECRET + "_xml</password><visible>ordinary-body</visible></r>";
        String form = "password=" + BODY_SECRET + "_form&visible=ordinary-body";
        for (String contentType : List.of("application/soap+xml", "application/x-www-form-urlencoded")) {
            String source = contentType.equals("application/soap+xml") ? xml : form;
            ServeEvent event = service("/service" + QUERY, source, contentType, 201);
            String nativeJournal = Json.write(server.getServeEvents());
            Map<?, ?> detail = get("/requests/" + event.getId());
            Map<?, ?> request = assertMaskedRequest(detail, "/service" + MASKED_QUERY, event.getRequest().getBody(), contentType);
            if (contentType.equals("application/soap+xml")) {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultInstance();
                factory.setNamespaceAware(true);
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
                var root = factory.newDocumentBuilder().parse(new InputSource(new StringReader((String) request.get("body")))).getDocumentElement();
                assertEquals("r", root.getLocalName());
                assertEquals(2, root.getChildNodes().getLength());
                assertEquals("[REDACTED]", root.getElementsByTagName("password").item(0).getTextContent());
                assertEquals("ordinary-body", root.getElementsByTagName("visible").item(0).getTextContent());
            } else {
                assertEquals("password=%5BREDACTED%5D&visible=ordinary-body", request.get("body"));
            }
            assertUnchangedDefinitionAndResponse(detail, server.getStubMapping(mappingId).getItem());
            assertEquals(nativeJournal, Json.write(server.getServeEvents()));
            assertNativeRequest(event, "/service" + QUERY, source, contentType);
        }
    }
}
