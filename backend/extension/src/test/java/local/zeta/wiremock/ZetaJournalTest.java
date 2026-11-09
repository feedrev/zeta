package local.zeta.wiremock;

import static org.junit.Assert.*;
import local.zeta.api.common.ZetaRequestGuard;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.Admin;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.extension.ExtensionFactory;
import com.github.tomakehurst.wiremock.verification.diff.DiffEventData;
import local.zeta.workspace.WorkspaceService;
import java.io.StringReader;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.xml.sax.InputSource;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

public class ZetaJournalTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private Path scenarios, files, nativeRoot;
    private final AtomicReference<Admin> adapterAdmin = new AtomicReference<>();
    private WireMockServer server;
    private HttpClient client;

    @Before public void start() throws Exception {
        scenarios = temporary.newFolder("scenarios").toPath().toAbsolutePath();
        nativeRoot = temporary.newFolder("native").toPath();
        files = Files.createDirectories(nativeRoot.resolve("__files"));
        WorkspaceService workspace = new WorkspaceService(scenarios, files.toAbsolutePath(), 1048576);
        assertTrue(ServiceLoader.load(ExtensionFactory.class).stream()
                .anyMatch(provider -> provider.type().equals(ZetaExtensionFactory.class)));
        ExtensionFactory factory = services -> {
            adapterAdmin.set(services.getAdmin());
            Admin forwarding = (Admin) java.lang.reflect.Proxy.newProxyInstance(Admin.class.getClassLoader(),
                    new Class<?>[]{Admin.class}, (proxy, method, args) -> {
                        try { return method.invoke(adapterAdmin.get(), args); }
                        catch (java.lang.reflect.InvocationTargetException error) { throw error.getCause(); }
                    });
            return List.of(new ZetaExtension(workspace, forwarding), new ZetaRequestGuard("https://project.test"));
        };
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort()
                .usingFilesUnderDirectory(nativeRoot.toString()).maxRequestJournalEntries(300)
                .globalTemplating(true).extensions(factory));
        server.start();
        client = HttpClient.newHttpClient();
        mapping("a", "old", null);
        mapping("b", "other", null);
    }

    @After public void stop() { if (server != null) server.stop(); }

    private void mapping(String scenario, String body, Map<String, Object> response) throws Exception {
        Files.createDirectories(scenarios.resolve(scenario + "/mappings"));
        Files.writeString(scenarios.resolve(scenario + "/mappings/rule.json"), Json.write(Map.of(
                "request", Map.of("method", "ANY", "urlPath", "/service"),
                "response", response == null ? Map.of("status", 201, "body", body) : response)));
    }

    private HttpResponse<String> http(String method, String path, String body) throws Exception {
        return http(method, path, body, "application/json");
    }
    private HttpResponse<String> http(String method, String path, String body, String contentType) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(server.baseUrl() + path)).header("X-Zeta-Request", "1").timeout(java.time.Duration.ofSeconds(5))
                .header("Content-Type", contentType).method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
    private void assertXmlEquals(String expected, String actual) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        var parser = factory.newDocumentBuilder();
        var expectedRoot = parser.parse(new InputSource(new StringReader(expected))).getDocumentElement();
        var actualRoot = parser.parse(new InputSource(new StringReader(actual))).getDocumentElement();
        assertTrue("XML content differs", expectedRoot.isEqualNode(actualRoot));
    }
    private Map<?, ?> json(String path) throws Exception {
        HttpResponse<String> result = http("GET", "/__admin/zeta/api" + path, null);
        assertEquals(result.body(), 200, result.statusCode());
        return Json.read(result.body(), Map.class);
    }
    private void activate(String name) throws Exception {
        assertEquals(200, http("POST", "/__admin/zeta/api/scenarios/activate", Json.write(Map.of("path", name))).statusCode());
    }
    @SuppressWarnings("unchecked") private List<Map<String, Object>> rows(String query) throws Exception {
        return (List<Map<String, Object>>) json("/requests" + query).get("requests");
    }
    private String id(String query) throws Exception { return (String) rows(query).get(0).get("id"); }

    @Test public void activationClearsHistoryWhileStopKeepsGroupsForSelectiveClear() throws Exception {
        assertEquals(404, http("POST", "/missing?x=1", "<soap/>", "application/soap+xml").statusCode());
        String initial = id("?noScenario=true");
        activate("a");
        assertEquals(404, http("GET", "/__admin/zeta/api/requests/" + initial, null).statusCode());
        assertEquals("old", http("POST", "/service?x=1&x=2", "<Envelope/>", "application/soap+xml").body());
        String matched = id("?scenario=a");
        HttpResponse<String> nativeUnmatched = http("POST", "/missing", "text", "text/plain");
        assertEquals(404, nativeUnmatched.statusCode());
        Map<?, ?> unmatched = json("/requests/" + id("?scenario=a&unmatched=true"));
        assertEquals(false, unmatched.get("matched")); assertNull(unmatched.get("mapping"));
        Map<?, ?> diagnostic = (Map<?, ?>) unmatched.get("response");
        assertEquals(404, diagnostic.get("status"));
        assertEquals(Map.of("Content-Type", List.of("text/plain;charset=utf-8")), diagnostic.get("headers"));
        var diff = server.getServedStub(UUID.fromString((String) unmatched.get("id"))).getItem().getDiffSubEvent();
        if (diff.isPresent()) {
            String report = diff.get().getDataAs(DiffEventData.class).getReport();
            assertNotNull(report);
            assertTrue("Safe DIFF fixture exceeds the byte limit",
                    report.getBytes(StandardCharsets.UTF_8).length <= 1024 * 1024);
            String normalizedReport = report.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
            for (String word : List.of("authorization", "bearer", "token", "password", "passwd",
                    "secret", "apikey", "cookie", "sessionid")) {
                assertFalse("Safe DIFF fixture contains sensitive word: " + word, normalizedReport.contains(word));
            }
            assertEquals(report, diagnostic.get("body"));
        } else {
            assertEquals("[REDACTED]", diagnostic.get("body"));
        }
        assertEquals("[REDACTED]", ((Map<?, ?>) unmatched.get("request")).get("body"));
        Set<String> nativeIds = server.getServeEvents().getServeEvents().stream()
                .map(event -> event.getId().toString()).collect(Collectors.toSet());
        assertEquals(nativeIds, rows("").stream().map(row -> (String) row.get("id")).collect(Collectors.toSet()));
        Map<?, ?> detail = json("/requests/" + matched);
        assertEquals("a", detail.get("scenario"));
        assertEquals("/service?x=1&x=2", ((Map<?, ?>) detail.get("request")).get("url"));
        assertXmlEquals("<Envelope/>", (String) ((Map<?, ?>) detail.get("request")).get("body"));
        assertEquals("old", ((Map<?, ?>) detail.get("response")).get("body"));
        assertFalse(rows("?scenario=a").get(0).containsKey("request"));
        assertEquals(200, http("POST", "/__admin/zeta/api/scenarios/stop", null).statusCode());
        assertEquals(2, rows("?scenario=a").size());
        http("POST", "/missing-after-stop", null);
        String none = id("?noScenario=true");
        assertEquals(204, http("DELETE", "/__admin/zeta/api/requests?scenario=a", null).statusCode());
        assertTrue(rows("?scenario=a").isEmpty());
        assertEquals(1, rows("?noScenario=true").size());
        assertEquals(404, http("GET", "/__admin/zeta/api/requests/" + matched, null).statusCode());
        assertEquals(204, http("DELETE", "/__admin/zeta/api/requests?noScenario=true", null).statusCode());
        assertEquals(404, http("GET", "/__admin/zeta/api/requests/" + none, null).statusCode());
        http("POST", "/another-stopped-request", null);
        activate("b");
        assertTrue(rows("").isEmpty());
        http("GET", "/service", null);
        assertEquals(1, rows("?scenario=b").size());
    }

    @Test public void renderedBodiesAndHistoricalMappingsSurviveEditsRenameDeleteAndStop() throws Exception {
        Files.writeString(files.resolve("reply.xml"), "<reply>{{request.query.name}}</reply>");
        mapping("a", "", Map.of("status", 202, "headers", Map.of("Content-Type", "text/xml"),
                "bodyFileName", "reply.xml", "transformers", List.of("response-template")));
        activate("a");
        assertEquals("<reply>Alice</reply>", http("POST", "/service?name=Alice", "<soap/>", "application/soap+xml").body());
        String id = id("?scenario=a");
        Map<?, ?> original = json("/requests/" + id);
        assertXmlEquals("<reply>Alice</reply>", (String) ((Map<?, ?>) original.get("response")).get("body"));
        Map<?, ?> mapping = (Map<?, ?>) original.get("mapping");
        Object definition = mapping.get("definition");
        assertEquals(true, ((Map<?, ?>) mapping.get("file")).get("available"));
        assertEquals("a/mappings/rule.json", ((Map<?, ?>) mapping.get("file")).get("path"));
        String changed = Json.write(Map.of("request", Map.of("urlPath", "/service"),
                "response", Map.of("status", 200, "body", "new")));
        assertEquals(200, http("PUT", "/__admin/zeta/api/files/scenarios/content",
                Json.write(Map.of("path", "a/mappings/rule.json", "content", changed))).statusCode());
        assertEquals("new", http("GET", "/service", null).body());
        assertEquals(definition, ((Map<?, ?>) json("/requests/" + id).get("mapping")).get("definition"));
        assertEquals(200, http("PATCH", "/__admin/zeta/api/files/scenarios",
                "{\"path\":\"a/mappings/rule.json\",\"newName\":\"renamed.json\"}").statusCode());
        Map<?, ?> old = (Map<?, ?>) json("/requests/" + id).get("mapping");
        assertEquals("a/mappings/rule.json", ((Map<?, ?>) old.get("file")).get("path"));
        assertEquals(false, ((Map<?, ?>) old.get("file")).get("available"));
        http("GET", "/service", null);
        assertEquals("a/mappings/renamed.json", ((Map<?, ?>) ((Map<?, ?>) json("/requests/" + id("?scenario=a")).get("mapping")).get("file")).get("path"));
        assertEquals(204, http("DELETE", "/__admin/zeta/api/files/scenarios?path=a", null).statusCode());
        assertEquals(definition, ((Map<?, ?>) json("/requests/" + id).get("mapping")).get("definition"));
        assertXmlEquals("<reply>Alice</reply>", (String) ((Map<?, ?>) json("/requests/" + id).get("response")).get("body"));
        assertTrue(((List<?>) json("/requests").get("scenarios")).contains("a"));
    }

    @Test public void validatesFiltersPaginationAndIdsWithoutGlobalDeletion() throws Exception {
        // Deliberately wrong MIME: XML must not be exposed as successfully parsed JSON.
        assertEquals(404, http("POST", "/missing", "<soap/>", "application/json").statusCode());
        assertEquals("[REDACTED]", ((Map<?, ?>) json("/requests/" + id("?noScenario=true")).get("request")).get("body"));
        for (String query : List.of("?limit=0", "?limit=101", "?offset=-1", "?offset=1000001", "?limit=1&limit=2",
                "?noScenario=false", "?scenario=a&noScenario=true", "?scenario=../a", "?unmatched=yes", "?unknown=x", "?scenario=")) {
            assertEquals(query, 400, http("GET", "/__admin/zeta/api/requests" + query, null).statusCode());
        }
        assertEquals(400, http("DELETE", "/__admin/zeta/api/requests", null).statusCode());
        assertEquals(400, http("DELETE", "/__admin/zeta/api/requests?noScenario=true", "{}").statusCode());
        assertEquals(1, rows("?noScenario=true").size());
        assertEquals(400, http("GET", "/__admin/zeta/api/requests/bad-id", null).statusCode());
        assertEquals(404, http("GET", "/__admin/zeta/api/requests/" + UUID.randomUUID(), null).statusCode());
        activate("a"); http("GET", "/service", null); String first = id("?scenario=a");
        HttpResponse<String> sensitive = http("POST", "/missing?token=journal-secret",
                "{\"password\":\"journal-secret\",\"visible\":true}", "application/json");
        assertEquals(404, sensitive.statusCode());
        assertTrue(sensitive.body().contains("journal-secret"));
        String second = id("?scenario=a");
        Map<?, ?> masked = json("/requests/" + second);
        assertEquals(Map.of("password", "[REDACTED]", "visible", true),
                Json.read((String) ((Map<?, ?>) masked.get("request")).get("body"), Map.class));
        assertEquals("[REDACTED]", ((Map<?, ?>) masked.get("response")).get("body"));
        assertEquals("/missing?token=%5BREDACTED%5D", masked.get("url"));
        assertEquals(second, rows("?scenario=a&limit=1&offset=0").get(0).get("id"));
        assertEquals(first, rows("?scenario=a&limit=1&offset=1").get(0).get("id"));
        assertEquals(true, json("/requests?scenario=a&limit=1").get("hasMore"));
        assertTrue(rows("?scenario=a&offset=999").isEmpty());
    }

    @Test public void newActivationClearsHistoryAndNativeLimitEvictsOldestRequests() throws Exception {
        activate("a"); http("GET", "/service", null); String first = id("?scenario=a");
        activate("b");
        assertEquals(404, http("GET", "/__admin/zeta/api/requests/" + first, null).statusCode());
        http("GET", "/service", null);
        String firstCurrent = id("?scenario=b");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            List<Callable<Void>> jobs = new ArrayList<>();
            for (int i = 0; i < 301; i++) jobs.add(() -> { assertEquals(201, http("GET", "/service", null).statusCode()); return null; });
            for (Future<Void> future : pool.invokeAll(jobs)) future.get();
        } finally { pool.shutdownNow(); }
        assertTrue(server.getServeEvents().getServeEvents().size() <= 300);
        assertEquals(404, http("GET", "/__admin/zeta/api/requests/" + firstCurrent, null).statusCode());
        assertTrue(rows("?scenario=a").isEmpty());
        assertEquals(300, ((Number) json("/requests?scenario=b").get("total")).intValue());
    }

    @Test public void beforeMatchDoesNotWaitForLifecycleMonitorDuringSwitch() throws Exception {
        activate("a"); http("GET", "/service", null);
        Admin nativeAdmin = adapterAdmin.get();
        CountDownLatch resetting = new CountDownLatch(1), release = new CountDownLatch(1);
        Admin slow = (Admin) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Admin.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("resetMappings")) {
                        resetting.countDown();
                        if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
                    }
                    try { return method.invoke(nativeAdmin, args); }
                    catch (java.lang.reflect.InvocationTargetException error) { throw error.getCause(); }
                });
        adapterAdmin.set(slow);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<?> switching = pool.submit(() -> { activate("b"); return null; });
        try {
            assertTrue(resetting.await(2, TimeUnit.SECONDS));
            assertEquals("old", http("GET", "/service", null).body());
            assertFalse(switching.isDone());
            Map<?, ?> transition = json("/requests/" + id("?noScenario=true"));
            assertEquals(true, transition.get("noScenario"));
            assertNull(((Map<?, ?>) transition.get("mapping")).get("file"));
        } finally {
            release.countDown();
            try { switching.get(5, TimeUnit.SECONDS); }
            finally { pool.shutdownNow(); adapterAdmin.set(nativeAdmin); }
        }
        assertTrue(rows("?scenario=a").isEmpty());
        assertTrue(rows("?noScenario=true").isEmpty());
        http("GET", "/service", null); assertEquals(1, rows("?scenario=b").size());
    }
}
