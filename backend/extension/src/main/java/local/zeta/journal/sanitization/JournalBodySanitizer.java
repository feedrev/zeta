package local.zeta.journal.sanitization;

import com.github.tomakehurst.wiremock.http.HttpHeader;
import com.github.tomakehurst.wiremock.http.HttpHeaders;
import wiremock.com.fasterxml.jackson.core.JsonParser;
import wiremock.com.fasterxml.jackson.core.JsonProcessingException;
import wiremock.com.fasterxml.jackson.core.json.JsonReadFeature;
import wiremock.com.fasterxml.jackson.databind.DeserializationFeature;
import wiremock.com.fasterxml.jackson.databind.JsonNode;
import wiremock.com.fasterxml.jackson.databind.ObjectMapper;
import wiremock.com.fasterxml.jackson.databind.ObjectReader;
import wiremock.com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import wiremock.com.fasterxml.jackson.databind.json.JsonMapper;
import wiremock.com.fasterxml.jackson.databind.node.ArrayNode;
import wiremock.com.fasterxml.jackson.databind.node.ObjectNode;
import wiremock.com.fasterxml.jackson.databind.node.TextNode;

import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.TransformerException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class JournalBodySanitizer {
    private final JournalXmlSanitizer xmlSanitizer = new JournalXmlSanitizer();
    private final JournalFormSanitizer formSanitizer = new JournalFormSanitizer();
    // Keep JSON parsing independent of WireMock's thread-local mapper settings.
    private final ObjectMapper jsonMapper = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,
                    DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonReadFeature.values())
            .disable(JsonParser.Feature.IGNORE_UNDEFINED)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();
    private final ObjectReader jsonReader = jsonMapper.readerFor(JsonNode.class);
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private static final int MAX_JSON_DEPTH = 64;
    private static final int MAX_JSON_NODES = 10_000;
    private static final String TOKEN = "[-!#$%&'*+.^_\u0060|~0-9A-Za-z]+";
    private static final Pattern MIME_TOKEN = Pattern.compile(TOKEN);
    private static final Pattern PARAMETER = Pattern.compile(
            "\\s*;\\s*(" + TOKEN + ")\\s*=\\s*(" + TOKEN
                    + "|\"(?:[^\"\\\\\\p{Cntrl}]|\\\\[\\x20-\\x7e])*\")\\s*");

    String body(byte[] source, HttpHeaders headers) {
        if (source == null) return null;
        if (source.length == 0) return "";
        if (source.length > MAX_BODY_BYTES) return JournalSanitizationRules.REDACTED;
        try {
            String contentType = contentType(headers);
            int separator = contentType.indexOf(';');
            String mediaType = (separator < 0 ? contentType : contentType.substring(0, separator))
                    .trim().toLowerCase(Locale.ROOT);
            boolean json = applicationType(mediaType, "json");
            boolean xml = "text/xml".equals(mediaType) || applicationType(mediaType, "xml");
            boolean form = "application/x-www-form-urlencoded".equals(mediaType);
            if (!json && !xml && !form) return JournalSanitizationRules.REDACTED;

            Charset charset = charset(contentType);
            String sanitized;
            if (json) {
                sanitized = sanitizeJson(decode(source, charset == null ? StandardCharsets.UTF_8 : charset));
            } else if (form) {
                Charset formCharset = charset == null ? StandardCharsets.UTF_8 : charset;
                sanitized = formSanitizer.sanitize(decode(source, formCharset), formCharset);
            } else {
                InputSource input = charset == null
                        ? new InputSource(new ByteArrayInputStream(source))
                        : new InputSource(new StringReader(decode(source, charset)));
                sanitized = xmlSanitizer.sanitize(input);
            }
            if (sanitized.getBytes(StandardCharsets.UTF_8).length > MAX_BODY_BYTES) {
                return JournalSanitizationRules.REDACTED;
            }
            return sanitized;
        } catch (IOException | ParserConfigurationException | SAXException
                 | TransformerException | RuntimeException failure) {
            // Parser exceptions can contain the original request; do not log or propagate them.
            return JournalSanitizationRules.REDACTED;
        }
    }

    private static String contentType(HttpHeaders headers) {
        if (headers == null) throw new IllegalArgumentException("Content-Type is required");
        HttpHeader header = headers.getHeader("Content-Type");
        if (!header.isPresent() || header.values().size() != 1) {
            throw new IllegalArgumentException("A single Content-Type is required");
        }
        String value = header.firstValue();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c < 0x20 && c != '\t') || c == 0x7f) {
                throw new IllegalArgumentException("Invalid Content-Type");
            }
        }
        return value;
    }

    private static boolean applicationType(String mediaType, String format) {
        if (!mediaType.startsWith("application/")) return false;
        String subtype = mediaType.substring("application/".length());
        return MIME_TOKEN.matcher(subtype).matches() && subtype.indexOf('*') < 0
                && (format.equals(subtype)
                || (subtype.length() > format.length() + 1 && subtype.endsWith("+" + format)));
    }

    private static Charset charset(String contentType) {
        Charset charset = null;
        int separator = contentType.indexOf(';');
        int position = separator < 0 ? contentType.length() : separator;
        Matcher parameters = PARAMETER.matcher(contentType);
        while (position < contentType.length()) {
            parameters.region(position, contentType.length());
            if (!parameters.lookingAt()) throw new IllegalArgumentException("Invalid Content-Type parameter");
            if ("charset".equalsIgnoreCase(parameters.group(1))) {
                if (charset != null) throw new IllegalArgumentException("Ambiguous charset");
                String encoding = parameters.group(2);
                if (encoding.startsWith("\"")) {
                    encoding = encoding.substring(1, encoding.length() - 1).replaceAll("\\\\(.)", "$1");
                }
                charset = Charset.forName(encoding);
            }
            position = parameters.end();
        }
        return charset;
    }

    private static String decode(byte[] source, Charset charset) throws CharacterCodingException {
        String text = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(source)).toString();
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    private String sanitizeJson(String text) throws JsonProcessingException {
        JsonNode tree = jsonReader.readValue(text);
        sanitizeTree(tree, TextNode.valueOf(JournalSanitizationRules.REDACTED), 1);
        // JsonNode serializes explicit nulls and empty containers using Jackson itself.
        return tree.toString();
    }

    private static int sanitizeTree(JsonNode node, JsonNode redacted, int depth) {
        if (depth > MAX_JSON_DEPTH) throw new IllegalArgumentException("JSON depth limit exceeded");
        int nodes = 1;
        if (node instanceof ObjectNode) {
            ObjectNode object = (ObjectNode) node;
            for (Map.Entry<String, JsonNode> field : object.properties()) {
                nodes = countNodes(nodes, sanitizeTree(field.getValue(), redacted, depth + 1));
                if (JournalSanitizationRules.isSensitive(field.getKey())) object.set(field.getKey(), redacted);
            }
        } else if (node instanceof ArrayNode) {
            for (JsonNode child : (ArrayNode) node) {
                nodes = countNodes(nodes, sanitizeTree(child, redacted, depth + 1));
            }
        }
        return nodes;
    }

    private static int countNodes(int count, int additional) {
        int result = count + additional;
        if (result > MAX_JSON_NODES) throw new IllegalArgumentException("JSON complexity limit exceeded");
        return result;
    }
}
