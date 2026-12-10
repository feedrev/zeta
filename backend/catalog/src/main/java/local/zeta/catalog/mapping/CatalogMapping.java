package local.zeta.catalog.mapping;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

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
        mapping.putObject("request");
        mapping.putObject("response").put("status", 200).put("bodyFileName", bodyFileName);
        return mapping.toPrettyString() + "\n";
    }

    public static void validate(String text, String expectedBodyFileName) {
        JsonNode mapping;
        try {
            // Validate the JSON after a UTF-8 BOM without changing the saved text.
            mapping = JSON.readTree(text.startsWith("\uFEFF") ? text.substring(1) : text);
        } catch (JsonProcessingException failure) {
            throw invalidMapping("Expected one syntactically valid JSON object");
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
            throw invalidMapping("response.bodyFileName must be " + expectedBodyFileName);
        }
    }

    private static WorkspaceException invalidMapping(String message) {
        return new WorkspaceException(WorkspaceErrorCode.INVALID_MAPPING, message);
    }
}
