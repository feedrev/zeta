package local.zeta.wiremock;

import static org.junit.Assert.*;
import static com.github.tomakehurst.wiremock.client.WireMock.*;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.core.Admin;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import local.zeta.wiremock.mapping.MappingException;
import local.zeta.wiremock.mapping.WireMockMappingAdapter;
import local.zeta.runtime.ScenarioErrorCode;
import local.zeta.runtime.ScenarioException;
import local.zeta.runtime.ZetaJournal;
import local.zeta.runtime.ZetaService;
import local.zeta.workspace.WorkspaceException;
import local.zeta.workspace.WorkspaceService;

public class ZetaServiceTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private Path scenarios;
    private Path responses;
    private Path nativeRoot;
    private WorkspaceService workspace;
    private ZetaService service;
    private WireMockServer server;
    private final AtomicReference<Admin> adapterAdmin = new AtomicReference<>();

    @Before public void setup() throws Exception {
        scenarios = temporary.newFolder("scenarios").toPath().toAbsolutePath();
        responses = temporary.newFolder("responses").toPath().toAbsolutePath();
        nativeRoot = temporary.newFolder("native").toPath();
        Files.createDirectories(nativeRoot.resolve("mappings"));
        Files.createDirectories(nativeRoot.resolve("__files"));
        workspace = new WorkspaceService(scenarios, responses, 8192);
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort().usingFilesUnderDirectory(nativeRoot.toString()));
        server.start();
        newService();
    }
    @After public void tearDown() { if (server != null) server.stop(); }

    private void newService() {
        adapterAdmin.set(server);
        // Keep the adapter bound to this proxy while tests switch its delegate.
        Admin forwarding = intercept((method, args) -> delegate(adapterAdmin.get(), method, args));
        service = new ZetaService(workspace, new WireMockMappingAdapter(forwarding), new ZetaJournal());
    }

    private Path source(String scenario, String file, String json) throws Exception {
        Path path = scenarios.resolve(scenario + "/mappings/" + file);
        Files.createDirectories(path.getParent());
        return Files.writeString(path, json);
    }
    private String rule(UUID id, String url, String body) {
        return Json.write(Map.of("id", id, "request", Map.of("method", "GET", "url", url),
                "response", Map.of("status", 200, "body", body)));
    }
    private String serve(String url) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(server.baseUrl() + url)).GET().build(),
                HttpResponse.BodyHandlers.ofString()).body();
    }
    @SuppressWarnings("unchecked") private List<Map<String, Object>> tracked(Map<String, Object> state) {
        return (List<Map<String, Object>>) state.get("installedMappings");
    }
    private Map<String, String> files() throws Exception {
        Map<String, String> result = new HashMap<>();
        try (var paths = Files.walk(temporary.getRoot().toPath())) {
            for (Path path : (Iterable<Path>) paths::iterator) result.put(path.toString(),
                    (Files.isDirectory(path) ? "dir" : java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(path)))
                    + ":" + Files.getLastModifiedTime(path));
        }
        return result;
    }
    private Object delegate(Admin admin, Method method, Object[] args) throws Throwable {
        try { return method.invoke(admin, args); }
        catch (InvocationTargetException failure) { throw failure.getCause(); }
    }
    private interface Interceptor { Object call(Method method, Object[] args) throws Throwable; }
    private Admin intercept(Interceptor interceptor) {
        return (Admin) Proxy.newProxyInstance(Admin.class.getClassLoader(), new Class<?>[]{Admin.class},
                (proxy, method, args) -> interceptor.call(method, args));
    }
    private ScenarioException error(ScenarioErrorCode code, Runnable operation) {
        ScenarioException failure = assertThrows(ScenarioException.class, operation::run);
        assertEquals(code, failure.getCode());
        return failure;
    }

    private ScenarioException saveError(ScenarioErrorCode code, String path, String content) {
        return error(code, () -> service.saveScenarioFile(path, content));
    }
    private String indexedSource(UUID id) {
        String path = tracked(service.state()).stream().filter(item -> item.get("id").equals(id.toString()))
                .map(item -> (String) item.get("sourcePath")).findFirst().orElseThrow();
        return path.substring(((String) service.state().get("activeScenario")).length() + 1);
    }

    @Test public void emptyScenarioActivationAndRepeatedStopAreValid() throws Exception {
        Files.createDirectories(scenarios.resolve("group/empty/mappings"));
        Map<String, Object> state = service.activate("group/./empty/");
        assertEquals("group/empty", state.get("activeScenario"));
        assertEquals(false, state.get("cleanupRequired"));
        assertTrue(tracked(state).isEmpty());
        assertEquals(List.of("group/empty"), service.scenarios().get("scenarios"));
        assertNull(service.stop().get("activeScenario"));
        assertEquals(service.stop(), service.state());
    }

    @Test public void activatesSwitchesReloadsAndStopsRealServiceRulesWithoutFileWrites() throws Exception {
        UUID first = UUID.randomUUID(); UUID second = UUID.randomUUID();
        source("a", "one.json", rule(first, "/service", "first"));
        Path secondFile = source("group/b", "nested/two.json", rule(second, "/service", "second"));
        Map<String, String> before = files();
        Map<String, Object> state = service.activate("a");
        assertEquals(first.toString(), tracked(state).get(0).get("id"));
        assertEquals("a/mappings/one.json", tracked(state).get(0).get("sourcePath"));
        assertEquals("first", serve("/service"));
        service.activate("group/b");
        assertFalse(server.getStubMapping(first).isPresent());
        assertEquals("second", serve("/service"));
        assertEquals(before, files());
        Files.writeString(secondFile, rule(second, "/service", "changed"));
        service.activate("group/b");
        assertEquals("changed", serve("/service"));
        assertEquals(1, server.listAllStubMappings().getMappings().size());
        service.stop();
        assertTrue(server.listAllStubMappings().getMappings().isEmpty());
        assertNull(service.state().get("activeScenario"));
    }

    @Test public void lifecycleOperationsAreSerializedSoDelayedActivationCannotWinAfterNewSwitch() throws Exception {
        source("a", "one.json", rule(UUID.randomUUID(), "/s", "a"));
        source("b", "one.json", rule(UUID.randomUUID(), "/s", "b"));
        CountDownLatch entered = new CountDownLatch(1); CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        Admin slow = intercept((method, args) -> {
            if (method.getName().equals("addStubMapping") && first.getAndSet(false)) {
                entered.countDown(); if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
            }
            return delegate(server, method, args);
        });
        adapterAdmin.set(slow);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> service.activate("a")); assertTrue(entered.await(5, TimeUnit.SECONDS));
            CountDownLatch queued = new CountDownLatch(1);
            var b = pool.submit(() -> { queued.countDown(); return service.activate("b"); });
            assertTrue(queued.await(5, TimeUnit.SECONDS)); assertFalse(b.isDone()); release.countDown();
            assertEquals("a", a.get(5, TimeUnit.SECONDS).get("activeScenario"));
            assertEquals("b", b.get(5, TimeUnit.SECONDS).get("activeScenario"));
            assertEquals("b", serve("/s"));
            assertEquals("b", service.state().get("activeScenario"));
        } finally { release.countDown(); pool.shutdownNow(); }
    }

    @Test public void stopQueuedDuringActivationRunsLastAndCannotBeUndoneByLateWork() throws Exception {
        source("s", "one.json", rule(UUID.randomUUID(), "/s", "s"));
        CountDownLatch entered = new CountDownLatch(1); CountDownLatch release = new CountDownLatch(1);
        Admin slow = intercept((method, args) -> {
            if (method.getName().equals("addStubMapping")) {
                entered.countDown(); if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
            }
            return delegate(server, method, args);
        });
        adapterAdmin.set(slow);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var activation = pool.submit(() -> service.activate("s"));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var stopping = pool.submit(() -> service.stop());
            assertFalse(stopping.isDone()); release.countDown();
            activation.get(5, TimeUnit.SECONDS);
            assertNull(stopping.get(5, TimeUnit.SECONDS).get("activeScenario"));
            assertTrue(server.listAllStubMappings().getMappings().isEmpty());
            assertNull(service.state().get("activeScenario"));
        } finally { release.countDown(); pool.shutdownNow(); }
    }

    @Test public void newProcessDoesNotReactivateScenarioOrLoadWorkspaceMappings() throws Exception {
        source("s", "one.json", rule(UUID.randomUUID(), "/s", "s")); service.activate("s");
        server.stop();
        server = new WireMockServer(WireMockConfiguration.options().dynamicPort().usingFilesUnderDirectory(nativeRoot.toString())); server.start();
        newService();
        assertNull(service.state().get("activeScenario"));
        assertTrue(server.listAllStubMappings().getMappings().isEmpty());
    }

    @Test public void activeMappingSaveEditsOneRulePreservesUuidAndAllOtherNativeDefinitions() throws Exception {
        UUID id = UUID.randomUUID(); UUID neighbor = UUID.randomUUID();
        source("s", "one.json", rule(id, "/s", "old")); source("s", "other.json", rule(neighbor, "/other", "other"));
        service.activate("s");
        StubMapping other = server.getStubMapping(neighbor).getItem();
        String otherJson = Json.write(other); long insertion = other.getInsertionIndex();
        String text = "\uFEFF{\r\n\"request\":{\"url\":\"/s\"},\"response\":{\"body\":\"new\",\"transformers\":[\"response-template\"]},"
                + "\"metadata\":{\"user\":{\"a\":[1,true]}},\"priority\":2}\r\n";
        assertEquals(Map.of("saved", true, "mappingUpdated", true), service.saveScenarioFile("s/./mappings/one.json", text));
        assertEquals("new", serve("/s"));
        assertEquals(text, Files.readString(scenarios.resolve("s/mappings/one.json")));
        StubMapping actual = server.getStubMapping(id).getItem(); assertEquals(id, actual.getId());
        assertFalse(actual.shouldBePersisted()); assertNotNull(actual.getMetadata().get("user"));
        assertEquals(otherJson, Json.write(server.getStubMapping(neighbor).getItem()));
        assertSame(other, server.getStubMapping(neighbor).getItem());
        assertEquals(insertion, other.getInsertionIndex());
        service.saveScenarioFile("s/mappings/one.json", text);
        assertEquals(2, server.listAllStubMappings().getMappings().size());
    }

    @Test public void inactiveMappingsAreValidatedWhileAuxiliaryJsonRemainsPlainText() throws Exception {
        Path file = source("inactive", "deep/one.json", "{}");
        String old = Files.readString(file);
        var error = saveError(ScenarioErrorCode.INVALID_MAPPING, "inactive/mappings/deep/one.json", "{broken");
        assertEquals(Map.of("saved", false, "path", "inactive/mappings/deep/one.json"), error.getFileResult());
        assertEquals(service.state(), error.getState());
        assertEquals(old, Files.readString(file));
        assertEquals(Map.of("saved", true, "mappingUpdated", false), service.saveScenarioFile("inactive/mappings/deep/one.json", "{\"response\":{\"body\":\"valid\"}}"));
        Path auxiliary = scenarios.resolve("inactive/settings.json"); Files.writeString(auxiliary, "old");
        service.saveScenarioFile("inactive/settings.json", "{broken JSON");
        assertEquals("{broken JSON", Files.readString(auxiliary));
        assertTrue(server.listAllStubMappings().getMappings().isEmpty());
    }

    @Test public void explicitUuidChangeIsRejectedAndSameIdOrNativeAliasCanBeSaved() throws Exception {
        UUID id = UUID.randomUUID(); Path file = source("s", "one.json", rule(id, "/s", "old")); service.activate("s");
        String old = Files.readString(file);
        var error = saveError(ScenarioErrorCode.MAPPING_ID_CHANGE, "s/mappings/one.json", rule(UUID.randomUUID(), "/s", "bad"));
        assertEquals(Map.of("saved", false, "path", "s/mappings/one.json"), error.getFileResult());
        assertEquals(service.state(), error.getState());
        assertEquals(old, Files.readString(file)); assertEquals("old", serve("/s"));
        service.saveScenarioFile("s/mappings/one.json", rule(id, "/s", "same"));
        service.saveScenarioFile("s/mappings/one.json", rule(id, "/s", "alias").replace("\"id\"", "\"uuid\""));
        assertEquals("alias", serve("/s")); assertEquals(1, server.listAllStubMappings().getMappings().size());
        saveError(ScenarioErrorCode.INVALID_MAPPING, "s/mappings/one.json", "{\"id\":\"" + id + "\",\"uuid\":null}");
    }

    @Test public void saveQueuedBeforeStopOrSwitchCannotReinstallOldRuleAfterNewLifecycleOperation() throws Exception {
        for (boolean switchScenario : List.of(false, true)) {
            adapterAdmin.set(server);
            service.stop();
            UUID id = UUID.randomUUID(); source("s", "one.json", rule(id, "/s", "old"));
            source("other", "other.json", rule(UUID.randomUUID(), "/other", "other")); service.activate("s");
            CountDownLatch entered = new CountDownLatch(1); CountDownLatch release = new CountDownLatch(1);
            Admin slow = intercept((method, args) -> {
                if (method.getName().equals("editStubMapping")) {
                    entered.countDown(); if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
                }
                return delegate(server, method, args);
            });
            adapterAdmin.set(slow);
            var pool = Executors.newFixedThreadPool(2);
            try {
                var saving = pool.submit(() -> service.saveScenarioFile("s/mappings/one.json", rule(id, "/s", "new")));
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                var lifecycle = pool.submit(() -> switchScenario ? service.activate("other") : service.stop());
                assertFalse(lifecycle.isDone()); release.countDown(); saving.get(5, TimeUnit.SECONDS); lifecycle.get(5, TimeUnit.SECONDS);
                assertFalse(server.getStubMapping(id).isPresent());
                assertEquals(Map.of("saved", true, "mappingUpdated", false), service.saveScenarioFile("s/mappings/one.json", rule(id, "/s", "late")));
                assertFalse(server.getStubMapping(id).isPresent());
            } finally { release.countDown(); pool.shutdownNow(); }
        }
    }

    @Test public void coordinatedPostCreatesEmptyObjectsWithoutNativeRegistrationOrActivation() throws Exception {
        service.createScenarioObject("s", "scenario");
        assertNull(service.state().get("activeScenario"));
        service.activate("s");
        service.createScenarioObject("s/mappings/new.json", "file");
        service.createScenarioObject("s/mappings/group", "directory");
        service.createScenarioObject("s/notes.txt", "file");
        assertTrue(server.listAllStubMappings().getMappings().isEmpty());
        assertEquals("", Files.readString(scenarios.resolve("s/mappings/new.json")));
        assertEquals(Map.of("path", "s/mappings/renamed.json"), service.renameScenarioObject("s/mappings/new.json", "renamed.json"));
        assertTrue(server.listAllStubMappings().getMappings().isEmpty());
        service.saveScenarioFile("s/mappings/renamed.json", "{}");
        assertEquals("s/mappings/renamed.json", tracked(service.state()).get(0).get("sourcePath"));
        assertEquals(1, server.listAllStubMappings().getMappings().size());
    }

    @Test public void relativeRenameKeepsLiveMappingIdentityAndStopsRuntimeForAncestorMove() throws Exception {
        UUID id = UUID.randomUUID();
        source("group/s", "a.json", rule(id, "/relative-rename", "ok"));
        service.activate("group/s");
        assertEquals("ok", serve("/relative-rename"));
        UUID event = server.getServeEvents().getServeEvents().get(0).getId();
        String definition = Json.write(server.getStubMapping(id).getItem());
        service.renameScenarioObject("group/s/mappings/a.json", "renamed.json");
        assertEquals("group/s", service.state().get("activeScenario"));
        assertEquals(id.toString(), tracked(service.state()).get(0).get("id").toString());
        assertEquals("group/s/mappings/renamed.json", tracked(service.state()).get(0).get("sourcePath"));
        assertEquals(definition, Json.write(server.getStubMapping(id).getItem()));
        assertTrue(server.getServedStub(event).isPresent());
        service.renameScenarioObject("group", "renamed-group");
        assertNull(service.state().get("activeScenario"));
        assertTrue(tracked(service.state()).isEmpty());
        assertTrue(server.listAllStubMappings().getMappings().isEmpty());
        assertTrue(server.getServedStub(event).isPresent());
        assertTrue(Files.exists(scenarios.resolve("renamed-group/s/mappings/renamed.json")));
        assertFalse(Files.exists(scenarios.resolve("group")));
        service.activate("renamed-group/s");
        assertEquals("ok", serve("/relative-rename"));
    }

    @Test public void auxiliaryInactiveAndPrefixNeighborRenamesKeepExistingRuntimeBehavior() throws Exception {
        UUID id = UUID.randomUUID(); source("group/s", "a.json", rule(id, "/s", "s"));
        Files.createDirectories(scenarios.resolve("group/s/aux")); Files.writeString(scenarios.resolve("group/s/aux/a.json"), "invalid");
        service.activate("group/s"); String runtime = Json.write(server.listAllStubMappings());
        Admin noMutation = intercept((method, args) -> {
            if (method.getName().matches("addStubMapping|editStubMapping|removeStubMapping")) fail("Auxiliary rename touched runtime");
            return delegate(server, method, args);
        });
        adapterAdmin.set(noMutation);
        service.renameScenarioObject("group/s/aux/a.json", "b.json");
        service.renameScenarioObject("group/s/aux", "notes");
        source("group/s-other", "a.json", "{}"); source("group-other/s", "a.json", "{}");
        service.renameScenarioObject("group/s-other", "renamed-s");
        service.renameScenarioObject("group-other", "renamed-group");
        assertEquals(runtime, Json.write(server.listAllStubMappings()));
        assertEquals("group/s", service.state().get("activeScenario"));
    }

    @Test public void extensionChangesRemoveOrValidateAndRegisterWithoutTouchingNeighbors() throws Exception {
        UUID id = UUID.randomUUID(); UUID neighbor = UUID.randomUUID();
        source("s", "a.json", rule(id, "/s", "s")); source("s", "other.json", rule(neighbor, "/other", "other")); service.activate("s");
        String untouched = Json.write(server.getStubMapping(neighbor).getItem());
        service.renameScenarioObject("s/mappings/a.json", "a.txt");
        assertFalse(server.getStubMapping(id).isPresent());
        service.renameScenarioObject("s/mappings/a.txt", "a.json");
        assertEquals("s", serve("/s")); assertTrue(server.getStubMapping(id).isPresent());
        assertEquals("mappings/a.json", indexedSource(id)); assertEquals(untouched, Json.write(server.getStubMapping(neighbor).getItem()));
        source("s", "bad.txt", "{broken");
        assertThrows(ScenarioException.class, () -> service.renameScenarioObject("s/mappings/bad.txt", "bad.json"));
        assertTrue(Files.exists(scenarios.resolve("s/mappings/bad.txt"))); assertFalse(Files.exists(scenarios.resolve("s/mappings/bad.json")));
    }

    @Test public void inactiveExtensionPromotionIsValidatedWithoutRuntimeChangeAndFileErrorsNeverEditRuntime() throws Exception {
        source("inactive", "a.txt", "{}"); source("inactive", "bad.txt", "broken");
        source("active", "one.json", rule(UUID.randomUUID(), "/s", "active")); service.activate("active");
        String runtime = Json.write(server.listAllStubMappings());
        service.renameScenarioObject("inactive/mappings/a.txt", "a.json");
        assertThrows(ScenarioException.class, () -> service.renameScenarioObject("inactive/mappings/bad.txt", "bad.json"));
        source("active", "conflict.json", "");
        assertThrows(WorkspaceException.class, () -> service.renameScenarioObject("active/mappings/one.json", "conflict.json"));
        assertEquals(runtime, Json.write(server.listAllStubMappings()));
        assertTrue(Files.exists(scenarios.resolve("active/mappings/one.json")));
    }

    @Test public void deleteUnregisteredInactiveAndAuxiliaryObjectsDoesNotEvenReadNativeRuntime() throws Exception {
        source("active", "a.json", rule(UUID.randomUUID(), "/a", "a")); service.activate("active");
        service.createScenarioObject("active/mappings/empty.json", "file");
        Files.createDirectories(scenarios.resolve("active/aux")); Files.writeString(scenarios.resolve("active/aux/a.json"), "notes");
        source("inactive", "a.json", "{}"); source("inactive-group/s", "a.json", "{}");
        String runtime = Json.write(server.listAllStubMappings());
        Admin unused = intercept((method, args) -> { throw new AssertionError("Unexpected native call: " + method.getName()); });
        adapterAdmin.set(unused);
        for (String path : List.of("active/mappings/empty.json", "active/aux", "inactive/mappings/a.json", "inactive", "inactive-group")) {
            service.deleteScenarioObject(path);
            assertFalse(Files.exists(scenarios.resolve(path)));
        }
        assertEquals(runtime, Json.write(server.listAllStubMappings())); assertEquals("active", service.state().get("activeScenario"));
    }

    @Test public void deletePreflightErrorsNeverStopActiveScenarioOrTouchRuntime() throws Exception {
        UUID id = UUID.randomUUID(); Path file = source("s", "a.json", rule(id, "/s", "s")); service.activate("s");
        Map<String, Object> before = service.state(); String runtime = Json.write(server.listAllStubMappings());
        Admin unused = intercept((method, args) -> { throw new AssertionError("Preflight touched native runtime"); });
        adapterAdmin.set(unused);
        for (String path : List.of("s/mappings", "s/missing", "../s", "s//mappings/a.json")) {
            assertThrows(WorkspaceException.class, () -> service.deleteScenarioObject(path));
        }
        Files.createSymbolicLink(scenarios.resolve("s/link"), file);
        assertThrows(WorkspaceException.class, () -> service.deleteScenarioObject("s"));
        Files.delete(scenarios.resolve("s/link"));
        assertTrue(Files.exists(file)); assertEquals(before, service.state()); assertEquals(runtime, Json.write(server.listAllStubMappings()));
    }

    @Test public void deleteSerializesWithActivateStopPutPatchAndAnotherDelete() throws Exception {
        for (String next : List.of("activate", "stop", "put", "patch", "delete")) {
            adapterAdmin.set(server);
            service.stop(); String scenario = "s-" + next;
            UUID a = UUID.randomUUID(); UUID b = UUID.randomUUID();
            source(scenario, "a.json", rule(a, "/a", "a")); source(scenario, "b.json", rule(b, "/b", "b"));
            source("other", "a.json", rule(UUID.randomUUID(), "/other", "other")); service.activate(scenario);
            CountDownLatch entered = new CountDownLatch(1); CountDownLatch release = new CountDownLatch(1); CountDownLatch attempted = new CountDownLatch(1);
            Admin slow = intercept((method, args) -> {
                if (method.getName().equals("removeStubMapping") && args[0].equals(a)) {
                    entered.countDown(); if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
                }
                return delegate(server, method, args);
            });
            adapterAdmin.set(slow);
            var pool = Executors.newFixedThreadPool(2);
            try {
                var deletion = pool.submit(() -> service.deleteScenarioObject(scenario + "/mappings/a.json"));
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                var following = pool.submit(() -> {
                    attempted.countDown();
                    if (next.equals("activate")) service.activate("other");
                    else if (next.equals("stop")) service.stop();
                    else if (next.equals("put")) service.saveScenarioFile(scenario + "/mappings/b.json", rule(b, "/b", "new"));
                    else if (next.equals("patch")) service.renameScenarioObject(scenario + "/mappings/b.json", "c.json");
                    else service.deleteScenarioObject(scenario + "/mappings/b.json");
                });
                assertTrue(attempted.await(5, TimeUnit.SECONDS)); assertFalse(following.isDone());
                release.countDown(); deletion.get(5, TimeUnit.SECONDS); following.get(5, TimeUnit.SECONDS);
                assertFalse(server.getStubMapping(a).isPresent());
                if (next.equals("activate")) assertEquals("other", service.state().get("activeScenario"));
                else if (next.equals("stop")) assertNull(service.state().get("activeScenario"));
                else {
                    assertEquals(scenario, service.state().get("activeScenario"));
                    if (next.equals("put")) assertEquals("new", serve("/b"));
                    else if (next.equals("patch")) assertEquals("mappings/c.json", indexedSource(b));
                    else assertFalse(server.getStubMapping(b).isPresent());
                }
            } finally { release.countDown(); pool.shutdownNow(); }
        }
    }

    @Test public void structuralRenamePreflightFailuresPreserveFilesActiveScenarioAndRuntime() throws Exception {
        source("group/s", "a.json", rule(UUID.randomUUID(), "/s", "s")); Files.createDirectory(scenarios.resolve("group/taken"));
        Map<String, Object> state = service.activate("group/s"); Map<String, String> before = files();
        String runtime = Json.write(server.listAllStubMappings());
        Admin unused = intercept((method, args) -> { throw new AssertionError("Preflight touched runtime"); });
        adapterAdmin.set(unused);
        for (String name : List.of("taken", "mappings", "../bad", "")) {
            assertThrows(WorkspaceException.class, () -> service.renameScenarioObject("group/s", name));
            assertEquals(before, files()); assertEquals(state, service.state()); assertEquals(runtime, Json.write(server.listAllStubMappings()));
        }
        Path body = Files.writeString(responses.resolve("body"), "keep"); Path link = scenarios.resolve("group/s/link");
        Files.createSymbolicLink(link, body); before = files();
        assertThrows(WorkspaceException.class, () -> service.renameScenarioObject("group", "moved"));
        assertEquals(before, files()); assertEquals(state, service.state()); assertEquals(runtime, Json.write(server.listAllStubMappings()));
        Files.delete(link);
    }

    @Test public void structuralRenameHoldsServiceLockAcrossStopAndMoveBeforeConcurrentActivation() throws Exception {
        UUID id = UUID.randomUUID(); source("group/s", "a.json", rule(id, "/s", "s"));
        source("other", "a.json", rule(UUID.randomUUID(), "/other", "other")); service.activate("group/s");
        CountDownLatch entered = new CountDownLatch(1); CountDownLatch release = new CountDownLatch(1); CountDownLatch attempted = new CountDownLatch(1);
        Admin slow = intercept((method, args) -> {
            if (method.getName().equals("resetMappings")) {
                entered.countDown(); if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
            }
            return delegate(server, method, args);
        });
        adapterAdmin.set(slow);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var rename = pool.submit(() -> service.renameScenarioObject("group", "moved"));
            assertTrue(entered.await(5, TimeUnit.SECONDS)); assertTrue(Files.exists(scenarios.resolve("group/s/mappings/a.json")));
            assertFalse(Files.exists(scenarios.resolve("moved")));
            var activation = pool.submit(() -> { attempted.countDown(); return service.activate("other"); });
            assertTrue(attempted.await(5, TimeUnit.SECONDS)); assertFalse(activation.isDone()); release.countDown();
            assertEquals(Map.of("path", "moved"), rename.get(5, TimeUnit.SECONDS)); activation.get(5, TimeUnit.SECONDS);
            assertTrue(Files.exists(scenarios.resolve("moved/s/mappings/a.json"))); assertFalse(server.getStubMapping(id).isPresent());
            assertEquals("other", service.state().get("activeScenario")); assertEquals("other", serve("/other"));
        } finally { release.countDown(); pool.shutdownNow(); }
    }

    @Test public void startupAndStopConfirmEmptyRuntimeOnlyOnceAndActivationSkipsRedundantClear() throws Exception {
        source("s", "a.json", "{}");
        assertNull(service.state().get("activeScenario"));
        assertEquals(true, service.state().get("cleanupRequired"));
        AtomicInteger resets = new AtomicInteger();
        Admin counted = intercept((method, args) -> {
            if (method.getName().equals("resetMappings")) resets.incrementAndGet();
            if (method.getName().equals("resetAll")) fail("Journal must survive");
            return delegate(server, method, args);
        });
        adapterAdmin.set(counted);
        service.stop(); service.stop(); assertEquals(1, resets.get());
        service.activate("s"); assertEquals(1, resets.get());
        service.activate("s"); assertEquals(2, resets.get());
        service.stop(); assertEquals(3, resets.get());
        service.activate("s"); assertEquals(3, resets.get());
    }

    @Test public void firstActivationClearsAllRuntimeAndAllowsReusedUuidAndNativeScenarioName() throws Exception {
        UUID id = UUID.randomUUID();
        server.addStubMapping(StubMapping.buildFrom(rule(id, "/old", "old")));
        source("s", "a.json", rule(id, "/new", "new"));
        service.activate("s");
        assertEquals(1, server.listAllStubMappings().getMappings().size());
        assertEquals("new", serve("/new"));
        source("next", "a.json", rule(id, "/next", "next"));
        service.activate("next"); assertEquals("next", serve("/next"));
    }

    @Test public void malformedOrDuplicateDefinitionsLeaveStoppedRuntimeAndAllowRecovery() throws Exception {
        source("good", "a.json", rule(UUID.randomUUID(), "/good", "good"));
        source("bad", "a-valid.json", rule(UUID.randomUUID(), "/partial", "unused"));
        source("bad", "z-broken.json", "{broken");
        UUID duplicate = UUID.randomUUID();
        source("duplicate", "a.json", rule(duplicate, "/a", "a"));
        source("duplicate", "b.json", rule(duplicate, "/b", "b"));
        assertThrows(MappingException.class, () -> service.activate("bad"));
        assertEquals(false, service.state().get("cleanupRequired"));
        for (String rejected : List.of("bad", "duplicate")) {
            service.activate("good"); assertEquals("good", serve("/good"));
            assertFalse(server.getServeEvents().getServeEvents().isEmpty());
            assertThrows(MappingException.class, () -> service.activate(rejected));
            assertNull(service.state().get("activeScenario"));
            assertEquals(false, service.state().get("cleanupRequired"));
            assertTrue(tracked(service.state()).isEmpty());
            assertTrue(server.listAllStubMappings().getMappings().isEmpty());
            assertTrue(server.getServeEvents().getServeEvents().isEmpty());
        }
        service.activate("good"); assertEquals("good", serve("/good"));
    }

    @Test public void activationReadsFilesOnlyAfterMappingsAndJournalHaveBeenCleared() throws Exception {
        source("old", "a.json", rule(UUID.randomUUID(), "/old", "old"));
        UUID id = UUID.randomUUID();
        Path next = source("next", "a.json", rule(id, "/next", "before cleanup"));
        service.activate("old"); serve("/old");
        adapterAdmin.set(intercept((method, args) -> {
            Object result = delegate(server, method, args);
            if (method.getName().equals("resetRequests")) {
                assertTrue(server.listAllStubMappings().getMappings().isEmpty());
                assertTrue(server.getServeEvents().getServeEvents().isEmpty());
                Files.writeString(next, rule(id, "/next", "after cleanup"));
            }
            return result;
        }));
        service.activate("next");
        assertEquals("after cleanup", serve("/next"));
    }

    @Test public void defaultMappingCountAccepts100AndRejects101IncludingNestedDirectories() throws Exception {
        workspace = WorkspaceService.fromEnvironment(Map.of("ZETA_SCENARIOS_ROOT", scenarios.toString(),
                "ZETA_RESPONSES_ROOT", responses.toString()));
        newService();
        for (int i = 0; i < 100; i++) {
            source("count", (i % 2 == 0 ? "deep/nested/" : "") + String.format("%03d.json", i),
                    rule(UUID.randomUUID(), "/count-" + i, "ok"));
        }
        // Only case-sensitive .json regular files count; other contents are not read.
        source("count", "ignored.json/notes.txt", "not JSON");
        source("count", "ignored.JSON", "not JSON");
        assertEquals(100, tracked(service.activate("count")).size());
        source("count", "deep/nested/101.json", "{invalid JSON must not be parsed");
        assertLimitFailureAllowsRecovery("count");
    }

    @Test public void defaultScenarioByteLimitAccepts20MiBAndRejectsOneExtraUtf8Byte() throws Exception {
        // Isolate the total scenario budget from the smaller default per-file limit.
        workspace = WorkspaceService.fromEnvironment(Map.of("ZETA_SCENARIOS_ROOT", scenarios.toString(),
                "ZETA_RESPONSES_ROOT", responses.toString(), "ZETA_MAX_FILE_BYTES", "8388608"));
        newService();
        int mib = 1024 * 1024;
        Path last = null;
        long total = 0;
        for (int i = 0; i < 3; i++) {
            String json = "\uFEFF" + rule(UUID.randomUUID(), "/bytes-" + i, "ж😀") + "\r\n";
            assertTrue(json.contains("ж😀"));
            int size = (i < 2 ? 7 : 6) * mib;
            int utf8Bytes = json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            last = source("bytes", (i == 2 ? "deep/nested/" : "") + i + ".json",
                    json + " ".repeat(size - utf8Bytes));
            assertEquals(size, Files.size(last));
            total += Files.size(last);
        }
        assertEquals(20971520L, total);
        source("bytes", "ignored.txt", "not JSON");
        try (var file = Files.newByteChannel(responses.resolve("unlimited-response.bin"),
                java.util.Set.of(java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE))) {
            file.position(20971520L);
            file.write(java.nio.ByteBuffer.wrap(new byte[] {1}));
        }
        source("bytes", "response.json", Json.write(Map.of("request", Map.of("url", "/file"),
                "response", Map.of("status", 200, "bodyFileName", "unlimited-response.bin"))));
        // Account for this JSON too: remove its exact byte size from the padded last file.
        long referenceBytes = Files.size(scenarios.resolve("bytes/mappings/response.json"));
        try (var file = Files.newByteChannel(last, java.nio.file.StandardOpenOption.WRITE)) {
            file.truncate(Files.size(last) - referenceBytes);
        }
        assertEquals(4, tracked(service.activate("bytes")).size());
        Files.writeString(last, " ", java.nio.file.StandardOpenOption.APPEND);
        assertLimitFailureAllowsRecovery("bytes");
    }

    @Test public void envLimitsAffectActivationButNotIndividualActiveMappingWritesOrCreation() throws Exception {
        String first = rule(UUID.randomUUID(), "/first", "small");
        int limit = first.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        workspace = WorkspaceService.fromEnvironment(Map.of("ZETA_SCENARIOS_ROOT", scenarios.toString(),
                "ZETA_RESPONSES_ROOT", responses.toString(), "ZETA_MAX_FILE_BYTES", "8192",
                "ZETA_MAX_SCENARIO_MAPPINGS", "1", "ZETA_MAX_SCENARIO_MAPPING_BYTES", Integer.toString(limit)));
        newService();
        source("quota", "first.json", first);
        assertEquals(1, tracked(service.activate("quota")).size());
        // A live edit may exceed the activation byte quota while respecting REQ-07.
        // Keep the installed identity when editing.
        UUID id = UUID.fromString(tracked(service.state()).get(0).get("id").toString());
        String larger = rule(id, "/first", "ж".repeat(500));
        service.saveScenarioFile("quota/mappings/first.json", larger);
        assertEquals("ж".repeat(500), serve("/first"));
        service.createScenarioObject("quota/mappings/second.json", "file");
        service.saveScenarioFile("quota/mappings/second.json", rule(UUID.randomUUID(), "/second", "second"));
        assertEquals(2, tracked(service.state()).size());
        assertEquals("second", serve("/second"));
        assertLimitFailureAllowsRecovery("quota");
        // After removing the second mapping, the separately configured byte quota still applies.
        Files.delete(scenarios.resolve("quota/mappings/second.json"));
        assertLimitFailureAllowsRecovery("quota");
    }

    private void assertLimitFailureAllowsRecovery(String rejected) throws Exception {
        source("recovery", "ok.json", rule(UUID.randomUUID(), "/ok", "ok"));
        adapterAdmin.set(server);
        service.activate("recovery");
        assertEquals("ok", serve("/ok"));
        assertFalse(server.getServeEvents().getServeEvents().isEmpty());
        AtomicInteger additions = new AtomicInteger();
        adapterAdmin.set(intercept((method, args) -> {
            if (method.getName().equals("addStubMapping")) additions.incrementAndGet();
            return delegate(server, method, args);
        }));
        WorkspaceException failure = assertThrows(WorkspaceException.class, () -> service.activate(rejected));
        assertEquals(local.zeta.workspace.WorkspaceErrorCode.SCENARIO_LIMIT_EXCEEDED, failure.getProblem());
        assertEquals(0, additions.get());
        assertNull(service.state().get("activeScenario"));
        assertEquals(false, service.state().get("cleanupRequired"));
        assertTrue(tracked(service.state()).isEmpty());
        assertTrue(server.listAllStubMappings().getMappings().isEmpty());
        assertTrue(server.getServeEvents().getServeEvents().isEmpty());
        adapterAdmin.set(server);
        service.activate("recovery");
        assertEquals("ok", serve("/ok"));
    }

    @Test public void recursiveMappingPathsDetermineRegistrationOrderAndEqualPriorityWinner() throws Exception {
        source("ordered", "z.json", rule(UUID.randomUUID(), "/overlap", "z"));
        source("ordered", "auth/deep/a.json", rule(UUID.randomUUID(), "/overlap", "deep"));
        source("ordered", "auth/b.json", rule(UUID.randomUUID(), "/overlap", "b"));
        source("ordered", "a.json", rule(UUID.randomUUID(), "/overlap", "a"));
        List<String> paths = tracked(service.activate("ordered")).stream()
                .map(item -> (String) item.get("sourcePath")).collect(java.util.stream.Collectors.toList());
        assertEquals(List.of("ordered/mappings/a.json", "ordered/mappings/auth/b.json",
                "ordered/mappings/auth/deep/a.json", "ordered/mappings/z.json"), paths);
        assertEquals("z", serve("/overlap"));
    }

    @Test public void lastFileErrorsNeverRegisterAnyPartOfTheNewScenario() throws Exception {
        source("old", "a.json", rule(UUID.randomUUID(), "/old", "old"));
        for (String kind : List.of("json", "duplicate", "size", "utf8")) {
            adapterAdmin.set(server);
            service.activate("old"); serve("/old");
            String scenario = "last-" + kind;
            UUID firstId = UUID.randomUUID();
            source(scenario, "a-first.json", rule(firstId, "/partial", "not installed"));
            Path last = source(scenario, "z-last.json", rule(UUID.randomUUID(), "/last", "not installed"));
            if (kind.equals("json")) Files.writeString(last, "{broken");
            else if (kind.equals("duplicate")) Files.writeString(last, rule(firstId, "/duplicate", "unused"));
            else if (kind.equals("size")) Files.writeString(last, "x".repeat(8193));
            else Files.write(last, new byte[] {(byte) 0xFF});
            AtomicInteger additions = new AtomicInteger();
            adapterAdmin.set(intercept((method, args) -> {
                if (method.getName().equals("addStubMapping")) additions.incrementAndGet();
                return delegate(server, method, args);
            }));
            if (kind.equals("json") || kind.equals("duplicate")) {
                assertThrows(MappingException.class, () -> service.activate(scenario));
            } else {
                WorkspaceException failure = assertThrows(WorkspaceException.class, () -> service.activate(scenario));
                assertEquals(kind.equals("size") ? local.zeta.workspace.WorkspaceErrorCode.FILE_TOO_LARGE
                        : local.zeta.workspace.WorkspaceErrorCode.UNSUPPORTED_TEXT, failure.getProblem());
            }
            assertEquals(0, additions.get());
            assertNull(service.state().get("activeScenario"));
            assertEquals(false, service.state().get("cleanupRequired"));
            assertTrue(tracked(service.state()).isEmpty());
            assertTrue(server.listAllStubMappings().getMappings().isEmpty());
            assertTrue(server.getServeEvents().getServeEvents().isEmpty());
        }
        adapterAdmin.set(server);
        service.activate("old"); assertEquals("old", serve("/old"));
    }

    @Test public void failedStopPreventsPreparationOfInvalidMappings() throws Exception {
        source("old", "a.json", rule(UUID.randomUUID(), "/old", "old"));
        source("bad", "a.json", "{broken");
        service.activate("old");
        AtomicInteger journalResets = new AtomicInteger(), additions = new AtomicInteger();
        adapterAdmin.set(intercept((method, args) -> {
            if (method.getName().equals("resetMappings")) throw new IllegalStateException("stop failed");
            if (method.getName().equals("resetRequests")) journalResets.incrementAndGet();
            if (method.getName().equals("addStubMapping")) additions.incrementAndGet();
            return delegate(server, method, args);
        }));
        error(ScenarioErrorCode.CLEANUP_FAILED, () -> service.activate("bad"));
        assertEquals(0, journalResets.get()); assertEquals(0, additions.get());
        assertEquals(true, service.state().get("cleanupRequired"));
        adapterAdmin.set(server);
        service.activate("old"); assertEquals("old", serve("/old"));
    }

    @Test public void failedJournalCleanupPreventsPreparationAndCanBeRetried() throws Exception {
        source("good", "a.json", rule(UUID.randomUUID(), "/good", "good"));
        source("bad", "a.json", "{broken");
        for (boolean afterCommit : List.of(false, true)) {
            adapterAdmin.set(server); service.activate("good"); serve("/good");
            adapterAdmin.set(intercept((method, args) -> {
                if (method.getName().equals("resetRequests")) {
                    if (afterCommit) delegate(server, method, args);
                    throw new IllegalStateException("journal cleanup failed");
                }
                return delegate(server, method, args);
            }));
            error(ScenarioErrorCode.CLEANUP_FAILED, () -> service.activate("bad"));
            assertNull(service.state().get("activeScenario"));
            assertTrue(server.listAllStubMappings().getMappings().isEmpty());
            assertEquals(true, service.state().get("cleanupRequired"));
            adapterAdmin.set(server); service.activate("good"); assertEquals("good", serve("/good"));
        }
    }

    @Test public void cleanupFailureBeforeOrAfterEffectPreventsInstallationAndCanBeRetriedByActivateOrStop() throws Exception {
        source("s", "a.json", "{}");
        for (boolean afterCommit : List.of(false, true)) {
            newService();
            AtomicInteger additions = new AtomicInteger();
            Admin broken = intercept((method, args) -> {
                if (method.getName().equals("addStubMapping")) additions.incrementAndGet();
                if (method.getName().equals("resetMappings")) {
                    if (afterCommit) delegate(server, method, args);
                    throw new IllegalStateException("reset failure");
                }
                return delegate(server, method, args);
            });
            adapterAdmin.set(broken);
            var failure = error(ScenarioErrorCode.CLEANUP_FAILED, () -> service.activate("s"));
            assertEquals(0, additions.get()); assertEquals(true, failure.getState().get("cleanupRequired"));
            assertNull(failure.getState().get("activeScenario")); assertTrue(tracked(failure.getState()).isEmpty());
            adapterAdmin.set(server);
            service.activate("s");
            adapterAdmin.set(broken);
            error(ScenarioErrorCode.CLEANUP_FAILED, () -> service.stop());
            adapterAdmin.set(server);
            service.stop(); assertEquals(false, service.state().get("cleanupRequired"));
        }
    }

    @Test public void failedSwitchCleanupNeverAddsNewScenario() throws Exception {
        source("a", "a.json", "{}"); source("b", "b.json", "{}"); service.activate("a");
        Admin broken = intercept((method, args) -> {
            if (method.getName().equals("resetMappings")) throw new IllegalStateException("reset failure");
            if (method.getName().equals("addStubMapping")) fail("New scenario installed after failed cleanup");
            return delegate(server, method, args);
        });
        adapterAdmin.set(broken);
        error(ScenarioErrorCode.CLEANUP_FAILED, () -> service.activate("b"));
        assertNull(service.state().get("activeScenario")); assertEquals(true, service.state().get("cleanupRequired"));
        adapterAdmin.set(server);
        service.activate("b"); assertEquals("b", service.state().get("activeScenario"));
    }

    @Test public void activationFailureClearsEvenUnindexedPostCommitAddsWithoutRestoringPreviousScenario() throws Exception {
        source("s", "a.json", "{}"); source("s", "b.json", "{}");
        for (boolean afterCommit : List.of(false, true)) {
            AtomicInteger additions = new AtomicInteger();
            Admin broken = intercept((method, args) -> {
                if (method.getName().equals("addStubMapping") && additions.incrementAndGet() == 2) {
                    if (afterCommit) delegate(server, method, args);
                    throw new IllegalStateException("add failure");
                }
                return delegate(server, method, args);
            });
            adapterAdmin.set(broken);
            var failure = error(ScenarioErrorCode.ACTIVATION_FAILED, () -> service.activate("s"));
            assertNull(failure.getState().get("activeScenario")); assertEquals(false, failure.getState().get("cleanupRequired"));
            assertTrue(server.listAllStubMappings().getMappings().isEmpty()); assertTrue(tracked(failure.getState()).isEmpty());
        }
    }

    @Test public void unexpectedAddEditRemoveErrorsAlwaysDeactivateAndClearBeforeOrAfterNativeCommit() throws Exception {
        for (String operation : List.of("add", "edit", "delete", "promote", "demote")) {
            for (boolean afterCommit : List.of(false, true)) {
                String scenario = operation + afterCommit;
                source(scenario, "a.json", rule(UUID.randomUUID(), "/a", "a"));
                source(scenario, "neighbor.json", rule(UUID.randomUUID(), "/neighbor", "neighbor"));
                Path text = source(scenario, "candidate.txt", rule(UUID.randomUUID(), "/new", "new"));
                adapterAdmin.set(server);
                service.activate(scenario); serve("/a");
                String journal = Json.write(server.getServeEvents());
                if (operation.equals("add")) service.createScenarioObject(scenario + "/mappings/new.json", "file");
                String nativeMethod = operation.equals("add") || operation.equals("promote") ? "addStubMapping"
                        : operation.equals("edit") ? "editStubMapping" : "removeStubMapping";
                Admin broken = intercept((method, args) -> {
                    if (method.getName().equals(nativeMethod)) {
                        if (afterCommit) delegate(server, method, args);
                        throw new IllegalStateException("native failure");
                    }
                    return delegate(server, method, args);
                });
                adapterAdmin.set(broken);
                String path = scenario + "/mappings/a.json";
                ScenarioException failure;
                if (operation.equals("add") || operation.equals("edit")) {
                    String target = operation.equals("add") ? scenario + "/mappings/new.json" : path;
                    failure = saveError(ScenarioErrorCode.MAPPING_APPLY_FAILED, target, "{\"response\":{\"body\":\"saved\"}}");
                    assertEquals(true, failure.getFileResult().get("saved")); assertTrue(Files.readString(scenarios.resolve(target)).contains("saved"));
                } else if (operation.equals("delete")) {
                    failure = error(ScenarioErrorCode.MAPPING_DELETE_APPLY_FAILED, () -> service.deleteScenarioObject(path));
                    assertEquals(true, failure.getFileResult().get("deleted")); assertEquals(true, failure.getFileResult().get("deletionStarted"));
                    assertFalse(Files.exists(scenarios.resolve(path)));
                } else {
                    String from = operation.equals("promote") ? scenario + "/mappings/candidate.txt" : path;
                    String name = operation.equals("promote") ? "candidate.json" : "a.txt";
                    failure = error(ScenarioErrorCode.MAPPING_RENAME_APPLY_FAILED, () -> service.renameScenarioObject(from, name));
                    assertEquals(true, failure.getFileResult().get("renamed"));
                    assertTrue(Files.exists(scenarios.resolve((String) failure.getFileResult().get("path"))));
                }
                assertNull(failure.getState().get("activeScenario")); assertEquals(false, failure.getState().get("cleanupRequired"));
                assertTrue(tracked(failure.getState()).isEmpty()); assertTrue(server.listAllStubMappings().getMappings().isEmpty());
                assertEquals(journal, Json.write(server.getServeEvents()));
            }
        }
    }

    @Test public void failedEmergencyCleanupDiscardsIndexAndDoesNotBlockWorkspaceOperations() throws Exception {
        source("group/s", "a.json", "{}"); service.activate("group/s");
        Admin broken = intercept((method, args) -> {
            if (method.getName().equals("editStubMapping") || method.getName().equals("resetMappings")) throw new IllegalStateException("offline");
            return delegate(server, method, args);
        });
        adapterAdmin.set(broken);
        var failure = saveError(ScenarioErrorCode.MAPPING_APPLY_FAILED, "group/s/mappings/a.json", "{}");
        assertEquals(true, failure.getState().get("cleanupRequired")); assertTrue(tracked(failure.getState()).isEmpty());
        service.saveScenarioFile("group/s/mappings/a.json", "{\"response\":{\"body\":\"disk\"}}");
        service.createScenarioObject("group/s/notes.txt", "file");
        service.renameScenarioObject("group/s/mappings/a.json", "b.json");
        service.deleteScenarioObject("group/s/mappings/b.json");
        service.renameScenarioObject("group/s", "renamed");
        service.deleteScenarioObject("group");
        assertEquals(true, service.state().get("cleanupRequired"));
        adapterAdmin.set(server);
        service.stop(); assertEquals(false, service.state().get("cleanupRequired"));
        assertTrue(server.listAllStubMappings().getMappings().isEmpty());
    }

    @Test public void jsonAndFolderRenameNeverCallNativeApiAndKeepFullDefinitionsAndUuidIdentity() throws Exception {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        source("s", "dir/a.json", rule(a, "/a", "a")); source("s", "dir/deep/b.json", rule(b, "/b", "b"));
        source("s", "dir-other/c.json", rule(c, "/c", "c")); service.activate("s");
        String before = Json.write(server.listAllStubMappings());
        StubMapping same = server.getStubMapping(a).getItem();
        Admin unused = intercept((method, args) -> { throw new AssertionError("Path-only rename called native API"); });
        adapterAdmin.set(unused);
        service.renameScenarioObject("s/mappings/dir/a.json", "renamed.json");
        service.renameScenarioObject("s/mappings/dir", "moved");
        assertEquals(before, Json.write(server.listAllStubMappings())); assertSame(same, server.getStubMapping(a).getItem());
        assertEquals("mappings/moved/renamed.json", indexedSource(a)); assertEquals("mappings/moved/deep/b.json", indexedSource(b));
        assertEquals("mappings/dir-other/c.json", indexedSource(c));
        adapterAdmin.set(server);
        service.saveScenarioFile("s/mappings/moved/renamed.json", "{\"request\":{\"url\":\"/a\"},\"response\":{\"body\":\"new\"}}");
        assertEquals("new", serve("/a")); assertTrue(server.getStubMapping(a).isPresent());
    }

    @Test public void duplicateSourceUuidAndPromotionErrorsArePreflightAndPreserveActiveScenario() throws Exception {
        UUID a = UUID.randomUUID(); source("s", "a.json", rule(a, "/a", "a")); source("s", "b.txt", "{}");
        source("s", "collision.txt", rule(a, "/bad", "bad")); source("s", "invalid.txt", "{broken"); service.activate("s");
        String before = Json.write(server.listAllStubMappings()); Map<String, String> disk = files();
        service.createScenarioObject("s/mappings/b.json", "file");
        disk = files();
        saveError(ScenarioErrorCode.MAPPING_ID_CONFLICT, "s/mappings/b.json", rule(a, "/b", "b"));
        error(ScenarioErrorCode.MAPPING_ID_CONFLICT, () -> service.renameScenarioObject("s/mappings/collision.txt", "collision.json"));
        error(ScenarioErrorCode.INVALID_MAPPING, () -> service.renameScenarioObject("s/mappings/invalid.txt", "invalid.json"));
        assertEquals(before, Json.write(server.listAllStubMappings())); assertEquals(disk, files());
        assertEquals("s", service.state().get("activeScenario"));
    }

    @Test public void addressedChangesAndStopKeepHistoryButActivationClearsIt() throws Exception {
        String json = "{\"scenarioName\":\"flow\",\"requiredScenarioState\":\"Started\",\"newScenarioState\":\"Done\","
                + "\"request\":{\"url\":\"/flow\"},\"response\":{\"body\":\"ok\"},\"metadata\":{\"zeta\":{\"user\":true},\"custom\":7}}";
        source("a", "flow.json", json); source("a", "other.json", rule(UUID.randomUUID(), "/other", "other"));
        source("b", "b.json", rule(UUID.randomUUID(), "/b", "b")); service.activate("a"); serve("/flow");
        String journal = Json.write(server.getServeEvents()); Object states = server.getAllScenarios().getScenarios().get(0).getState();
        service.saveScenarioFile("a/mappings/flow.json", json.replace("ok", "edited"));
        service.renameScenarioObject("a/mappings/flow.json", "renamed.json"); service.deleteScenarioObject("a/mappings/other.json");
        assertEquals(states, server.getAllScenarios().getScenarios().get(0).getState()); assertEquals(journal, Json.write(server.getServeEvents()));
        StubMapping mapping = server.listAllStubMappings().getMappings().get(0);
        assertEquals(Map.of("zeta", Map.of("user", true), "custom", 7), mapping.getMetadata());
        service.activate("b"); serve("/b"); String both = Json.write(server.getServeEvents());
        assertEquals(1, server.getServeEvents().getRequests().size()); service.stop();
        assertEquals(both, Json.write(server.getServeEvents())); assertTrue(server.getAllScenarios().getScenarios().isEmpty());
        service.activate("a"); assertEquals("edited", serve("/flow"));
    }

    @Test public void structuralStopFailureLeavesFilesIntactButDoesNotBlockTheirSubsequentEditing() throws Exception {
        for (boolean rename : List.of(false, true)) {
            adapterAdmin.set(server);
            source("group/s", "a.json", "{}"); service.activate("group/s");
            Admin broken = intercept((method, args) -> {
                if (method.getName().equals("resetMappings")) throw new IllegalStateException("reset failure");
                return delegate(server, method, args);
            });
            adapterAdmin.set(broken);
            var failure = error(rename ? ScenarioErrorCode.SCENARIO_RENAME_STOP_FAILED : ScenarioErrorCode.SCENARIO_DELETE_STOP_FAILED, () -> {
                if (rename) service.renameScenarioObject("group/s", "renamed"); else service.deleteScenarioObject("group/s");
            });
            assertEquals(false, failure.getFileResult().get(rename ? "renamed" : "deleted"));
            assertTrue(Files.exists(scenarios.resolve("group/s/mappings/a.json"))); assertEquals(true, failure.getState().get("cleanupRequired"));
            if (rename) service.renameScenarioObject("group/s", "renamed"); else service.deleteScenarioObject("group/s");
            assertFalse(Files.exists(scenarios.resolve("group/s")));
            adapterAdmin.set(server);
            service.stop();
            if (rename) service.deleteScenarioObject("group/renamed");
        }
    }

    @Test public void deleteAndRenameScenarioOrAncestorsClearRuntimeBeforeFilesEvenWhenScenarioIsEmpty() throws Exception {
        for (String target : List.of("group/s", "group")) for (boolean rename : List.of(false, true)) {
            adapterAdmin.set(server);
            source("group/s", "a.json", "{}"); service.activate("group/s");
            AtomicInteger resets = new AtomicInteger();
            Admin beforeFiles = intercept((method, args) -> {
                if (method.getName().equals("resetMappings")) {
                    assertTrue(Files.exists(scenarios.resolve("group/s/mappings/a.json"))); resets.incrementAndGet();
                }
                return delegate(server, method, args);
            });
            adapterAdmin.set(beforeFiles);
            if (rename) service.renameScenarioObject(target, "moved"); else service.deleteScenarioObject(target);
            assertEquals(1, resets.get()); assertNull(service.state().get("activeScenario"));
            assertFalse(Files.exists(scenarios.resolve(target))); assertTrue(server.listAllStubMappings().getMappings().isEmpty());
            Path moved = scenarios.resolve(target.equals("group") ? "moved" : "group/moved");
            if (Files.exists(moved)) service.deleteScenarioObject(scenarios.relativize(moved).toString());
        }
        adapterAdmin.set(server);
        service.createScenarioObject("empty", "scenario"); service.activate("empty");
        service.renameScenarioObject("empty", "empty-renamed"); assertNull(service.state().get("activeScenario"));
    }

    @Test public void lifecycleNeverRewritesWorkspaceOrResponseFilesOrBodyFileName() throws Exception {
        source("s", "one.json", "{\"response\":{\"bodyFileName\":\"shared.xml\"}}");
        Files.writeString(responses.resolve("shared.xml"), "shared original");
        Map<String, String> before = files();
        service.activate("s"); assertEquals("shared.xml", server.listAllStubMappings().getMappings().get(0).getResponse().getBodyFileName());
        service.activate("s"); service.stop(); service.stop(); assertEquals(before, files());
        try (var paths = Files.list(nativeRoot.resolve("mappings"))) { assertEquals(0, paths.count()); }
    }

    @Test public void failedActivationCleanupNeedsNoCandidateLedgerAndNextActivationRetriesGlobalClear() throws Exception {
        source("s", "a.json", "{}"); AtomicInteger resets = new AtomicInteger();
        Admin broken = intercept((method, args) -> {
            if (method.getName().equals("resetMappings") && resets.incrementAndGet() > 1) throw new IllegalStateException("cleanup offline");
            Object result = delegate(server, method, args);
            if (method.getName().equals("addStubMapping")) throw new IllegalStateException("after commit");
            return result;
        });
        adapterAdmin.set(broken);
        var failure = error(ScenarioErrorCode.ACTIVATION_FAILED, () -> service.activate("s"));
        assertEquals(true, failure.getState().get("cleanupRequired")); assertTrue(tracked(failure.getState()).isEmpty());
        assertEquals(1, server.listAllStubMappings().getMappings().size());
        adapterAdmin.set(server);
        service.activate("s"); assertEquals("s", service.state().get("activeScenario"));
        assertEquals(false, service.state().get("cleanupRequired")); assertEquals(1, server.listAllStubMappings().getMappings().size());
    }

}
