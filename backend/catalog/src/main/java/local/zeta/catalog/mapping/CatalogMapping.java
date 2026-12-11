package local.zeta.catalog.mapping;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Objects;
import java.util.UUID;

public final class CatalogMapping {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonReadFeature.values())
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    private CatalogMapping() {}

    public static String initial(String bodyFileName) {
        ObjectNode mapping = JSON.createObjectNode();
        mapping.putObject("request").put("method", "GET").put("urlPath", "/endpoint/url");
        mapping.putObject("response").put("status", 200).put("bodyFileName", bodyFileName);
        return mapping.toPrettyString() + "\n";
    }

    public static void validate(String text, String expectedBodyFileName) {
        managedMapping(text, expectedBodyFileName);
    }

    public static String transfer(String text, String sourceBodyFileName, String targetBodyFileName, boolean copy) {
        ObjectNode mapping = managedMapping(text, sourceBodyFileName);
        boolean pathChanged = !sourceBodyFileName.equals(targetBodyFileName);
        boolean removeIds = copy && (mapping.has("id") || mapping.has("uuid"));
        if (!pathChanged && !removeIds) return text;
        if (pathChanged) ((ObjectNode) mapping.get("response")).put("bodyFileName", targetBodyFileName);
        if (removeIds) {
            mapping.remove("id");
            mapping.remove("uuid");
        }
        String result = mapping.toString();
        // Keep read constraints on the serialized form, including normalized numeric tokens.
        validate(result, targetBodyFileName);
        return result;
    }

    /** Reads explicitly declared UUIDs without assigning an ID to a draft or an absent field. */
    public static UUID declaredId(String text, String bodyFileName) {
        ObjectNode mapping = managedMapping(text, bodyFileName);
        UUID id = readUuid(mapping.get("id"));
        UUID uuid = readUuid(mapping.get("uuid"));
        if (mapping.has("id") && mapping.has("uuid") && !Objects.equals(id, uuid)) {
            throw invalidMapping("Conflicting id and uuid aliases");
        }
        return mapping.has("id") ? id : uuid;
    }

    private static UUID readUuid(JsonNode value) {
        if (value == null || value.isNull()) return null;
        try {
            return JSON.treeToValue(value, UUID.class);
        } catch (JsonProcessingException failure) {
            throw invalidMapping("Expected a valid native mapping UUID");
        }
    }

    private static ObjectNode managedMapping(String text, String expectedBodyFileName) {
        JsonNode mapping;
        try {
            // Validate the JSON after a UTF-8 BOM without changing the saved text.
            mapping = JSON.readTree(text.startsWith("\uFEFF") ? text.substring(1) : text);
        } catch (JsonProcessingException failure) {
            String message = "Expected one syntactically valid JSON object";
            JsonLocation location = failure.getLocation();
            String diagnostic = location != null && location.getLineNr() > 0 && location.getColumnNr() > 0
                    ? message + " at line " + location.getLineNr() + ", column " + location.getColumnNr()
                    : message;
            throw new CatalogMappingException(message, diagnostic, failure);
        }
        if (mapping == null || !mapping.isObject()) {
            throw invalidMapping("Expected one JSON object");
        }
        JsonNode response = mapping.path("response");
        if (!response.isObject()) throw invalidMapping("The mapping must contain a response object");
        if (response.has("body") || response.has("jsonBody") || response.has("base64Body")) {
            throw invalidMapping("Inline response fields are not supported");
        }
        JsonNode bodyFileName = response.path("bodyFileName");
        if (!bodyFileName.isTextual() || !expectedBodyFileName.equals(bodyFileName.textValue())) {
            throw new CatalogMappingException("response.bodyFileName must be " + expectedBodyFileName,
                    "response.bodyFileName must identify the stub's own response body", null);
        }
        return (ObjectNode) mapping;
    }

    private static CatalogMappingException invalidMapping(String message) {
        return new CatalogMappingException(message, message, null);
    }
}
