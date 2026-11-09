package local.zeta.api.files.request;

import local.zeta.api.common.InvalidRequestException;

import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.common.JsonException;
import com.github.tomakehurst.wiremock.http.Request;

import java.io.IOException;
import java.util.Map;

public final class CreateScenarioObjectRequest {
    private final String path;
    private final String type;

    CreateScenarioObjectRequest(String path, String type) {
        this.path = path;
        this.type = type;
    }

    public static CreateScenarioObjectRequest from(Request request) {
        if (request.queryParameter("scope").isPresent() || request.queryParameter("path").isPresent()) {
            throw new InvalidRequestException("Provide path and type in the JSON request body");
        }
        if (request.getBody() == null || request.getBody().length == 0) {
            throw new InvalidRequestException("Expected a JSON object with string path and type fields");
        }


        Map<?, ?> body;
        try {
            body = Json.read(request.getBody(), Map.class);
        } catch (IOException | JsonException failure) {
            throw new InvalidRequestException("Expected a JSON object with string path and type fields");
        }
        if (body == null || body.size() != 2 || !(body.get("path") instanceof String) || !(body.get("type") instanceof String) || !(body.get("type").equals("file") || body.get("type").equals("directory") || body.get("type").equals("scenario"))) {
            throw new InvalidRequestException("Expected path and type file, directory or scenario");
        }

        return new CreateScenarioObjectRequest((String) body.get("path"), (String) body.get("type"));
    }

    public String getPath() {
        return path;
    }

    public String getType() {
        return type;
    }
}
