package local.zeta.api.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.http.Request;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Set;

public final class CatalogRequests {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(JsonReadFeature.values())
            .build();

    private CatalogRequests() {}

    public static ObjectNode json(Request request, String... allowedFields) {
        String text = CatalogRequestBody.json(request);
        JsonNode node;
        try {
            node = JSON.readTree(text.startsWith("\uFEFF") ? text.substring(1) : text);
        } catch (JsonProcessingException failure) {
            throw new InvalidRequestException("Expected one valid JSON object without duplicate fields");
        }
        if (!(node instanceof ObjectNode)) throw new InvalidRequestException("Expected one JSON object");
        ObjectNode result = (ObjectNode) node;
        onlyFields(result, allowedFields);
        return result;
    }

    public static ObjectNode query(Request request, String... allowedFields) {
        String url = request.getUrl();
        int queryStart = url.indexOf('?') + 1;
        ObjectNode fields = JSON.createObjectNode();
        if (queryStart == 0 || queryStart == url.length()) return fields;

        Set<String> allowed = Set.of(allowedFields);
        for (String part : url.substring(queryStart).split("&", -1)) {
            int separator = part.indexOf('=');
            if (separator <= 0) throw new InvalidRequestException("Expected a query parameter in name=value form");
            String name = decodeQuery(part.substring(0, separator));
            if (!allowed.contains(name)) throw new InvalidRequestException("Unexpected query parameter");
            if (fields.has(name)) throw new InvalidRequestException("Query parameter " + name + " must occur only once");
            fields.put(name, decodeQuery(part.substring(separator + 1)));
        }
        return fields;
    }

    private static String decodeQuery(String encoded) {
        if (!StandardCharsets.US_ASCII.newEncoder().canEncode(encoded)) {
            throw new InvalidRequestException("Query parameters must be URL-encoded UTF-8");
        }
        byte[] bytes;
        try {
            // Recover the form-encoded octets first so malformed UTF-8 cannot become replacement characters.
            bytes = URLDecoder.decode(encoded, StandardCharsets.ISO_8859_1).getBytes(StandardCharsets.ISO_8859_1);
        } catch (IllegalArgumentException failure) {
            throw new InvalidRequestException("Invalid query parameter encoding");
        }
        return CatalogRequestBody.utf8(bytes, "Query parameters must be valid UTF-8");
    }

    static void onlyFields(ObjectNode object, String... allowedFields) {
        Set<String> allowed = Set.of(allowedFields);
        object.fieldNames().forEachRemaining(name -> {
            if (!allowed.contains(name)) throw new InvalidRequestException("Unexpected JSON field");
        });
    }

    public static String text(ObjectNode object, String field) {
        JsonNode value = object.path(field);
        if (!value.isTextual() || !StandardCharsets.UTF_8.newEncoder().canEncode(value.textValue())) {
            throw new InvalidRequestException(field + " must be a Unicode string");
        }
        return value.textValue();
    }

    public static ObjectNode object(ObjectNode object, String field) {
        JsonNode value = object.path(field);
        if (!value.isObject()) throw new InvalidRequestException(field + " must be an object");
        return (ObjectNode) value;
    }
}
