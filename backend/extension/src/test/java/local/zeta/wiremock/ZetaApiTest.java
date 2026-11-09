package local.zeta.wiremock;

import static org.junit.Assert.*;
import com.github.tomakehurst.wiremock.admin.AdminTask;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.common.url.PathParams;
import com.github.tomakehurst.wiremock.core.Admin;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import local.zeta.api.ZetaApi;
import local.zeta.wiremock.mapping.WireMockMappingAdapter;
import local.zeta.runtime.ZetaJournal;
import local.zeta.runtime.ZetaService;
import local.zeta.workspace.WorkspaceService;

public class ZetaApiTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private final Map<String, AdminTask> routes = new LinkedHashMap<>();
    private Path responses;
    private Path scenarios;
    private final AtomicReference<Admin> adapterAdmin = new AtomicReference<>();

    @Before public void setup() throws Exception {
        scenarios = temporary.newFolder("scenarios").toPath().toAbsolutePath();
        responses = temporary.newFolder("responses").toPath().toAbsolutePath();
        adapterAdmin.set((Admin) Proxy.newProxyInstance(Admin.class.getClassLoader(), new Class<?>[]{Admin.class},
                (proxy, method, args) -> { throw new AssertionError("Unexpected native call: " + method.getName()); }));
        // The adapter keeps this proxy; fault tests switch only its delegate.
        Admin forwarding = (Admin) Proxy.newProxyInstance(Admin.class.getClassLoader(), new Class<?>[]{Admin.class},
                (proxy, method, args) -> {
                    try { return method.invoke(adapterAdmin.get(), args); }
                    catch (InvocationTargetException failure) { throw failure.getCause(); }
                });
        WorkspaceService workspace = new WorkspaceService(scenarios, responses, 32);
        ZetaJournal journal = new ZetaJournal();
        ZetaService service = new ZetaService(workspace, new WireMockMappingAdapter(forwarding), journal);
        new ZetaApi(workspace, service, journal).contributeAdminApiRoutes(new Router() {
            @Override public void add(RequestMethod method, String path, Class<? extends AdminTask> type) {
                fail("Routes must use the initialized workspace instance");
            }
            @Override public void add(RequestMethod method, String path, AdminTask task) {
                assertNull(routes.put(method + " " + path, task));
            }
        });
    }

    private ResponseDefinition request(String route, String query) {
        return request("GET", route, query, "");
    }

    private ResponseDefinition request(String method, String route, String query, String content) {
        LoggedRequest request = Json.read(Json.write(Map.of("url", route + query, "absoluteUrl", "http://localhost" + route + query,
                "method", method, "headers", Map.of(), "bodyAsBase64", java.util.Base64.getEncoder().encodeToString(content.getBytes(java.nio.charset.StandardCharsets.UTF_8)))), LoggedRequest.class);
        return routes.get(method + " " + route).execute(adapterAdmin.get(), ServeEvent.of(request), new PathParams());
    }

    private Map<?, ?> body(ResponseDefinition response) { return Json.read(response.getBody(), Map.class); }

    private void error(String query, int status, String code) {
        ResponseDefinition response = request("/zeta/api/files/responses/content", query);
        assertEquals(status, response.getStatus());
        Map<?, ?> error = (Map<?, ?>) body(response).get("error");
        assertEquals(code, error.get("code"));
        assertNotNull(error.get("message"));
        assertFalse(error.get("message").toString().contains(responses.toString()));
    }

    @Test public void registersFourGetRoutesAndResponseAndScenarioMutations() {
        assertEquals(18, routes.size());
        assertEquals(Set.of("GET /zeta/api/requests", "GET /zeta/api/requests/{id}", "DELETE /zeta/api/requests", "GET /zeta/api/scenarios", "POST /zeta/api/scenarios/activate", "POST /zeta/api/scenarios/stop",
                "GET /zeta/api/files/scenarios", "GET /zeta/api/files/scenarios/content",
                "GET /zeta/api/files/responses", "GET /zeta/api/files/responses/content",
                "PUT /zeta/api/files/responses/content", "PUT /zeta/api/files/scenarios/content", "POST /zeta/api/files/responses", "POST /zeta/api/files/scenarios", "PATCH /zeta/api/files/responses", "PATCH /zeta/api/files/scenarios", "DELETE /zeta/api/files/responses", "DELETE /zeta/api/files/scenarios"), routes.keySet());
    }

    @Test public void lifecycleRejectsInvalidBodiesAndTrailingJsonWithoutAdminCalls() {
        for (String text : List.of("", "null", "[]", "{broken", "{}", "{\"path\":1}",
                "{\"path\":\"s\",\"extra\":true}", "{\"path\":\"s\"} {}")) {
            ResponseDefinition response = request("POST", "/zeta/api/scenarios/activate", "", text);
            assertEquals(text, 400, response.getStatus());
            assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
        }
        Map<?, ?> stopped = body(request("GET", "/zeta/api/scenarios", "", ""));
        assertTrue(stopped.containsKey("activeScenario"));
        assertNull(stopped.get("activeScenario"));
        assertEquals(400, request("POST", "/zeta/api/scenarios/stop", "", "{}").getStatus());
        assertEquals(400, request("GET", "/zeta/api/scenarios", "?path=s", "").getStatus());
        assertEquals(400, request("GET", "/zeta/api/scenarios", "", "{}").getStatus());
    }

    @Test public void returnsTheDocumentedJsonEnvelopesAndDecodesThePathOnce() throws Exception {
        Files.writeString(responses.resolve("space + name.xml"), "<r>\u0414\u0430</r>\n");
        ResponseDefinition listing = request("/zeta/api/files/responses", "");
        assertEquals(200, listing.getStatus());
        assertEquals(List.of(Map.of("name", "space + name.xml", "type", "file")), body(listing).get("entries"));
        ResponseDefinition text = request("/zeta/api/files/responses/content", "?path=space%20%2B%20name.xml");
        assertEquals(200, text.getStatus());
        assertEquals(Map.of("content", "<r>\u0414\u0430</r>\n"), body(text));
        Files.writeString(responses.resolve("%2e%2e"), "literal name");
        assertEquals("literal name", body(request("/zeta/api/files/responses/content", "?path=%252e%252e")).get("content"));
    }

    @Test public void translatesFilesystemFailuresAndInvalidParameters() throws Exception {
        error("?path=missing", 404, "NOT_FOUND");
        error("?path=.", 400, "NOT_FILE");
        error("", 400, "INVALID_PATH");
        error("?path=", 400, "INVALID_PATH");
        error("?path=%2e%2e%2fsecret", 400, "INVALID_PATH");
        error("?path=%2Fetc%2Fpasswd", 400, "INVALID_PATH");
        error("?path=a&path=b", 400, "INVALID_REQUEST");
        error("?scope=responses&path=missing", 400, "INVALID_REQUEST");
        Files.writeString(responses.resolve("large"), "x".repeat(33));
        ResponseDefinition large = request("/zeta/api/files/responses/content", "?path=large");
        assertEquals(413, large.getStatus());
        assertEquals("FILE_TOO_LARGE", ((Map<?, ?>) body(large).get("error")).get("code"));
        Files.write(responses.resolve("binary"), new byte[] {0});
        error("?path=binary", 415, "UNSUPPORTED_TEXT");
        Files.createSymbolicLink(responses.resolve("link"), responses.resolve("large"));
        error("?path=link", 403, "FORBIDDEN_PATH");
    }
    @Test public void contentReadsEnforceTheConfiguredByteLimitForBothAreas() throws Exception {
        String boundary = "\uFEFF" + "ж".repeat(14) + "x";
        for (String area : List.of("scenarios", "responses")) {
            Path file = (area.equals("scenarios") ? scenarios : responses).resolve("boundary.txt");
            Files.writeString(file, boundary);
            ResponseDefinition accepted = request("/zeta/api/files/" + area + "/content", "?path=boundary.txt");
            assertEquals(200, accepted.getStatus());
            assertEquals(Map.of("content", boundary), body(accepted));
            Files.writeString(file, boundary + "x");
            ResponseDefinition rejected = request("/zeta/api/files/" + area + "/content", "?path=boundary.txt");
            assertEquals(413, rejected.getStatus());
            assertEquals("FILE_TOO_LARGE", ((Map<?, ?>) body(rejected).get("error")).get("code"));
        }
    }

    @Test public void treeRoutesReturnNestedMetadataAndRejectTheOldPathParameter() throws Exception {
        Files.createDirectories(responses.resolve("folder/deep"));
        Files.createDirectory(responses.resolve("empty"));
        Files.write(responses.resolve("folder/deep/binary.bin"), new byte[] {0, (byte) 0xff});
        var empty = Map.of("name", "empty", "type", "directory", "isScenario", false, "children", List.of());
        var deep = Map.of("name", "deep", "type", "directory", "isScenario", false,
                "children", List.of(Map.of("name", "binary.bin", "type", "file")));
        assertEquals(Map.of("entries", List.of(empty, Map.of("name", "folder", "type", "directory",
                "isScenario", false, "children", List.of(deep)))), body(request("/zeta/api/files/responses", "")));
        for (String route : List.of("/zeta/api/files/responses", "/zeta/api/files/scenarios")) {
            for (String query : List.of("?path=", "?path=folder", "?path=../other", "?scope=responses")) {
                ResponseDefinition response = request(route, query);
                assertEquals(400, response.getStatus());
                assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
            }
        }
    }

    private ResponseDefinition putScenario(String json) {
        return request("PUT", "/zeta/api/files/scenarios/content", "", json);
    }

    @Test public void scenarioPutSavesExistingFilesOnlyAndReturnsTheSameResultAsResponses() throws Exception {
        Files.createDirectories(scenarios.resolve("s/mappings"));
        Files.writeString(responses.resolve("keep.txt"), "response bytes");
        for (String path : List.of("s/mappings/calc.json", "s/body.xml", "s/note.txt", "file.config")) {
            Files.writeString(scenarios.resolve(path), "old");
            List<String> texts = path.equals("s/mappings/calc.json") ? List.of("{\"response\":{\"status\":200}}", "{}")
                    : List.of("{\"response\":{\"status\":200}}", "{invalid json", "<unclosed", "\ufeff\u041f\u0440\u0438\u0432\u0435\u0442\r\n\n\r", "");
            for (String text : texts) {
                ResponseDefinition saved = putScenario(Json.write(Map.of("path", path, "content", text)));
                assertEquals(200, saved.getStatus());
                assertEquals(Map.of("saved", true, "mappingUpdated", false), body(saved));
                assertArrayEquals(text.getBytes(java.nio.charset.StandardCharsets.UTF_8), Files.readAllBytes(scenarios.resolve(path)));
                assertEquals(Map.of("content", text), body(request("/zeta/api/files/scenarios/content", "?path=" + path)));
                assertEquals("response bytes", Files.readString(responses.resolve("keep.txt")));
            }
        }
    }

    @Test public void scenarioPutRejectsMalformedBodiesAndQueryParametersBeforeWriting() throws Exception {
        Files.writeString(scenarios.resolve("body.xml"), "old");
        for (String json : List.of("", "{", "[]", "null", "{}", "{\"path\":\"body.xml\"}", "{\"path\":1,\"content\":\"new\"}", "{\"path\":\"body.xml\",\"content\":null}", "{\"path\":\"body.xml\",\"content\":{}}", "{\"path\":\"body.xml\",\"content\":\"new\",\"scope\":\"scenarios\"}")) {
            ResponseDefinition response = putScenario(json);
            assertEquals(json, 400, response.getStatus());
            assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
            assertEquals("old", Files.readString(scenarios.resolve("body.xml")));
        }
        for (String query : List.of("?path=body.xml", "?scope=scenarios", "?path=a&path=b")) {
            ResponseDefinition response = request("PUT", "/zeta/api/files/scenarios/content", query,
                    Json.write(Map.of("path", "body.xml", "content", "new")));
            assertEquals(400, response.getStatus());
            assertEquals("old", Files.readString(scenarios.resolve("body.xml")));
        }
    }

    @Test public void scenarioPutUsesResponseErrorCodesForPathsTypesLinksTextAndSize() throws Exception {
        Files.writeString(scenarios.resolve("body.xml"), "old");
        Files.createSymbolicLink(scenarios.resolve("link"), scenarios.resolve("body.xml"));
        Object[][] cases = {{"missing", "new", 404, "NOT_FOUND"}, {"missing/child", "new", 404, "NOT_FOUND"},
                {".", "new", 400, "NOT_FILE"}, {"body.xml/child", "new", 400, "NOT_DIRECTORY"},
                {"", "new", 400, "INVALID_PATH"}, {"../secret", "new", 400, "INVALID_PATH"},
                {"link", "new", 403, "FORBIDDEN_PATH"}, {"body.xml", "ж".repeat(17), 413, "FILE_TOO_LARGE"},
                {"body.xml", "\u0000", 415, "UNSUPPORTED_TEXT"}};
        for (Object[] entry : cases) {
            ResponseDefinition response = putScenario(Json.write(Map.of("path", entry[0], "content", entry[1])));
            assertEquals(entry[2], response.getStatus());
            assertEquals(entry[3], ((Map<?, ?>) body(response).get("error")).get("code"));
            assertFalse(response.getBody().contains(scenarios.toString()));
            assertEquals("old", Files.readString(scenarios.resolve("body.xml")));
        }
    }

    private ResponseDefinition put(String json) {
        return request("PUT", "/zeta/api/files/responses/content", "", json);
    }

    @Test public void savesResponsesAndReturnsTheDocumentedResultWithoutMappingUpdates() throws Exception {
        Files.writeString(responses.resolve("body.xml"), "old");
        for (String text : List.of("\ufeff<r>\u0414\u0430</r>\r\n", "{invalid json", "")) {
            ResponseDefinition saved = put(Json.write(Map.of("path", "body.xml", "content", text)));
            assertEquals(200, saved.getStatus());
            assertEquals(Map.of("saved", true, "mappingUpdated", false), body(saved));
            assertEquals(Map.of("content", text), body(request("/zeta/api/files/responses/content", "?path=body.xml")));
        }
    }

    @Test public void rejectsMalformedSaveBodiesWithoutTouchingTheFile() throws Exception {
        Files.writeString(responses.resolve("body.xml"), "old");
        for (String json : List.of("", "{", "[]", "null", "{}", "{\"path\":\"body.xml\"}",
                "{\"path\":1,\"content\":\"new\"}", "{\"path\":\"body.xml\",\"content\":null}",
                "{\"path\":\"body.xml\",\"content\":{}}", "{\"path\":\"body.xml\",\"content\":\"new\",\"scope\":\"responses\"}")) {
            ResponseDefinition response = put(json);
            assertEquals(json, 400, response.getStatus());
            assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
            assertEquals("old", Files.readString(responses.resolve("body.xml")));
        }
        for (String query : List.of("?path=body.xml", "?scope=responses")) {
            assertEquals(400, request("PUT", "/zeta/api/files/responses/content", query,
                    Json.write(Map.of("path", "body.xml", "content", "new"))).getStatus());
        }
    }

    @Test public void translatesSavePathSizeAndTextErrors() throws Exception {
        Files.writeString(responses.resolve("body.xml"), "old");
        Files.createSymbolicLink(responses.resolve("link"), responses.resolve("body.xml"));
        Object[][] cases = {{"missing", "new", 404, "NOT_FOUND"}, {".", "new", 400, "NOT_FILE"},
                {"", "new", 400, "INVALID_PATH"}, {"../secret", "new", 400, "INVALID_PATH"},
                {"link", "new", 403, "FORBIDDEN_PATH"}, {"body.xml", "\u0436".repeat(17), 413, "FILE_TOO_LARGE"},
                {"body.xml", "\u0000", 415, "UNSUPPORTED_TEXT"}};
        for (Object[] entry : cases) {
            ResponseDefinition response = put(Json.write(Map.of("path", entry[0], "content", entry[1])));
            assertEquals(entry[2], response.getStatus());
            assertEquals(entry[3], ((Map<?, ?>) body(response).get("error")).get("code"));
            assertFalse(response.getBody().contains(responses.toString()));
            assertEquals("old", Files.readString(responses.resolve("body.xml")));
        }
    }

    private ResponseDefinition create(String json) {
        return request("POST", "/zeta/api/files/responses", "", json);
    }

    @Test public void createsObjectsWith201PathAndTypeAndExposesThemThroughExistingGets() {
        for (var object : List.of(Map.of("path", "empty", "type", "directory"),
                Map.of("path", "root.json", "type", "file"), Map.of("path", "empty/body.xml", "type", "file"))) {
            ResponseDefinition response = create(Json.write(object));
            assertEquals(201, response.getStatus());
            assertEquals(object, body(response));
        }
        assertEquals(Map.of("content", ""), body(request("/zeta/api/files/responses/content", "?path=empty/body.xml")));
        assertEquals(Map.of("entries", List.of(Map.of("name", "empty", "type", "directory", "isScenario", false,
                "children", List.of(Map.of("name", "body.xml", "type", "file"))), Map.of("name", "root.json", "type", "file"))),
                body(request("/zeta/api/files/responses", "")));
    }

    @Test public void creationRejectsMalformedBodiesAndUnsupportedTypes() {
        for (String json : List.of("", "{", "null", "[]", "{}", "{\"path\":\"x\"}",
                "{\"path\":1,\"type\":\"file\"}", "{\"path\":\"x\",\"type\":null}",
                "{\"path\":\"x\",\"type\":\"scenario\"}", "{\"path\":\"x\",\"type\":\"unknown\"}",
                "{\"path\":\"x\",\"type\":\"file\",\"content\":\"not allowed\"}")) {
            ResponseDefinition response = create(json);
            assertEquals(json, 400, response.getStatus());
            assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
            assertFalse(Files.exists(responses.resolve("x")));
        }
        for (String query : List.of("?path=x", "?scope=responses")) {
            assertEquals(400, request("POST", "/zeta/api/files/responses", query,
                    Json.write(Map.of("path", "x", "type", "file"))).getStatus());
        }
    }

    @Test public void creationTranslatesConflictsMissingParentsAndForbiddenPaths() throws Exception {
        Files.writeString(responses.resolve("existing"), "original");
        Files.createSymbolicLink(responses.resolve("link"), responses);
        for (String type : List.of("file", "directory")) {
            Object[][] cases = {{"existing", 409, "ALREADY_EXISTS"}, {"missing/child", 404, "NOT_FOUND"},
                    {"../outside", 400, "INVALID_PATH"}, {"", 400, "INVALID_PATH"}, {".", 400, "INVALID_PATH"},
                    {"link/child", 403, "FORBIDDEN_PATH"}};
            for (Object[] entry : cases) {
                ResponseDefinition response = create(Json.write(Map.of("path", entry[0], "type", type)));
                assertEquals(entry[1], response.getStatus());
                assertEquals(entry[2], ((Map<?, ?>) body(response).get("error")).get("code"));
                assertFalse(response.getBody().contains(responses.toString()));
            }
        }
        assertEquals("original", Files.readString(responses.resolve("existing")));
    }


    private ResponseDefinition rename(String json) {
        return request("PATCH", "/zeta/api/files/responses", "", json);
    }

    @Test public void renameReturnsTheUpdatedPathAndWorksWithTreeGetAndPut() throws Exception {
        Files.createDirectory(responses.resolve("folder"));
        Files.writeString(responses.resolve("folder/old.xml"), "<r/>\r\n");
        ResponseDefinition response = rename(Json.write(Map.of("path", "folder/old.xml", "newName", "new.xml")));
        assertEquals(200, response.getStatus());
        assertEquals(Map.of("path", "folder/new.xml"), body(response));
        error("?path=folder/old.xml", 404, "NOT_FOUND");
        assertEquals(Map.of("content", "<r/>\r\n"), body(request("/zeta/api/files/responses/content", "?path=folder/new.xml")));
        assertEquals(200, request("PUT", "/zeta/api/files/responses/content", "",
                Json.write(Map.of("path", "folder/new.xml", "content", "updated"))).getStatus());
        assertEquals("updated", Files.readString(responses.resolve("folder/new.xml")));
        assertEquals(Map.of("entries", List.of(Map.of("name", "folder", "type", "directory", "isScenario", false,
                "children", List.of(Map.of("name", "new.xml", "type", "file"))))), body(request("/zeta/api/files/responses", "")));
    }

    @Test public void renameRejectsMalformedBodiesAndQuerySelection() throws Exception {
        Files.writeString(responses.resolve("source"), "keep");
        for (String json : List.of("", "{", "null", "[]", "{}", "{\"path\":\"source\"}",
                "{\"path\":1,\"newName\":\"new\"}", "{\"path\":\"source\",\"newName\":null}",
                "{\"path\":\"source\",\"newName\":true}", "{\"path\":\"source\",\"newName\":\"new\",\"type\":\"file\"}")) {
            ResponseDefinition response = rename(json);
            assertEquals(json, 400, response.getStatus());
            assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
        }
        for (String query : List.of("?path=source", "?scope=responses")) {
            assertEquals(400, request("PATCH", "/zeta/api/files/responses", query,
                    Json.write(Map.of("path", "source", "newName", "new"))).getStatus());
        }
        assertEquals("keep", Files.readString(responses.resolve("source")));
        assertFalse(Files.exists(responses.resolve("new")));
    }

    @Test public void renameTranslatesConflictsMissingSourcesAndForbiddenPaths() throws Exception {
        Files.writeString(responses.resolve("source"), "source bytes");
        Files.writeString(responses.resolve("target"), "target bytes");
        Files.createSymbolicLink(responses.resolve("link"), responses);
        Object[][] cases = {{"source", "target", 409, "ALREADY_EXISTS"}, {"missing", "new", 404, "NOT_FOUND"},
                {"source", "dir/new", 400, "INVALID_PATH"}, {".", "new", 400, "INVALID_PATH"},
                {"", "new", 400, "INVALID_PATH"}, {"../source", "new", 400, "INVALID_PATH"},
                {"link/source", "new", 403, "FORBIDDEN_PATH"}, {"source", "link", 403, "FORBIDDEN_PATH"}};
        for (Object[] entry : cases) {
            ResponseDefinition response = rename(Json.write(Map.of("path", entry[0], "newName", entry[1])));
            assertEquals(entry[2], response.getStatus());
            assertEquals(entry[3], ((Map<?, ?>) body(response).get("error")).get("code"));
            assertFalse(response.getBody().contains(responses.toString()));
        }
        assertEquals("source bytes", Files.readString(responses.resolve("source")));
        assertEquals("target bytes", Files.readString(responses.resolve("target")));
    }


    private ResponseDefinition delete(String query) {
        return request("DELETE", "/zeta/api/files/responses", query, "");
    }

    @Test public void deleteReturns204WithoutABodyAndUpdatesTheTreeAndContentGets() throws Exception {
        Files.createDirectories(responses.resolve("parent/deep/empty"));
        Files.writeString(responses.resolve("parent/deep/body.xml"), "<r/>");
        Files.writeString(responses.resolve("space + \u0444\u0430\u0439\u043b.txt"), "root bytes");
        for (String query : List.of("?path=space%20%2B%20%D1%84%D0%B0%D0%B9%D0%BB.txt", "?path=parent/deep")) {
            ResponseDefinition response = delete(query);
            assertEquals(204, response.getStatus());
            assertTrue(response.getBody() == null || response.getBody().isEmpty());
        }
        error("?path=parent/deep/body.xml", 404, "NOT_FOUND");
        assertEquals(Map.of("entries", List.of(Map.of("name", "parent", "type", "directory", "isScenario", false, "children", List.of()))),
                body(request("/zeta/api/files/responses", "")));
    }

    @Test public void deleteRejectsMissingRepeatedOrLegacyParametersAndRequestBodies() throws Exception {
        Files.writeString(responses.resolve("keep"), "keep bytes");
        for (String query : List.of("", "?path=keep&path=keep", "?scope=responses&path=keep")) {
            ResponseDefinition response = delete(query);
            assertEquals(400, response.getStatus());
            assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
        }
        for (String json : List.of("{}", "null", "{\"path\":\"keep\"}")) {
            ResponseDefinition response = request("DELETE", "/zeta/api/files/responses", "?path=keep", json);
            assertEquals(400, response.getStatus());
            assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
        }
        assertEquals("keep bytes", Files.readString(responses.resolve("keep")));
    }

    @Test public void deleteTranslatesMissingObjectsInvalidPathsAndNestedLinks() throws Exception {
        Files.createDirectory(responses.resolve("target"));
        Files.writeString(responses.resolve("target/keep"), "keep bytes");
        Files.createSymbolicLink(responses.resolve("target/link"), responses);
        Object[][] cases = {{"?path=missing", 404, "NOT_FOUND"}, {"?path=", 400, "INVALID_PATH"},
                {"?path=.", 400, "INVALID_PATH"}, {"?path=..%2Foutside", 400, "INVALID_PATH"},
                {"?path=%2Ftmp%2Foutside", 400, "INVALID_PATH"}, {"?path=target/link", 403, "FORBIDDEN_PATH"},
                {"?path=target", 403, "FORBIDDEN_PATH"}};
        for (Object[] entry : cases) {
            ResponseDefinition response = delete((String) entry[0]);
            assertEquals(entry[1], response.getStatus());
            assertEquals(entry[2], ((Map<?, ?>) body(response).get("error")).get("code"));
            assertFalse(response.getBody().contains(responses.toString()));
        }
        assertEquals("keep bytes", Files.readString(responses.resolve("target/keep")));
        assertTrue(Files.isSymbolicLink(responses.resolve("target/link")));
    }


    private ResponseDefinition createScenario(String json) {
        return request("POST", "/zeta/api/files/scenarios", "", json);
    }

    @Test public void scenarioPostReturns201AndMakesGroupsScenariosAndEmptyFilesVisible() throws Exception {
        for (var object : List.of(Map.of("path", "team", "type", "directory"),
                Map.of("path", "team/success", "type", "scenario"),
                Map.of("path", "team/success/mappings/calc.json", "type", "file"),
                Map.of("path", "team/success/readme.txt", "type", "file"))) {
            ResponseDefinition response = createScenario(Json.write(object));
            assertEquals(201, response.getStatus());
            assertEquals(object, body(response));
        }
        assertEquals(Map.of("content", ""), body(request("/zeta/api/files/scenarios/content", "?path=team/success/mappings/calc.json")));
        assertEquals(Map.of("entries", List.of(Map.of("name", "team", "type", "directory", "isScenario", false,
                "children", List.of(Map.of("name", "success", "type", "directory", "isScenario", true,
                        "children", List.of(Map.of("name", "mappings", "type", "directory", "isScenario", false,
                                "children", List.of(Map.of("name", "calc.json", "type", "file"))), Map.of("name", "readme.txt", "type", "file"))))))),
                body(request("/zeta/api/files/scenarios", "")));
        try (var entries = Files.list(responses)) { assertEquals(0, entries.count()); }
    }

    @Test public void scenarioPostRejectsMalformedBodiesExtraFieldsAndQuerySelection() {
        for (String json : List.of("", "{", "null", "[]", "{}", "{\"path\":\"new\"}",
                "{\"path\":1,\"type\":\"file\"}", "{\"path\":\"new\",\"type\":null}",
                "{\"path\":\"new\",\"type\":\"other\"}", "{\"path\":\"new\",\"type\":\"file\",\"content\":\"x\"}")) {
            ResponseDefinition response = createScenario(json);
            assertEquals(json, 400, response.getStatus());
            assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
        }
        for (String query : List.of("?path=new", "?scope=scenarios")) {
            ResponseDefinition response = request("POST", "/zeta/api/files/scenarios", query,
                    Json.write(Map.of("path", "new", "type", "scenario")));
            assertEquals(400, response.getStatus());
            assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
        }
        assertFalse(Files.exists(scenarios.resolve("new")));
    }

    @Test public void scenarioPostTranslatesStructureConflictsAndFilesystemErrors() throws Exception {
        assertEquals(201, createScenario(Json.write(Map.of("path", "outer", "type", "scenario"))).getStatus());
        Files.createDirectory(scenarios.resolve("outer/aux"));
        assertEquals(400, createScenario(Json.write(Map.of("path", "mappings", "type", "directory"))).getStatus());
        Files.createSymbolicLink(scenarios.resolve("link"), scenarios);
        Object[][] cases = {{"outer", "directory", 409, "ALREADY_EXISTS"}, {"missing/child", "file", 404, "NOT_FOUND"},
                {"outer/child", "scenario", 400, "INVALID_PATH"}, {"outer/aux/mappings", "directory", 400, "INVALID_PATH"},
                {"../__files/new", "file", 400, "INVALID_PATH"},
                {"", "scenario", 400, "INVALID_PATH"}, {"link/new", "scenario", 403, "FORBIDDEN_PATH"}};
        for (Object[] entry : cases) {
            ResponseDefinition response = createScenario(Json.write(Map.of("path", entry[0], "type", entry[1])));
            assertEquals(entry[2], response.getStatus());
            assertEquals(entry[3], ((Map<?, ?>) body(response).get("error")).get("code"));
            assertFalse(response.getBody().contains(scenarios.toString()));
        }
        assertTrue(Files.isDirectory(scenarios.resolve("outer/mappings")));
        assertFalse(Files.exists(scenarios.resolve("outer/child")));
    }


    private ResponseDefinition renameScenario(String json) {
        return request("PATCH", "/zeta/api/files/scenarios", "", json);
    }

    @Test public void scenarioPatchReturns200UpdatedPathAndUpdatedTreeAndContent() throws Exception {
        Files.createDirectories(scenarios.resolve("group/s/mappings/deep"));
        Files.writeString(scenarios.resolve("group/s/mappings/deep/old.json"), "unchanged\r\n");
        for (var change : List.of(Map.of("path", "group/s/mappings/deep/old.json", "newName", "new.json"),
                Map.of("path", "group/s", "newName", "success-v2"), Map.of("path", "group", "newName", "team"))) {
            ResponseDefinition response = renameScenario(Json.write(change));
            assertEquals(200, response.getStatus());
            Path source = Path.of(change.get("path"));
            assertEquals(Map.of("path", source.resolveSibling(change.get("newName")).toString()), body(response));
        }
        assertEquals(Map.of("content", "unchanged\r\n"), body(request("/zeta/api/files/scenarios/content", "?path=team/success-v2/mappings/deep/new.json")));
        Map<?, ?> team = (Map<?, ?>) ((List<?>) body(request("/zeta/api/files/scenarios", "")).get("entries")).get(0);
        assertEquals("team", team.get("name"));
        assertEquals(true, ((Map<?, ?>) ((List<?>) team.get("children")).get(0)).get("isScenario"));
        try (var entries = Files.list(responses)) { assertEquals(0, entries.count()); }
    }

    @Test public void scenarioPostRejectsRootMappingsInAnEmptyWorkspace() {
        ResponseDefinition response = createScenario(Json.write(Map.of("path", "mappings", "type", "directory")));
        assertEquals(400, response.getStatus());
        assertEquals("INVALID_PATH", ((Map<?, ?>) body(response).get("error")).get("code"));
        assertFalse(Files.exists(scenarios.resolve("mappings")));
    }

    @Test public void scenarioPatchRejectsMalformedBodiesAndQuerySelection() throws Exception {
        Files.writeString(scenarios.resolve("source"), "keep");
        for (String json : List.of("", "{", "null", "[]", "{}", "{\"path\":\"source\"}",
                "{\"path\":1,\"newName\":\"new\"}", "{\"path\":\"source\",\"newName\":null}",
                "{\"path\":\"source\",\"newName\":true}", "{\"path\":\"source\",\"newName\":\"new\",\"type\":\"file\"}")) {
            ResponseDefinition response = renameScenario(json);
            assertEquals(json, 400, response.getStatus());
            assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
        }
        for (String query : List.of("?path=source", "?scope=scenarios")) {
            ResponseDefinition response = request("PATCH", "/zeta/api/files/scenarios", query,
                    Json.write(Map.of("path", "source", "newName", "new")));
            assertEquals(400, response.getStatus());
            assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
        }
        assertEquals("keep", Files.readString(scenarios.resolve("source")));
        assertFalse(Files.exists(scenarios.resolve("new")));
    }

    @Test public void scenarioPatchTranslatesPlacementConflictsAndFilesystemErrors() throws Exception {
        Files.createDirectories(scenarios.resolve("outer/mappings/deep"));
        Files.createDirectories(scenarios.resolve("outer/aux/plain"));
        Files.createDirectory(scenarios.resolve("plain"));
        Files.writeString(scenarios.resolve("source"), "keep");
        Files.createSymbolicLink(scenarios.resolve("link"), scenarios);
        Object[][] cases = {{"outer/mappings", "new", 400, "INVALID_PATH"}, {"outer/aux/plain", "mappings", 400, "INVALID_PATH"},
                {"plain", "mappings", 400, "INVALID_PATH"}, {"source", "plain", 409, "ALREADY_EXISTS"},
                {"source", "dir/new", 400, "INVALID_PATH"}, {"../source", "new", 400, "INVALID_PATH"},
                {"missing", "new", 404, "NOT_FOUND"}, {"link/source", "new", 403, "FORBIDDEN_PATH"},
                {"source", "link", 403, "FORBIDDEN_PATH"}};
        for (Object[] entry : cases) {
            ResponseDefinition response = renameScenario(Json.write(Map.of("path", entry[0], "newName", entry[1])));
            assertEquals(entry[2], response.getStatus());
            assertEquals(entry[3], ((Map<?, ?>) body(response).get("error")).get("code"));
            assertFalse(response.getBody().contains(scenarios.toString()));
        }
        assertTrue(Files.isDirectory(scenarios.resolve("outer/mappings/deep")));
        assertEquals("keep", Files.readString(scenarios.resolve("source")));
    }


    private ResponseDefinition deleteScenario(String query) {
        return request("DELETE", "/zeta/api/files/scenarios", query, "");
    }

    @Test public void scenarioDeleteReturns204WithoutBodyAndUpdatesTreeAndContentGets() throws Exception {
        Files.createDirectories(scenarios.resolve("group/a/mappings/deep"));
        Files.createDirectories(scenarios.resolve("group/b/mappings"));
        Files.writeString(scenarios.resolve("group/a/mappings/deep/calc.json"), "keep until deleted");
        Files.writeString(scenarios.resolve("group/a/readme"), "aux");
        Files.writeString(scenarios.resolve("neighbor"), "keep");
        Files.writeString(responses.resolve("keep.xml"), "response");
        for (String query : List.of("?path=group/a/readme", "?path=group/a/mappings/deep", "?path=group/a", "?path=group")) {
            ResponseDefinition response = deleteScenario(query);
            assertEquals(204, response.getStatus());
            assertTrue(response.getBody() == null || response.getBody().isEmpty());
        }
        assertEquals(Map.of("entries", List.of(Map.of("name", "neighbor", "type", "file"))), body(request("/zeta/api/files/scenarios", "")));
        assertEquals(404, request("/zeta/api/files/scenarios/content", "?path=group/a/mappings/deep/calc.json").getStatus());
        assertEquals("response", Files.readString(responses.resolve("keep.xml")));
        assertEquals("keep", Files.readString(scenarios.resolve("neighbor")));
    }

    @Test public void scenarioDeleteRejectsMalformedQueryAndAnyBodyBeforeTouchingTheFilesystem() throws Exception {
        Files.writeString(scenarios.resolve("keep"), "keep");
        for (String query : List.of("", "?path=keep&path=keep", "?scope=scenarios&path=keep")) {
            ResponseDefinition response = deleteScenario(query);
            assertEquals(400, response.getStatus());
            assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
        }
        for (String content : List.of("{}", "null", "[]", "{\"path\":\"keep\"}")) {
            ResponseDefinition response = request("DELETE", "/zeta/api/files/scenarios", "?path=keep", content);
            assertEquals(400, response.getStatus());
            assertEquals("INVALID_REQUEST", ((Map<?, ?>) body(response).get("error")).get("code"));
        }
        assertEquals("keep", Files.readString(scenarios.resolve("keep")));
    }

    @Test public void scenarioDeleteTranslatesServiceMappingsPathsLinksAndMissingObjectErrors() throws Exception {
        Files.createDirectories(scenarios.resolve("s/mappings/deep"));
        Files.writeString(scenarios.resolve("s/mappings/deep/keep"), "keep");
        Files.createSymbolicLink(scenarios.resolve("link"), scenarios);
        Object[][] cases = {{"?path=s/mappings", 400, "INVALID_PATH"}, {"?path=missing", 404, "NOT_FOUND"},
                {"?path=", 400, "INVALID_PATH"}, {"?path=.", 400, "INVALID_PATH"}, {"?path=..%2F__files", 400, "INVALID_PATH"},
                {"?path=link/s", 403, "FORBIDDEN_PATH"}, {"?path=link", 403, "FORBIDDEN_PATH"}};
        for (Object[] entry : cases) {
            ResponseDefinition response = deleteScenario((String) entry[0]);
            assertEquals(entry[1], response.getStatus());
            assertEquals(entry[2], ((Map<?, ?>) body(response).get("error")).get("code"));
            assertFalse(response.getBody().contains(scenarios.toString()));
        }
        Files.createSymbolicLink(scenarios.resolve("s/mappings/deep/link"), responses);
        assertEquals(403, deleteScenario("?path=s").getStatus());
        assertEquals("keep", Files.readString(scenarios.resolve("s/mappings/deep/keep")));
        assertTrue(Files.isDirectory(scenarios.resolve("s/mappings")));
    }

    @Test public void mappingPutRejectsInvalidDefinitionsBeforeWritingButAuxiliaryJsonIsNotParsed() throws Exception {
        Files.createDirectories(scenarios.resolve("s/mappings"));
        Path file = Files.writeString(scenarios.resolve("s/mappings/a.json"), "{}");
        for (String text : List.of("{broken", "null", "[]", "{\"request\":42}", "")) {
            ResponseDefinition response = putScenario(Json.write(Map.of("path", "s/mappings/a.json", "content", text)));
            assertEquals(422, response.getStatus()); assertEquals(false, body(response).get("saved"));
            assertEquals("INVALID_MAPPING", ((Map<?, ?>) body(response).get("error")).get("code"));
            assertTrue(response.getBody().contains("s/mappings/a.json")); assertEquals("{}", Files.readString(file));
        }
        Files.writeString(scenarios.resolve("s/settings.json"), "{}");
        assertEquals(200, putScenario(Json.write(Map.of("path", "s/settings.json", "content", "{broken"))).getStatus());
    }

    @Test public void savedFileSurvivesApplyFailureWhileRuntimeStopsAndNextPutIsFileOnly() throws Exception {
        Files.createDirectories(scenarios.resolve("s/mappings")); Files.writeString(scenarios.resolve("s/mappings/a.json"), "{}");
        var server = new com.github.tomakehurst.wiremock.WireMockServer(com.github.tomakehurst.wiremock.core.WireMockConfiguration.options()
                .dynamicPort().usingFilesUnderDirectory(temporary.newFolder("native").toString())); server.start();
        adapterAdmin.set(server);
        try {
            assertEquals(200, request("POST", "/zeta/api/scenarios/activate", "", "{\"path\":\"s\"}").getStatus());
            var failing = failing(server, "editStubMapping");
            adapterAdmin.set(failing);
            String content = "{\"response\":{\"body\":\"new\"}}";
            String json = Json.write(Map.of("path", "s/mappings/a.json", "content", content));
            ResponseDefinition response = request("PUT", "/zeta/api/files/scenarios/content", "", json);
            assertEquals(500, response.getStatus()); Map<?, ?> result = body(response);
            assertEquals(true, result.get("saved")); assertFalse(result.containsKey("runtimeStatus")); assertFalse(result.containsKey("fileSaved"));
            assertEquals("MAPPING_APPLY_FAILED", ((Map<?, ?>) result.get("error")).get("code"));
            assertEquals(content, Files.readString(scenarios.resolve("s/mappings/a.json")));
            Map<?, ?> state = (Map<?, ?>) result.get("state"); assertTrue(state.containsKey("activeScenario")); assertNull(state.get("activeScenario"));
            assertEquals(false, state.get("cleanupRequired")); assertEquals(List.of(), state.get("installedMappings"));
            assertTrue(server.listAllStubMappings().getMappings().isEmpty());
            adapterAdmin.set(server);
            assertEquals(Map.of("saved", true, "mappingUpdated", false), body(request("PUT", "/zeta/api/files/scenarios/content", "", json)));
            assertTrue(server.listAllStubMappings().getMappings().isEmpty());
            assertEquals(200, request("POST", "/zeta/api/scenarios/activate", "", "{\"path\":\"s\"}").getStatus());
            assertEquals("new", server.listAllStubMappings().getMappings().get(0).getResponse().getBody());
        } finally { server.stop(); }
    }

    private Admin failing(com.github.tomakehurst.wiremock.WireMockServer server, String... names) {
        return (Admin) Proxy.newProxyInstance(Admin.class.getClassLoader(),
                new Class<?>[]{Admin.class}, (proxy, method, args) -> {
                    if (List.of(names).contains(method.getName())) throw new IllegalStateException("injected " + method.getName());
                    try { return method.invoke(server, args); } catch (InvocationTargetException error) { throw error.getCause(); }
                });
    }

    @Test public void renameFailureReportsMovedFileAndCleanupFlagWithoutUuidOutcomes() throws Exception {
        Files.createDirectories(scenarios.resolve("s/mappings")); Files.writeString(scenarios.resolve("s/mappings/a.txt"), "{}");
        var server = new com.github.tomakehurst.wiremock.WireMockServer(com.github.tomakehurst.wiremock.core.WireMockConfiguration.options()
                .dynamicPort().usingFilesUnderDirectory(temporary.newFolder("rename-native").toString())); server.start();
        adapterAdmin.set(server);
        try {
            request("POST", "/zeta/api/scenarios/activate", "", "{\"path\":\"s\"}");
            adapterAdmin.set(failing(server, "addStubMapping", "resetMappings"));
            ResponseDefinition response = request("PATCH", "/zeta/api/files/scenarios", "",
                    "{\"path\":\"s/mappings/a.txt\",\"newName\":\"b.json\"}");
            assertEquals(500, response.getStatus()); Map<?, ?> result = body(response);
            assertEquals(true, result.get("renamed")); assertEquals("s/mappings/b.json", result.get("path"));
            assertEquals("MAPPING_RENAME_APPLY_FAILED", ((Map<?, ?>) result.get("error")).get("code"));
            assertFalse(result.containsKey("runtimeResults"));
            Map<?, ?> state = (Map<?, ?>) result.get("state");
            assertTrue(state.containsKey("activeScenario")); assertNull(state.get("activeScenario"));
            assertEquals(true, ((Map<?, ?>) result.get("state")).get("cleanupRequired"));
            assertTrue(Files.exists(scenarios.resolve("s/mappings/b.json"))); assertFalse(Files.exists(scenarios.resolve("s/mappings/a.txt")));
            adapterAdmin.set(server);
            assertEquals(200, request("POST", "/zeta/api/scenarios/stop", "", "").getStatus());
        } finally { server.stop(); }
    }

    @Test public void scenarioDeleteReportsPartialRemovalWithoutRollbackOrAutomaticRetry() throws Exception {
        Path target = Files.createDirectories(scenarios.resolve("partial/mappings")).getParent();
        Path mapping = Files.writeString(target.resolve("mappings/a.json"), "{}");
        Path auxiliary = Files.writeString(target.resolve("auxiliary.txt"), "already removed on failure");
        var server = new com.github.tomakehurst.wiremock.WireMockServer(com.github.tomakehurst.wiremock.core.WireMockConfiguration.options()
                .dynamicPort().usingFilesUnderDirectory(temporary.newFolder("partial-delete-native").toString()));
        server.start();
        adapterAdmin.set(server);
        SecurityManager previous = System.getSecurityManager();
        java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
        try {
            assertEquals(200, request("POST", "/zeta/api/scenarios/activate", "", "{\"path\":\"partial\"}").getStatus());
            // Deny only the final empty-directory removal, after its children have been deleted.
            System.setSecurityManager(new SecurityManager() {
                @Override public void checkPermission(java.security.Permission permission) {
                    if (previous != null) previous.checkPermission(permission);
                }
                @Override public void checkDelete(String file) {
                    if (target.toString().equals(file)) {
                        attempts.incrementAndGet();
                        throw new SecurityException("Injected final directory deletion failure");
                    }
                    if (previous != null) previous.checkDelete(file);
                }
            });
            ResponseDefinition rejected;
            try {
                rejected = deleteScenario("?path=partial");
            } finally {
                System.setSecurityManager(previous);
            }
            assertEquals(500, rejected.getStatus());
            Map<?, ?> result = body(rejected);
            assertEquals(false, result.get("deleted"));
            assertEquals(true, result.get("deletionStarted"));
            assertEquals("MAPPING_DELETE_APPLY_FAILED", ((Map<?, ?>) result.get("error")).get("code"));
            Map<?, ?> state = (Map<?, ?>) result.get("state");
            assertTrue(state.containsKey("activeScenario")); assertNull(state.get("activeScenario"));
            assertEquals(false, state.get("cleanupRequired"));
            assertEquals(List.of(), state.get("installedMappings"));
            assertEquals(1, attempts.get());
            assertTrue(Files.isDirectory(target));
            try (var remaining = Files.list(target)) { assertEquals(0L, remaining.count()); }
            assertFalse(Files.exists(mapping)); assertFalse(Files.exists(auxiliary));
            assertTrue(server.listAllStubMappings().getMappings().isEmpty());
            // A user-requested retry may remove what remains; the failed call did not retry itself.
            assertEquals(204, deleteScenario("?path=partial").getStatus());
            assertFalse(Files.exists(target));
        } finally {
            System.setSecurityManager(previous);
            server.stop();
        }
    }

    @Test public void deleteDistinguishesStopFailureFromDeletedFileAndDoesNotBlockFilesDuringCleanup() throws Exception {
        Files.createDirectories(scenarios.resolve("s/mappings")); Files.writeString(scenarios.resolve("s/mappings/a.json"), "{}");
        var server = new com.github.tomakehurst.wiremock.WireMockServer(com.github.tomakehurst.wiremock.core.WireMockConfiguration.options()
                .dynamicPort().usingFilesUnderDirectory(temporary.newFolder("delete-native").toString())); server.start();
        adapterAdmin.set(server);
        try {
            request("POST", "/zeta/api/scenarios/activate", "", "{\"path\":\"s\"}");
            adapterAdmin.set(failing(server, "resetMappings"));
            ResponseDefinition response = request("DELETE", "/zeta/api/files/scenarios", "?path=s", "");
            assertEquals(500, response.getStatus()); Map<?, ?> result = body(response);
            assertEquals(false, result.get("deleted")); assertEquals(false, result.get("deletionStarted"));
            assertEquals("SCENARIO_DELETE_STOP_FAILED", ((Map<?, ?>) result.get("error")).get("code"));
            Map<?, ?> state = (Map<?, ?>) result.get("state");
            assertTrue(state.containsKey("activeScenario")); assertNull(state.get("activeScenario"));
            assertTrue(Files.exists(scenarios.resolve("s/mappings/a.json")));
            assertEquals(true, ((Map<?, ?>) result.get("state")).get("cleanupRequired"));
            adapterAdmin.set(server);
            ResponseDefinition deleted = request("DELETE", "/zeta/api/files/scenarios", "?path=s", "");
            assertEquals(204, deleted.getStatus());
            assertTrue(deleted.getBody() == null || deleted.getBody().isEmpty());
            assertEquals(200, request("POST", "/zeta/api/scenarios/stop", "", "").getStatus());
            Files.createDirectories(scenarios.resolve("s/mappings")); Files.writeString(scenarios.resolve("s/mappings/a.json"), "{}");
            request("POST", "/zeta/api/scenarios/activate", "", "{\"path\":\"s\"}");
            adapterAdmin.set(failing(server, "removeStubMapping"));
            response = request("DELETE", "/zeta/api/files/scenarios", "?path=s/mappings/a.json", "");
            assertEquals(500, response.getStatus()); result = body(response);
            assertEquals(true, result.get("deleted")); assertEquals(true, result.get("deletionStarted"));
            assertEquals("MAPPING_DELETE_APPLY_FAILED", ((Map<?, ?>) result.get("error")).get("code"));
            state = (Map<?, ?>) result.get("state");
            assertTrue(state.containsKey("activeScenario")); assertNull(state.get("activeScenario"));
            assertEquals(false, ((Map<?, ?>) result.get("state")).get("cleanupRequired"));
            assertTrue(server.listAllStubMappings().getMappings().isEmpty()); assertFalse(Files.exists(scenarios.resolve("s/mappings/a.json")));
        } finally { server.stop(); }
    }

    @Test public void startupFlagAndStructuralRenameStopFailureAreVisibleWithoutBlockingSubsequentPatch() throws Exception {
        Files.createDirectories(scenarios.resolve("group/s/mappings")); Files.writeString(scenarios.resolve("group/s/mappings/a.json"), "{}");
        var server = new com.github.tomakehurst.wiremock.WireMockServer(com.github.tomakehurst.wiremock.core.WireMockConfiguration.options()
                .dynamicPort().usingFilesUnderDirectory(temporary.newFolder("structural-native").toString())); server.start();
        adapterAdmin.set(server);
        try {
            Map<?, ?> initial = body(request("GET", "/zeta/api/scenarios", "", ""));
            assertTrue(initial.containsKey("activeScenario")); assertNull(initial.get("activeScenario")); assertEquals(true, initial.get("cleanupRequired"));
            request("POST", "/zeta/api/scenarios/activate", "", "{\"path\":\"group/s\"}");
            adapterAdmin.set(failing(server, "resetMappings"));
            ResponseDefinition response = request("PATCH", "/zeta/api/files/scenarios", "", "{\"path\":\"group/s\",\"newName\":\"renamed\"}");
            assertEquals(500, response.getStatus()); Map<?, ?> result = body(response);
            assertEquals("SCENARIO_RENAME_STOP_FAILED", ((Map<?, ?>) result.get("error")).get("code"));
            assertEquals(false, result.get("renamed")); assertEquals("group/s", result.get("path"));
            Map<?, ?> state = (Map<?, ?>) result.get("state");
            assertTrue(state.containsKey("activeScenario")); assertNull(state.get("activeScenario"));
            assertTrue(Files.exists(scenarios.resolve("group/s/mappings/a.json")));
            assertEquals(true, ((Map<?, ?>) result.get("state")).get("cleanupRequired"));
            adapterAdmin.set(server);
            response = request("PATCH", "/zeta/api/files/scenarios", "", "{\"path\":\"group/s\",\"newName\":\"renamed\"}");
            assertEquals(200, response.getStatus()); assertEquals(Map.of("path", "group/renamed"), body(response));
            assertEquals(200, request("POST", "/zeta/api/scenarios/stop", "", "").getStatus());
        } finally { server.stop(); }
    }

    @Test public void structuralRenameFileFailuresAfterStopPreserveWorkspaceHttpCodesAndStoppedState() throws Exception {
        var server = new com.github.tomakehurst.wiremock.WireMockServer(com.github.tomakehurst.wiremock.core.WireMockConfiguration.options()
                .dynamicPort().usingFilesUnderDirectory(temporary.newFolder("structural-file-native").toString())); server.start();
        adapterAdmin.set(server);
        try {
            for (String kind : List.of("conflict", "link", "missing")) {
                String source = "s-" + kind; String target = "renamed-" + kind;
                Files.createDirectories(scenarios.resolve(source + "/mappings")); Files.writeString(scenarios.resolve(source + "/mappings/a.json"), "{}");
                adapterAdmin.set(server);
                request("POST", "/zeta/api/scenarios/activate", "", Json.write(Map.of("path", source)));
                var lateChange = (Admin) Proxy.newProxyInstance(Admin.class.getClassLoader(),
                        new Class<?>[]{Admin.class}, (proxy, method, args) -> {
                            Object result;
                            try { result = method.invoke(server, args); } catch (InvocationTargetException error) { throw error.getCause(); }
                            if (method.getName().equals("resetMappings")) {
                                if (kind.equals("conflict")) Files.createDirectory(scenarios.resolve(target));
                                else if (kind.equals("link")) Files.createSymbolicLink(scenarios.resolve(source + "/link"), responses);
                                else Files.move(scenarios.resolve(source), scenarios.resolve("external"));
                            }
                            return result;
                        });
                adapterAdmin.set(lateChange);
                ResponseDefinition response = request("PATCH", "/zeta/api/files/scenarios", "", Json.write(Map.of("path", source, "newName", target)));
                assertEquals((int) Map.of("conflict", 409, "link", 403, "missing", 404).get(kind), response.getStatus());
                Map<?, ?> result = body(response); assertEquals(false, result.get("renamed")); assertEquals(source, result.get("path"));
                assertEquals(Map.of("conflict", "ALREADY_EXISTS", "link", "FORBIDDEN_PATH", "missing", "NOT_FOUND").get(kind),
                        ((Map<?, ?>) result.get("error")).get("code"));
                Map<?, ?> state = (Map<?, ?>) result.get("state");
                assertTrue(state.containsKey("activeScenario")); assertNull(state.get("activeScenario"));
                // The injected callback can itself fail on a repeated emergency reset, leaving cleanup unconfirmed.
                assertTrue(server.listAllStubMappings().getMappings().isEmpty());
                if (kind.equals("link")) Files.delete(scenarios.resolve(source + "/link"));
            }
        } finally { server.stop(); }
    }
}
