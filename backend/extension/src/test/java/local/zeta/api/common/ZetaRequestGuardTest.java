package local.zeta.api.common;

import static org.junit.Assert.*;
import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.extension.requestfilter.ContinueAction;
import com.github.tomakehurst.wiremock.extension.requestfilter.RequestFilterAction;
import com.github.tomakehurst.wiremock.extension.requestfilter.StopAction;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class ZetaRequestGuardTest {
    private static final String TRUSTED = "https://project.test";
    private final ZetaRequestGuard guard = new ZetaRequestGuard(TRUSTED);

    private RequestFilterAction action(String method, String path, Map<String, ?> headers) {
        LoggedRequest request = Json.read(Json.write(Map.of("url", path, "absoluteUrl", "http://localhost" + path,
                "method", method, "headers", headers)), LoggedRequest.class);
        return guard.filter(request, null);
    }

    private void decision(boolean allowed, String method, Map<String, ?> headers) {
        RequestFilterAction result = action(method, "/zeta/api/scenarios", headers);
        assertEquals(method + " " + headers, allowed, result instanceof ContinueAction);
        if (!allowed) {
            assertEquals(403, ((StopAction) result).getResponseDefinition().getStatus());
            assertEquals(Map.of("error", Map.of("code", "REQUEST_ORIGIN_DENIED", "message", "Request origin is not permitted")),
                    Json.read(((StopAction) result).getResponseDefinition().getBody(), Map.class));
        }
    }

    @Test public void checksCompleteBrowserAndClientMatrixForReadsAndMutations() {
        for (String origin : new String[]{null, TRUSTED, "https://evil.test", "null", "", "https://project.test/"}) {
            for (String site : new String[]{null, "same-origin", "same-site", "cross-site", "none", "", "unknown"}) {
                for (String marker : new String[]{null, "1", "0", "", "1,1"}) {
                    Map<String, String> headers = new LinkedHashMap<>();
                    if (origin != null) headers.put("Origin", origin);
                    if (site != null) headers.put("Sec-Fetch-Site", site);
                    if (marker != null) headers.put("X-Zeta-Request", marker);
                    boolean clean = (marker == null || marker.equals("1")) && (site == null || site.equals("same-origin"));
                    boolean browser = TRUSTED.equals(origin);
                    boolean read = clean && (browser || (origin == null && (site == null || site.equals("same-origin"))));
                    boolean write = clean && (browser || (origin == null && site == null && "1".equals(marker)));
                    for (String method : List.of("GET", "HEAD")) decision(read, method, headers);
                    for (String method : List.of("POST", "PUT", "PATCH", "DELETE", "TRACE")) decision(write, method, headers);
                }
            }
        }
    }

    @Test public void partialFetchMetadataNeverBecomesAHeaderlessClient() {
        for (String name : List.of("Sec-Fetch-Mode", "sec-fetch-dest", "SEC-FETCH-USER", "Sec-Fetch-Future")) {
            Map<String, String> headers = Map.of(name, "cors", "X-Zeta-Request", "1");
            decision(false, "POST", headers);
            decision(false, "GET", headers);
            decision(true, "GET", Map.of(name, "cors", "Sec-Fetch-Site", "same-origin"));
            decision(true, "POST", Map.of(name, "cors", "Origin", TRUSTED));
        }
    }

    @Test public void rejectsDuplicateAndCombinedValuesEvenWhenIdentical() {
        for (String name : List.of("Origin", "Sec-Fetch-Site", "X-Zeta-Request")) {
            String value = name.equals("Origin") ? TRUSTED : name.equals("Sec-Fetch-Site") ? "same-origin" : "1";
            for (Object bad : List.of(List.of(value, value), List.of(value, "evil"), value + ", " + value, "", " ", value + "\r\n", value + "\tbad")) {
                Map<String, Object> headers = new LinkedHashMap<>();headers.put("Origin", TRUSTED);headers.put(name, bad);
                decision(false, "GET", headers);decision(false, "POST", headers);
            }
        }
        decision(false, "GET", Map.of("Origin", TRUSTED + " " + TRUSTED));
    }

    @Test public void acceptsCaseInsensitiveNamesAndOnlyOuterHttpWhitespace() {
        decision(true, "POST", Map.of("oRiGiN", " \tHTTPS://PROJECT.TEST:443\t ", "sEC-fETCH-sITE", " same-origin "));
        decision(true, "POST", Map.of("x-zeta-request", " \t1\t "));
        decision(false, "POST", Map.of("Origin", TRUSTED, "Sec-Fetch-Site", "Same-Origin"));
    }

    @Test public void staticReadsNativeAdminAndStubsKeepTheirBehavior() {
        for (String path : List.of("/zeta/", "/zeta/index.html", "/zeta/assets/main.js", "/zeta/apix")) {
            assertTrue(action("GET", path, Map.of("Origin", "null")) instanceof ContinueAction);
        }
        for (String path : List.of("/mappings", "/__admin/reset", "/zeta-other/api", "/anything")) {
            assertTrue(action("POST", path, Map.of()) instanceof ContinueAction);
        }
        assertTrue(action("OPTIONS", "/zeta/api/scenarios", Map.of("Origin", "null")) instanceof ContinueAction);
        assertFalse(guard.applyToStubs());assertTrue(guard.applyToAdmin());
    }

    @Test public void matchesWireMockAdminRootRemovalAndApiBoundary() {
        for (String path : List.of("/zeta/api", "/zeta/api/", "/__admin/zeta/api/scenarios?x=1",
                "/zeta/__admin/api/scenarios", "/__admin/__admin/zeta/api/scenarios")) {
            assertTrue(path, action("GET", path, Map.of("Origin", "null")) instanceof StopAction);
            assertTrue(path, action("POST", path, Map.of()) instanceof StopAction);
        }
        assertTrue(action("DELETE", "/zeta/future", Map.of()) instanceof StopAction);
    }

    @Test public void rejectsMethodOverrideWithoutChangingNativeAdmin() {
        for (String header : List.of("X-HTTP-Method", "X-HTTP-Method-Override", "X-Method-Override")) {
            decision(false, "GET", Map.of(header, "DELETE"));
            decision(false, "POST", Map.of(header, "GET", "X-Zeta-Request", "1"));
            assertTrue(action("POST", "/reset", Map.of(header, "DELETE")) instanceof ContinueAction);
        }
        assertTrue(action("GET", "/zeta/api/scenarios?_method=DELETE", Map.of()) instanceof StopAction);
    }

    @Test public void comparesExplicitOriginTuplesWithoutHostOrForwardedTrust() {
        AllowedOrigins origins = new AllowedOrigins("https://project.test,http://127.0.0.1:5173,http://[::1]:5173");
        assertTrue(origins.contains("HTTPS://PROJECT.TEST:443"));
        assertTrue(origins.contains("http://127.0.0.1:5173"));
        assertTrue(origins.contains("http://[::1]:5173"));
        for (String value : List.of("http://project.test", "https://project.test:444", "https://project.test.evil", "https://sub.project.test", "null")) assertFalse(value, origins.contains(value));
        decision(false, "POST", Map.of("Origin", "https://evil.test", "Host", "project.test", "X-Forwarded-Host", "project.test", "X-Zeta-Request", "1"));
        assertTrue(new AllowedOrigins("http://project.test").contains("http://project.test:80"));
    }

    @Test public void rejectsMissingEmptyAndMalformedOriginConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new ZetaRequestGuard(null));
        for (String bad : List.of("", " ", ",", TRUSTED + ",", "null", "*", "https://*.project.test", "ftp://project.test",
                "https://project.test/", "https://project.test/path", "https://user@project.test", "https://project.test?x=1", "https://project.test#x",
                "https://project.test:", "https://project.test:0", "https://project.test:65536", "https://project.test:-1", "https://project.test:foo",
                "https://project%2etest", "https://project.test evil", "https://привет.test", "https://[fe80::1%25eth0]")) {
            IllegalArgumentException failure = assertThrows(bad, IllegalArgumentException.class, () -> new ZetaRequestGuard(bad));
            assertTrue(failure.getMessage().startsWith("ZETA_ALLOWED_ORIGINS"));
        }
    }
}
