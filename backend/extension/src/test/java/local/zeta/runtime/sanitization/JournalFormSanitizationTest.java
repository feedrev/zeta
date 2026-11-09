package local.zeta.runtime.sanitization;

import static org.junit.Assert.*;

import com.github.tomakehurst.wiremock.http.HttpHeader;
import com.github.tomakehurst.wiremock.http.HttpHeaders;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class JournalFormSanitizationTest {
    private static final String FORM = "application/x-www-form-urlencoded";
    private final JournalDataSanitizer sanitizer = new JournalDataSanitizer();

    private HttpHeaders headers(String contentType) {
        return new HttpHeaders(new HttpHeader("Content-Type", contentType));
    }

    private String body(String source) {
        return sanitizer.body(source.getBytes(StandardCharsets.UTF_8), headers(FORM));
    }

    @Test public void ordinaryParametersKeepValuesOrderAndRawEncoding() {
        for (String source : List.of("a=first&b=second&a=third", "flag&empty=&=value&&tail&",
                "q=a+b&other=a%20b&literal=%2b%2B&encoded=%2520&slash=%2f%2F",
                "first+name=Alice+Smith&first%20name=Bob%20Jones", "&&", "=", "==",
                "note=token&password_hint=ordinary&value=%26%3d%3D")) {
            assertEquals(source, source, body(source));
        }
    }

    @Test public void sensitiveNamesAndAliasesKeepTheirSpellingAndPosition() {
        for (String name : List.of("password", "PASSWD", "pwd", "ToKeN", "access_token", "refresh-token",
                "id-token", "auth_token", "Authorization", "proxy-authorization", "api_key", "X-API-Key",
                "x_api_token", "X-Auth-Token", "access-key", "X-Access-Key", "Client-Secret", "private_key",
                "secret", "secret-key", "session-token", "session_id", "sid", "JSESSIONID", "PHPSESSID",
                "X-Session-Token", "X-Session-ID", "cookie", "cookies")) {
            assertEquals(name, "before=keep&" + name + "=%5BREDACTED%5D&after=keep",
                    body("before=keep&" + name + "=private&after=keep"));
        }
    }

    @Test public void repeatsBareFieldsEmptyValuesAndSegmentsArePreservedAroundMasking() {
        String[][] cases = {
                {"token=first&x=1&token=second&x=2", "token=%5BREDACTED%5D&x=1&token=%5BREDACTED%5D&x=2"},
                {"token&password=&ordinary&empty=", "token=%5BREDACTED%5D&password=%5BREDACTED%5D&ordinary&empty="},
                {"&&token&&x=&", "&&token=%5BREDACTED%5D&&x=&"},
                {"&=value&&password=private&", "&=value&&password=%5BREDACTED%5D&"}
        };
        for (String[] entry : cases) assertEquals(entry[0], entry[1], body(entry[0]));
    }

    @Test public void onlyTheFirstEqualsSeparatesANameFromItsEntireValue() {
        assertEquals("ordinary=a=b==c&token=%5BREDACTED%5D&other==tail&==",
                body("ordinary=a=b==c&token=a=b==c&other==tail&=="));
        assertEquals("token=%5BREDACTED%5D&ordinary=a%3Db%26c", body("token=a%3Db%26c&ordinary=a%3Db%26c"));
    }

    @Test public void percentEncodedSensitiveNamesAreMatchedWithoutRewritingThem() {
        assertEquals("%74oken=%5BREDACTED%5D&api%5fkey=%5BREDACTED%5D&ClIeNt%2DSeCrEt=%5BREDACTED%5D"
                        + "&p%61ssword=%5BREDACTED%5D&x=keep",
                body("%74oken=private&api%5fkey=private&ClIeNt%2DSeCrEt=private&p%61ssword=private&x=keep"));
    }

    @Test public void utf8NamesValuesPlusAndEncodedSpacesKeepTheirOriginalRepresentation() {
        String source = "имя=Привет+мир&caf%C3%A9=caf%C3%A9&first+name=Alice+Smith&first%20name=Bob%20Jones"
                + "&q=%D0%9F%D1%80%D0%B8%D0%B2%D0%B5%D1%82&token=private";
        String expected = "имя=Привет+мир&caf%C3%A9=caf%C3%A9&first+name=Alice+Smith&first%20name=Bob%20Jones"
                + "&q=%D0%9F%D1%80%D0%B8%D0%B2%D0%B5%D1%82&token=%5BREDACTED%5D";
        assertEquals(expected, body(source));
        assertEquals("token=%5BREDACTED%5D&x=keep", body("\uFEFFtoken=private&x=keep"));
    }

    @Test public void supportedCharsetsUseTheCorrespondingEncodedMarker() {
        String[][] cases = {
                {"UTF-8", "%5BREDACTED%5D"}, {"US-ASCII", "%5BREDACTED%5D"},
                {"ISO-8859-1", "%5BREDACTED%5D"}, {"windows-1251", "%5BREDACTED%5D"},
                {"UTF-16LE", "%5B%00REDACTED%5D%00"}, {"UTF-16BE", "%00%5BREDACTED%00%5D"},
                {"UTF-16", "%FE%FF%00%5BREDACTED%FE%FF%00%5D"}
        };
        for (String[] entry : cases) {
            byte[] source = "token=private&x=keep".getBytes(Charset.forName(entry[0]));
            assertEquals(entry[0], "token=" + entry[1] + "&x=keep",
                    sanitizer.body(source, headers(FORM + "; charset=\"" + entry[0] + "\"")));
        }
    }

    @Test public void escapedNamesAreDecodedUsingTheDeclaredCharset() {
        String[][] cases = {
                {"ISO-8859-1", "caf%E9=value&password=private", "caf%E9=value&password=%5BREDACTED%5D"},
                {"windows-1251", "%E8%EC%FF=value&password=private", "%E8%EC%FF=value&password=%5BREDACTED%5D"},
                {"UTF-16LE", "%70%00assword=private", "%70%00assword=%5B%00REDACTED%5D%00"},
                {"UTF-16BE", "%00%70assword=private", "%00%70assword=%00%5BREDACTED%00%5D"},
                {"UTF-16", "%FE%FF%00%70assword=private", "%FE%FF%00%70assword=%FE%FF%00%5BREDACTED%FE%FF%00%5D"}
        };
        for (String[] entry : cases) {
            assertEquals(entry[0], entry[2], sanitizer.body(entry[1].getBytes(Charset.forName(entry[0])),
                    headers(FORM + "; charset=" + entry[0])));
        }
        assertEquals("имя=Привет&password=%5BREDACTED%5D", sanitizer.body("имя=Привет&password=private".getBytes(Charset.forName("windows-1251")),
                headers(FORM + "; charset=windows-1251")));
    }

    @Test public void malformedEscapesInAnyNameOrValueHideTheWholeBody() {
        for (String invalid : List.of("%", "%2", "%GG", "%0G", "%u0070", "%ＦＦ", "%０0")) {
            for (String source : List.of(invalid + "=private&x=keep", "x=" + invalid + "&password=private", "token=" + invalid)) {
                assertEquals(source, "[REDACTED]", body(source));
            }
        }
    }

    @Test public void invalidDecodedNamesNeverExposeAnyParameters() {
        for (String name : List.of("%C3%28", "%FF", "%ED%A0%80", "%E2%82", "%00", "%0A", "%09", "%7F", "%C2%85")) {
            assertEquals(name, "[REDACTED]", body("safe=keep&" + name + "=private&token=private"));
        }
        assertEquals("[REDACTED]", sanitizer.body("%70=private".getBytes(StandardCharsets.UTF_16LE), headers(FORM + "; charset=UTF-16LE")));
        assertEquals("[REDACTED]", sanitizer.body("caf%C3%A9=private".getBytes(StandardCharsets.US_ASCII), headers(FORM + "; charset=US-ASCII")));
        assertEquals("[REDACTED]", sanitizer.body("%85=private".getBytes(StandardCharsets.ISO_8859_1), headers(FORM + "; charset=ISO-8859-1")));
    }

    @Test public void literalControlCharactersInNamesOrValuesCauseWholeBodyFallback() {
        for (String control : List.of("\u0000", "\r", "\n", "\t", "\u007f", "\u0085")) {
            for (String source : List.of("bad" + control + "name=private", "ordinary=before" + control + "after", "token=" + control)) {
                assertEquals("[REDACTED]", body(source));
            }
        }
    }

    @Test public void invalidInputBytesCannotBeSilentlyReplacedOrReturnedRaw() {
        for (byte[] source : List.of(new byte[]{'x', '=', (byte) 0xff}, new byte[]{(byte) 0xc3, 0x28, '=', 'x'},
                new byte[]{'x', '=', (byte) 0xed, (byte) 0xa0, (byte) 0x80})) {
            assertEquals("[REDACTED]", sanitizer.body(source, headers(FORM)));
        }
        assertEquals("[REDACTED]", sanitizer.body(new byte[]{'x', '=', (byte) 0xff}, headers(FORM + "; charset=US-ASCII")));
        assertEquals("[REDACTED]", sanitizer.body(new byte[]{0x70}, headers(FORM + "; charset=UTF-16LE")));
    }

    @Test public void formMediaTypeCaseAndValidCharsetParametersAreAccepted() {
        byte[] source = "token=private&x=keep".getBytes(StandardCharsets.UTF_8);
        for (String contentType : List.of(FORM, "APPLICATION/X-WWW-FORM-URLENCODED",
                " application/x-www-form-urlencoded ; charset=\"utf-8\" ", FORM + "; profile=x; CHARSET=UTF-8")) {
            assertEquals(contentType, "token=%5BREDACTED%5D&x=keep", sanitizer.body(source, headers(contentType)));
        }
    }

    @Test public void nullAndEmptyInputsKeepTheirDocumentedValues() {
        assertNull(sanitizer.body(null, headers(FORM)));
        assertNull(sanitizer.body(null, null));
        assertEquals("", sanitizer.body(new byte[0], headers(FORM)));
        assertEquals("", sanitizer.body(new byte[0], null));
    }

    @Test public void missingOrInvalidContentTypesAndUnsupportedEncodersUseSafeFallback() {
        byte[] source = "password=private".getBytes(StandardCharsets.UTF_8);
        assertEquals("[REDACTED]", sanitizer.body(source, null));
        assertEquals("[REDACTED]", sanitizer.body(source, new HttpHeaders()));
        assertEquals("[REDACTED]", sanitizer.body(source, new HttpHeaders(new HttpHeader("Content-Type", FORM, FORM))));
        for (String contentType : List.of("text/plain", FORM + "; charset=does-not-exist", FORM + "; charset=\"\"",
                FORM + "; charset=UTF-8; charset=UTF-8", FORM + "; charset=\"UTF-8", FORM + "; charset=ISO-2022-CN")) {
            assertEquals(contentType, "[REDACTED]", sanitizer.body(source, headers(contentType)));
        }
    }

    @Test public void inputLimitCountsBytesAndIsCheckedBeforeSensitiveValuesShrink() {
        String ascii = "q=" + "x".repeat(1024 * 1024 - 2);
        String unicode = "q=" + "ж".repeat((1024 * 1024 - 2) / 2);
        for (String source : List.of(ascii, unicode)) {
            byte[] bytes = source.getBytes(StandardCharsets.UTF_8);
            assertEquals(1024 * 1024, bytes.length);
            assertEquals(source, sanitizer.body(bytes, headers(FORM)));
        }
        assertEquals("[REDACTED]", body(ascii + "x"));
        assertEquals("[REDACTED]", body(unicode + "ж"));
        assertEquals("[REDACTED]", body("password=" + "x".repeat(1024 * 1024)));
    }

    @Test public void markerExpansionAcceptsTheExactOutputBoundaryAndRejectsOverflow() {
        String expectedPrefix = "token=%5BREDACTED%5D&q=";
        String padding = "x".repeat(1024 * 1024 - expectedPrefix.length());
        String source = "token=&q=" + padding;
        String expected = expectedPrefix + padding;
        assertTrue(source.getBytes(StandardCharsets.UTF_8).length < 1024 * 1024);
        assertEquals(1024 * 1024, expected.getBytes(StandardCharsets.UTF_8).length);
        assertEquals(expected, body(source));
        assertTrue((source + "x").getBytes(StandardCharsets.UTF_8).length <= 1024 * 1024);
        assertEquals("[REDACTED]", body(source + "x"));
    }

    @Test public void transcodingCanExceedTheUtf8OutputLimitWithoutExceedingTheInputLimit() {
        HttpHeaders headers = headers(FORM + "; charset=ISO-8859-1");
        String boundary = "q=" + "é".repeat((1024 * 1024 - 2) / 2);
        byte[] source = boundary.getBytes(StandardCharsets.ISO_8859_1);
        assertTrue(source.length < 1024 * 1024);
        assertEquals(1024 * 1024, boundary.getBytes(StandardCharsets.UTF_8).length);
        assertEquals(boundary, sanitizer.body(source, headers));
        byte[] overflow = (boundary + "é").getBytes(StandardCharsets.ISO_8859_1);
        assertTrue(overflow.length < 1024 * 1024);
        assertEquals("[REDACTED]", sanitizer.body(overflow, headers));
    }

    @Test public void repeatedSuccessAndFallbackLeaveInputBytesAndHeadersUnchanged() {
        HttpHeaders headers = new HttpHeaders(new HttpHeader("Content-Type", FORM + "; charset=UTF-8"),
                new HttpHeader("Authorization", "private"));
        List<HttpHeader> snapshot = new ArrayList<>(headers.all());
        byte[] valid = "\uFEFFpassword=private&x=a%20b".getBytes(StandardCharsets.UTF_8);
        byte[] invalid = "token=%".getBytes(StandardCharsets.UTF_8);
        for (byte[] source : List.of(valid, invalid)) {
            byte[] before = source.clone();
            String output = sanitizer.body(source, headers);
            assertEquals(source == valid ? "password=%5BREDACTED%5D&x=a%20b" : "[REDACTED]", output);
            assertEquals(output, sanitizer.body(source, headers));
            assertArrayEquals(before, source);
            assertEquals(snapshot, new ArrayList<>(headers.all()));
        }
        assertEquals("private", headers.getHeader("Authorization").firstValue());
    }
}
