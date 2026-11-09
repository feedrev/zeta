package local.zeta.api.files.request;

import local.zeta.api.common.InvalidRequestException;

import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.common.JsonException;
import com.github.tomakehurst.wiremock.http.Request;

import java.io.IOException;
import java.util.Map;

public final class RenameFileObjectRequest {
    private final String path;
    private final String newName;

    RenameFileObjectRequest(String path, String newName) {
        this.path = path;
        this.newName = newName;
    }

    public static RenameFileObjectRequest from(Request request) {
        if (request.queryParameter("scope").isPresent() || request.queryParameter("path").isPresent()) {
            throw new InvalidRequestException("Provide path and newName in the JSON request body");
        }
        if (request.getBody() == null || request.getBody().length == 0) {
            throw new InvalidRequestException("Expected a JSON object with string path and newName fields");
        }


        Map<?, ?> body;
        try {
            body = Json.read(request.getBody(), Map.class);
        } catch (IOException | JsonException failure) {
            throw new InvalidRequestException("Expected a JSON object with string path and newName fields");
        }
        if (body == null || body.size() != 2 || !(body.get("path") instanceof String) || !(body.get("newName") instanceof String)) {
            throw new InvalidRequestException("Expected a JSON object with string path and newName fields");
        }

        return new RenameFileObjectRequest((String) body.get("path"), (String) body.get("newName"));
    }

    public String getPath() {
        return path;
    }

    public String getNewName() {
        return newName;
    }
}
