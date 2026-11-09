package local.zeta.runtime.sanitization;

import static org.junit.Assert.*;

import com.github.tomakehurst.wiremock.http.HttpHeader;
import com.github.tomakehurst.wiremock.http.HttpHeaders;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class JournalDataSanitizerTest {
    private final JournalDataSanitizer sanitizer = new JournalDataSanitizer();

    @Test public void ordinaryUrlsKeepTheirEncodingParametersAndOrder() {
        assertNull(sanitizer.url(null));
        for (String url : List.of("", "/", "relative/path?x=1", "./service?x=1&x=2&flag&empty=&&",
                "/service?q=a+b&other=a%20b&encoded=%2B%2f",
                "/service?token_hint=keep&note=token&%D0%B8%D0%BC%D1%8F=value",
                "https://example.test:8443/path?x=1&x=2", "//example.test/path?x=1",
                "http://[::1]:8080/service?flag")) {
            assertEquals(url, url, sanitizer.url(url));
        }
    }

    @Test public void sensitiveUrlNamesAndAliasesHideOnlyTheirValues() {
        for (String name : List.of("Authorization", "proxy-authorization", "api_key", "X-API-Key",
                "x_api_token", "X-Auth-Token", "access-key", "X-Access-Key", "password", "passwd", "pwd",
                "ToKeN", "access_token", "refresh-token", "id-token", "auth_token", "client-secret",
                "private_key", "secret", "secret-key", "session-token", "session_id", "sid", "JSESSIONID",
                "PHPSESSID", "X-Session-Token", "X-Session-ID", "cookie", "cookies")) {
            assertEquals(name, "/service?" + name + "=%5BREDACTED%5D&visible=keep",
                    sanitizer.url("/service?" + name + "=private-value&visible=keep"));
        }
    }

    @Test public void encodedRepeatedEmptyAndValuelessSensitiveParametersAreMasked() {
        String[][] cases = {
                {"/service?token=first&x=1&token=second&x=2",
                        "/service?token=%5BREDACTED%5D&x=1&token=%5BREDACTED%5D&x=2"},
                {"/service?%74oken=first&api%2Dkey=second&%70assword=third",
                        "/service?%74oken=%5BREDACTED%5D&api%2Dkey=%5BREDACTED%5D&%70assword=%5BREDACTED%5D"},
                {"/service?token&password=&flag&&x=a%20b",
                        "/service?token=%5BREDACTED%5D&password=%5BREDACTED%5D&flag&&x=a%20b"},
                {"https://example.test/path?x=1&client_secret=first",
                        "https://example.test/path?x=1&client_secret=%5BREDACTED%5D"},
                {"//example.test/path?session-id=first", "//example.test/path?session-id=%5BREDACTED%5D"}
        };
        for (String[] entry : cases) assertEquals(entry[0], entry[1], sanitizer.url(entry[0]));
    }

    @Test public void userInfoAndFragmentsAreHiddenInAbsoluteAndRelativeUrls() {
        String[][] cases = {
                {"https://user:pass@example.test/path?x=1#private", "https://%5BREDACTED%5D@example.test/path?x=1#%5BREDACTED%5D"},
                {"//user:pass@example.test/path", "//%5BREDACTED%5D@example.test/path"},
                {"/path?x=1#private", "/path?x=1#%5BREDACTED%5D"},
                {"/path#", "/path#%5BREDACTED%5D"}
        };
        for (String[] entry : cases) assertEquals(entry[0], entry[1], sanitizer.url(entry[0]));
    }

    @Test public void malformedOpaqueAndInvalidEncodedNamesUseAWholeUrlFallback() {
        for (String url : List.of("/bad path?token=private", "/%zz", "/?%C3%28=value", "/?%FF=value",
                "http://[bad", "http:/service?token=private", "mailto:user@example.test", "urn:example:value",
                "//bad host/path", "https://example.test:abc/path")) {
            assertEquals(url, "[REDACTED]", sanitizer.url(url));
        }
    }

    @Test public void sensitiveHeaderNamesAndAliasesMaskEveryValue() {
        for (String name : List.of("Authorization", "PROXY-AUTHORIZATION", "X-API-Key", "api_key",
                "x_api_token", "X-Auth-Token", "access-key", "X-Access-Key", "Password", "passwd", "pwd",
                "TOKEN", "Access-Token", "refresh_token", "ID-Token", "auth_token", "Client-Secret",
                "private_key", "secret", "secret-key", "Session-Token", "session_id", "SID", "JSESSIONID",
                "PHPSESSID", "X-Session-Token", "X-Session-ID", "cookies")) {
            HttpHeaders headers = new HttpHeaders(new HttpHeader(name, "first-secret", "second-secret", ""));
            assertEquals(name, Map.of(name, List.of("[REDACTED]", "[REDACTED]", "[REDACTED]")), sanitizer.headers(headers));
        }
    }

    @Test public void setCookieValuesAreFullyMaskedWithoutChangingOtherHeadersOrTheSource() {
        for (String name : List.of("Set-Cookie", "set-cookie", "SET-COOKIE", "sEt-CoOkIe")) {
            List<String> values = List.of("id=first; Path=/; HttpOnly", "theme=dark; SameSite=Strict", "");
            HttpHeaders headers = new HttpHeaders(new HttpHeader(name, values),
                    new HttpHeader("Cookie", "id=first; theme=dark"),
                    new HttpHeader("X-Safe", "keep", "also keep"));
            List<HttpHeader> snapshot = new ArrayList<>(headers.all());
            assertEquals(name, Map.of(name, List.of("[REDACTED]", "[REDACTED]", "[REDACTED]"),
                    "Cookie", List.of("id=[REDACTED]; theme=[REDACTED]"),
                    "X-Safe", List.of("keep", "also keep")), sanitizer.headers(headers));
            assertEquals(snapshot, new ArrayList<>(headers.all()));
            assertEquals(values, headers.getHeader(name).values());
        }
    }

    @Test public void ordinaryAndMultivaluedHeadersKeepTheirNamesAndValues() {
        HttpHeaders headers = new HttpHeaders(
                new HttpHeader("Accept", "application/json", "text/xml"),
                new HttpHeader("X-Trace", "first", "second"),
                new HttpHeader("X-Token-Hint", "ordinary"),
                new HttpHeader("X-Note", "token is an ordinary value", "", "tab\tallowed"));
        assertEquals(Map.of("Accept", List.of("application/json", "text/xml"),
                "X-Trace", List.of("first", "second"), "X-Token-Hint", List.of("ordinary"),
                "X-Note", List.of("token is an ordinary value", "", "tab\tallowed")), sanitizer.headers(headers));
        assertEquals(Map.of(), sanitizer.headers(null));
        assertEquals(Map.of(), sanitizer.headers(new HttpHeaders()));
    }

    @Test public void urlHeadersMaskCredentialsQueryValuesAndFragments() {
        for (String name : List.of("Referer", "LOCATION", "Content-Location", "content_location")) {
            HttpHeaders headers = new HttpHeaders(new HttpHeader(name,
                    "https://example.test/path?visible=keep",
                    "https://user:pass@example.test/path?token=private&x=1#private",
                    "/next?password=private&x=1", "not a URI"));
            assertEquals(name, Map.of(name, List.of("https://example.test/path?visible=keep",
                    "https://%5BREDACTED%5D@example.test/path?token=%5BREDACTED%5D&x=1#%5BREDACTED%5D",
                    "/next?password=%5BREDACTED%5D&x=1", "[REDACTED]")), sanitizer.headers(headers));
        }
    }

    @Test public void invalidHeaderValuesAreHiddenWithoutDroppingOtherValues() {
        for (String value : List.of("line\nbreak", "line\rbreak", "zero\u0000byte", "delete\u007fbyte")) {
            assertEquals(Map.of("X-Note", List.of("safe", "[REDACTED]")),
                    sanitizer.headers(new HttpHeaders(new HttpHeader("X-Note", "safe", value))));
        }
    }

    @Test public void invalidHeaderNamesMakeTheWholeHeaderViewEmpty() {
        for (String name : List.of("", "Bad Name", "Bad:Name", "Bad\tName", "имя")) {
            HttpHeaders headers = new HttpHeaders(new HttpHeader("X-Safe", "keep"), new HttpHeader(name, "private"));
            assertEquals(name, Map.of(), sanitizer.headers(headers));
        }
    }

    @Test public void cookiesKeepNamesOrderAndDuplicatesWhileHidingAllValues() {
        String[][] cases = {
                {"a=one; a=two; theme=light", "a=[REDACTED]; a=[REDACTED]; theme=[REDACTED]"},
                {" a=one ; b=\"two\" ", "a=[REDACTED]; b=[REDACTED]"},
                {"empty=; quoted=\"\"", "empty=[REDACTED]; quoted=[REDACTED]"},
                {"sid=abc==; path=/v1", "sid=[REDACTED]; path=[REDACTED]"},
                {"", ""}
        };
        for (String[] entry : cases) {
            assertEquals(entry[0], Map.of("Cookie", List.of(entry[1])),
                    sanitizer.headers(new HttpHeaders(new HttpHeader("Cookie", entry[0]))));
        }
    }

    @Test public void malformedCookiesHideTheWholeCookieValue() {
        for (String value : List.of(" ", "flag", "=value", "bad name=value", "a=one;", "a=one;;b=two",
                "a=\"unterminated", "a=\"two words\"", "a=a,b", "a=a\\b", "a=я")) {
            assertEquals(value, Map.of("Cookie", List.of("[REDACTED]")),
                    sanitizer.headers(new HttpHeaders(new HttpHeader("Cookie", value))));
        }
    }

    @Test public void separateCookieHeaderValuesAreSanitizedIndependently() {
        assertEquals(Map.of("cOoKiE", List.of("a=[REDACTED]; a=[REDACTED]", "", "[REDACTED]")),
                sanitizer.headers(new HttpHeaders(new HttpHeader("cOoKiE", "a=1; a=2", "", "malformed"))));
    }

    @Test public void safeDiffReportsArePreservedVerbatim() {
        for (String report : List.of("", "Request was not matched\nGET /service\nExpected: 200\nActual: 404",
                "Обычный отчёт\r\n  строка с отступом\t42")) {
            assertEquals(report, sanitizer.diff(report));
        }
    }

    @Test public void sensitiveDiffWordsMaskTheWholeMultilineReport() {
        for (String word : List.of("AUTHORIZATION", "Bearer", "To_Ke-N", "PASS-WORD", "PaSs_Wd",
                "Se_Cr-Et", "API_KEY", "a-p-i-k-e-y", "COOKIE", "session-id", "tokenizer")) {
            assertEquals(word, "[REDACTED]", sanitizer.diff("Safe prefix\n" + word + "=private\nSafe suffix"));
        }
        assertEquals("[REDACTED]", sanitizer.diff(null));
    }

    @Test public void diffSizeLimitUsesUtf8BytesAndAcceptsTheExactBoundary() {
        String asciiBoundary = "x".repeat(1024 * 1024);
        String utf8Boundary = "ж".repeat(512 * 1024);
        assertEquals(asciiBoundary, sanitizer.diff(asciiBoundary));
        assertEquals(utf8Boundary, sanitizer.diff(utf8Boundary));
        assertEquals("[REDACTED]", sanitizer.diff(asciiBoundary + "x"));
        assertEquals("[REDACTED]", sanitizer.diff(utf8Boundary + "ж"));
    }

    @Test public void repeatedSanitizationDoesNotChangeSourceHeadersOrLists() {
        List<String> originalValues = new ArrayList<>(List.of("first-secret", "second-secret"));
        HttpHeaders headers = new HttpHeaders(new HttpHeader("Authorization", originalValues),
                new HttpHeader("Cookie", "theme=light; theme=dark"),
                new HttpHeader("Referer", "https://example.test/?token=private"),
                new HttpHeader("X-Safe", "keep"));
        List<HttpHeader> snapshot = new ArrayList<>(headers.all());
        Map<String, List<String>> expected = Map.of("Authorization", List.of("[REDACTED]", "[REDACTED]"),
                "Cookie", List.of("theme=[REDACTED]; theme=[REDACTED]"),
                "Referer", List.of("https://example.test/?token=%5BREDACTED%5D"), "X-Safe", List.of("keep"));
        assertEquals(expected, sanitizer.headers(headers));
        assertEquals(expected, sanitizer.headers(headers));
        assertEquals(snapshot, new ArrayList<>(headers.all()));
        assertEquals(List.of("first-secret", "second-secret"), headers.getHeader("Authorization").values());
        assertEquals(List.of("first-secret", "second-secret"), originalValues);
        assertEquals("theme=light; theme=dark", headers.getHeader("Cookie").firstValue());
        assertEquals("https://example.test/?token=private", headers.getHeader("Referer").firstValue());
    }
}
