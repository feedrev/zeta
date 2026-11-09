package local.zeta.runtime.sanitization;

import static org.junit.Assert.*;

import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.http.HttpHeader;
import com.github.tomakehurst.wiremock.http.HttpHeaders;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import wiremock.com.fasterxml.jackson.databind.DeserializationFeature;
import wiremock.com.fasterxml.jackson.databind.JsonNode;
import wiremock.com.fasterxml.jackson.databind.ObjectMapper;

public class JournalBodySanitizerTest {
    private final JournalDataSanitizer sanitizer = new JournalDataSanitizer();
    private final ObjectMapper json = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private final HttpHeaders jsonHeaders = headers("application/json");

    private HttpHeaders headers(String contentType) {
        return new HttpHeaders(new HttpHeader("Content-Type", contentType));
    }

    private String body(String source) {
        return sanitizer.body(source.getBytes(StandardCharsets.UTF_8), jsonHeaders);
    }

    private void assertJsonEquals(String expected, String actual) throws Exception {
        assertEquals(json.readTree(expected), json.readTree(actual));
    }

    private String zeroArray(int elements) {
        return "[" + "0,".repeat(elements - 1) + "0]";
    }

    private String nestedArrays(int arrays) {
        return "[".repeat(arrays) + "0" + "]".repeat(arrays);
    }

    @Test public void nestedObjectsAndArraysPreserveOrdinaryValuesAndHideSensitiveFields() throws Exception {
        String source = "{\"ordinary\":{\"text\":\"Привет\",\"number\":42,\"flag\":false,\"nil\":null,"
                + "\"object\":{},\"array\":[],\"password_hint\":\"keep\"},"
                + "\"items\":[{\"api_key\":{\"hidden\":[1,true]},\"name\":\"first\"},"
                + "{\"X-Session-ID\":null,\"values\":[1,true,null,\"text\"]}],"
                + "\"AUTHORIZATION\":\"private\",\"client-secret\":[{\"hidden\":\"private\"}]}";
        String expected = "{\"ordinary\":{\"text\":\"Привет\",\"number\":42,\"flag\":false,\"nil\":null,"
                + "\"object\":{},\"array\":[],\"password_hint\":\"keep\"},"
                + "\"items\":[{\"api_key\":\"[REDACTED]\",\"name\":\"first\"},"
                + "{\"X-Session-ID\":\"[REDACTED]\",\"values\":[1,true,null,\"text\"]}],"
                + "\"AUTHORIZATION\":\"[REDACTED]\",\"client-secret\":\"[REDACTED]\"}";
        assertJsonEquals(expected, body(source));
    }

    @Test public void sensitiveValuesOfEveryJsonTypeAreReplacedAsAWhole() throws Exception {
        for (String value : List.of("null", "true", "7", "\"private\"", "{}", "[]", "{\"nested\":[1,2]}", "[1,{\"x\":2}]")) {
            assertJsonEquals("{\"password\":\"[REDACTED]\",\"visible\":null}",
                    body("{\"password\":" + value + ",\"visible\":null}"));
        }
    }

    @Test public void rootArraysScalarsAndNullKeepTheirJsonTypes() throws Exception {
        for (String value : List.of("null", "true", "false", "42", "-1", "1.25", "\"\"", "\"Привет\"", "{}", "[]")) {
            assertJsonEquals(value, body(value));
        }
        assertJsonEquals("[{\"token\":\"[REDACTED]\",\"ok\":true},null,[1,2]]",
                body("[{\"token\":\"private\",\"ok\":true},null,[1,2]]"));
    }

    @Test public void ordinaryLargeIntegersAndDecimalsKeepTheirPrecision() throws Exception {
        JsonNode result = json.readTree(body("{\"integer\":18446744073709551617001,"
                + "\"decimal\":123.450000000000000000000001}"));
        assertEquals(new BigInteger("18446744073709551617001"), result.get("integer").bigIntegerValue());
        assertEquals(0, new BigDecimal("123.450000000000000000000001").compareTo(result.get("decimal").decimalValue()));
    }

