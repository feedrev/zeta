package local.zeta.api.files.request;

import local.zeta.api.common.InvalidRequestException;

import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.common.JsonException;
import com.github.tomakehurst.wiremock.http.Request;

import java.io.IOException;
import java.util.Map;

public final class SaveFileRequest {
    private final String path;
    private final String content;

    SaveFileRequest(String path, String content) {
        this.path = path;
        this.content = content;
    }

    public static SaveFileRequest from(Request request) {
        if (request.queryParameter("scope").isPresent() || request.queryParameter("path").isPresent()) {
            throw new InvalidRequestException("Provide path and content in the JSON request body");
        }
        if (request.getBody() == null || request.getBody().length == 0) {
            throw new InvalidRequestException("Expected a JSON object with string path and content fields");
        }


        Map<?, ?> body;
        try {
            body = Json.read(request.getBody(), Map.class);
        } catch (IOException | JsonException failure) {
            throw new InvalidRequestException("Expected a JSON object with string path and content fields");
        }
        if (body == null || body.size() != 2 || !(body.get("path") instanceof String) || !(body.get("content") instanceof String)) {
            throw new InvalidRequestException("Expected a JSON object with string path and content fields");
        }

        return new SaveFileRequest((String) body.get("path"), (String) body.get("content"));
    }

    public String getPath() {
        return path;
    }

    public String getContent() {
        return content;
    }
}