    @Test public void nonStandardMalformedAndAmbiguousJsonUsesAWholeBodyFallback() {
        for (String source : List.of("{\"x\":1,\"x\":2}", "{\"outer\":{\"password\":1,\"password\":2}}",
                "{} {}", "{} true", "null false", "{}garbage", "/* comment */ {}", "// comment\n{}",
                "{} // comment", "{'x':1}", "{x:1}", "[1,]", "{\"x\":1,}", "[1,,2]", "[NaN]", "+1", "01",
                "{", "[1", "\"unterminated", " ", "\t\r\n")) {
            assertEquals(source, "[REDACTED]", body(source));
        }
    }

    @Test public void nullAndEmptyBytesAreHandledBeforeContentTypeValidation() {
        assertNull(sanitizer.body(null, null));
        assertNull(sanitizer.body(null, jsonHeaders));
        for (HttpHeaders headers : new HttpHeaders[]{null, new HttpHeaders(), jsonHeaders, headers("text/plain")}) {
            assertEquals("", sanitizer.body(new byte[0], headers));
        }
    }

    @Test public void jsonMediaTypesCaseAndValidParametersAreAccepted() throws Exception {
        byte[] source = "{\"token\":\"private\",\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        for (String contentType : List.of("application/json", "APPLICATION/JSON", "application/problem+json",
                "application/vnd.zeta+json", "APPLICATION/PROBLEM+JSON",
                " application/json ; charset=\"UTF-8\" ",
                "application/json; profile=\"https://example.test/a;b\"; CHARSET=utf-8")) {
            HttpHeaders headers = new HttpHeaders(new HttpHeader("content-type", contentType));
            assertJsonEquals("{\"token\":\"[REDACTED]\",\"ok\":true}", sanitizer.body(source, headers));
        }
    }

    @Test public void absentRepeatedUnsupportedAndMalformedMediaTypesNeverExposeTheBody() {
        byte[] source = "{\"password\":\"private\"}".getBytes(StandardCharsets.UTF_8);
        assertEquals("[REDACTED]", sanitizer.body(source, null));
        assertEquals("[REDACTED]", sanitizer.body(source, new HttpHeaders()));
        assertEquals("[REDACTED]", sanitizer.body(source,
                new HttpHeaders(new HttpHeader("Content-Type", "application/json", "application/json"))));
        for (String contentType : List.of("", "text/plain", "text/json", "application/octet-stream",
                "multipart/form-data; boundary=x", "application/*+json", "application/+json",
                "application/json, text/plain", "application/json extra", "application/json\n")) {
            assertEquals(contentType, "[REDACTED]", sanitizer.body(source, headers(contentType)));
        }
    }

    @Test public void declaredCharsetsDecodeJsonBeforeMasking() throws Exception {
        String source = "{\"label\":\"café\",\"password\":\"private\"}";
        for (String charset : List.of("UTF-8", "UTF-16", "UTF-16LE", "UTF-16BE", "ISO-8859-1")) {
            byte[] bytes = source.getBytes(Charset.forName(charset));
            assertJsonEquals("{\"label\":\"café\",\"password\":\"[REDACTED]\"}",
                    sanitizer.body(bytes, headers("application/json; charset=\"" + charset + "\"")));
        }
        assertJsonEquals("{\"ok\":true}", sanitizer.body("{\"ok\":true}".getBytes(StandardCharsets.US_ASCII),
                headers("application/json; charset=US-ASCII")));
    }

    @Test public void leadingBomIsAcceptedWithoutRemovingBomInsideAJsonString() throws Exception {
        String source = "\uFEFF{\"value\":\"\uFEFFinside\",\"token\":\"private\"}";
        String expected = "{\"value\":\"\uFEFFinside\",\"token\":\"[REDACTED]\"}";
        assertJsonEquals(expected, sanitizer.body(source.getBytes(StandardCharsets.UTF_8), jsonHeaders));
        for (String charset : List.of("UTF-16LE", "UTF-16BE")) {
            assertJsonEquals(expected, sanitizer.body(source.getBytes(Charset.forName(charset)),
                    headers("application/json; charset=" + charset)));
        }
    }

    @Test public void invalidCharsetDeclarationsAndParametersUseSafeFallback() {
        byte[] source = "{\"password\":\"private\"}".getBytes(StandardCharsets.UTF_8);
        for (String contentType : List.of("application/json; charset=does-not-exist", "application/json; charset=\"\"",
                "application/json; charset=UTF-8; CHARSET=UTF-8", "application/json; charset=\"UTF-8",
                "application/json; charset=UTF-8;", "application/json; charset", "application/json; =UTF-8",
                "application/json; charset=\"UTF-8\" trailing")) {
            assertEquals(contentType, "[REDACTED]", sanitizer.body(source, headers(contentType)));
        }
    }

    @Test public void invalidEncodedBytesDoNotFallBackToRawOrReplacementText() {
        for (byte[] source : List.of(new byte[]{'"', (byte) 0xc3, 0x28, '"'}, new byte[]{(byte) 0xff},
                new byte[]{'"', (byte) 0xed, (byte) 0xa0, (byte) 0x80, '"'})) {
            assertEquals("[REDACTED]", sanitizer.body(source, jsonHeaders));
        }
        assertEquals("[REDACTED]", sanitizer.body(new byte[]{0x7b}, headers("application/json; charset=UTF-16LE")));
        assertEquals("[REDACTED]", sanitizer.body(new byte[]{'"', (byte) 0xff, '"'}, headers("application/json; charset=US-ASCII")));
        assertEquals("[REDACTED]", sanitizer.body("{}".getBytes(StandardCharsets.UTF_16), jsonHeaders));
    }

    @Test public void inputByteLimitAcceptsTheBoundaryAndRejectsLargerValidJson() throws Exception {
        String ascii = "\"" + "x".repeat(1024 * 1024 - 2) + "\"";
        String unicode = "\"" + "ж".repeat((1024 * 1024 - 2) / 2) + "\"";
        for (String source : List.of(ascii, unicode)) {
            byte[] bytes = source.getBytes(StandardCharsets.UTF_8);
            assertEquals(1024 * 1024, bytes.length);
            assertJsonEquals(source, sanitizer.body(bytes, jsonHeaders));
        }
        assertEquals("[REDACTED]", body(ascii.substring(0, ascii.length() - 1) + "x\""));
        assertEquals("[REDACTED]", body(unicode.substring(0, unicode.length() - 1) + "ж\""));
        assertEquals("[REDACTED]", body("{\"password\":\"" + "x".repeat(1024 * 1024) + "\"}"));
    }

    @Test public void outputByteLimitIsAppliedAfterTranscodingToUtf8() throws Exception {
        HttpHeaders headers = headers("application/json; charset=ISO-8859-1");
        String boundary = "\"" + "é".repeat((1024 * 1024 - 2) / 2) + "\"";
        byte[] source = boundary.getBytes(StandardCharsets.ISO_8859_1);
        assertTrue(source.length < 1024 * 1024);
        assertEquals(1024 * 1024, boundary.getBytes(StandardCharsets.UTF_8).length);
        assertJsonEquals(boundary, sanitizer.body(source, headers));
        byte[] tooLargeOutput = (boundary.substring(0, boundary.length() - 1) + "é\"").getBytes(StandardCharsets.ISO_8859_1);
        assertTrue(tooLargeOutput.length < 1024 * 1024);
        assertEquals("[REDACTED]", sanitizer.body(tooLargeOutput, headers));
    }

    @Test public void depthLimitIncludesRootContainersAndScalarLeaves() throws Exception {
        // 63 arrays plus their scalar leaf reach depth 64.
        String arrays = nestedArrays(63);
        assertJsonEquals(arrays, body(arrays));
        assertEquals("[REDACTED]", body(nestedArrays(64)));
        String objects = "{\"value\":".repeat(63) + "0" + "}".repeat(63);
        assertJsonEquals(objects, body(objects));
        assertEquals("[REDACTED]", body("{\"value\":" + objects + "}"));
    }

    @Test public void depthIsValidatedEvenInsideAFieldThatWillBeHidden() throws Exception {
        assertJsonEquals("{\"password\":\"[REDACTED]\"}", body("{\"password\":" + nestedArrays(62) + "}"));
        assertEquals("[REDACTED]", body("{\"password\":" + nestedArrays(63) + "}"));
    }

    @Test public void nodeLimitCountsContainersAndAggregatesSiblingBranches() throws Exception {
        // One array and 9999 scalar values are exactly 10000 nodes.
        String array = zeroArray(9999);
        assertJsonEquals(array, body(array));
        assertEquals("[REDACTED]", body(zeroArray(10000)));
        // Root object, two arrays and 4998 + 4999 leaves are also 10000 nodes.
        String branches = "{\"left\":" + zeroArray(4998) + ",\"right\":" + zeroArray(4999) + "}";
        assertJsonEquals(branches, body(branches));
        assertEquals("[REDACTED]", body("{\"left\":" + zeroArray(4999) + ",\"right\":" + zeroArray(4999) + "}"));
    }

    @Test public void hiddenSubtreesStillCountTowardsTheNodeLimit() throws Exception {
        assertJsonEquals("{\"password\":\"[REDACTED]\"}", body("{\"password\":" + zeroArray(9998) + "}"));
        assertEquals("[REDACTED]", body("{\"password\":" + zeroArray(9999) + "}"));
    }

    @Test public void successfulAndFailedReadsLeaveBytesAndHeadersUnchanged() {
        HttpHeaders headers = new HttpHeaders(new HttpHeader("Content-Type", "application/json; charset=UTF-8"),
                new HttpHeader("Authorization", "private"));
        List<HttpHeader> snapshot = new ArrayList<>(headers.all());
        for (byte[] source : List.of("\uFEFF{\"password\":\"private\",\"value\":1}".getBytes(StandardCharsets.UTF_8),
                new byte[]{(byte) 0xff})) {
            byte[] original = source.clone();
            String first = sanitizer.body(source, headers);
            assertEquals(first, sanitizer.body(source, headers));
            assertArrayEquals(original, source);
            assertEquals(snapshot, new ArrayList<>(headers.all()));
        }
        assertEquals("private", headers.getHeader("Authorization").firstValue());
    }

    @Test public void strictParsingDoesNotChangeTheSharedWireMockMapper() throws Exception {
        ObjectMapper shared = Json.getObjectMapper();
        var deserialization = shared.getDeserializationConfig();
        var serialization = shared.getSerializationConfig();
        int parserFeatures = shared.getFactory().getParserFeatures();
        int generatorFeatures = shared.getFactory().getGeneratorFeatures();
        assertJsonEquals("{\"token\":\"[REDACTED]\",\"ok\":true}", body("{\"token\":null,\"ok\":true}"));
        for (String source : List.of("/* comment */ {}", "{'x':1}", "{} {}", "{\"x\":1,\"x\":2}")) {
            assertEquals("[REDACTED]", body(source));
        }
        assertSame(shared, Json.getObjectMapper());
        assertSame(deserialization, shared.getDeserializationConfig());
        assertSame(serialization, shared.getSerializationConfig());
        assertEquals(parserFeatures, shared.getFactory().getParserFeatures());
        assertEquals(generatorFeatures, shared.getFactory().getGeneratorFeatures());
    }
}
