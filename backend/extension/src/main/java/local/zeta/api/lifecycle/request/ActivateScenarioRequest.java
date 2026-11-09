package local.zeta.api.lifecycle.request;

import local.zeta.api.common.InvalidRequestException;

import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.http.Request;

import java.util.List;
import java.util.Map;

public final class ActivateScenarioRequest {
    private final String path;

    ActivateScenarioRequest(String path) {
        this.path = path;
    }

    public static ActivateScenarioRequest from(Request request) {
        if (request.queryParameter("path").isPresent() || request.queryParameter("scope").isPresent()) {
            throw new InvalidRequestException("Scenario lifecycle endpoints do not accept path or scope query parameters");
        }

        Map<?, ?> body;
        try {
            List<?> roots = Json.read("[\n" + request.getBodyAsString() + "\n]", List.class);
            if (roots.size() != 1 || !(roots.get(0) instanceof Map))
                throw new IllegalArgumentException("Expected one object");
            body = (Map<?, ?>) roots.get(0);
        } catch (RuntimeException failure) {
            throw new InvalidRequestException("Expected a JSON object with one string path field");
        }

        if (body == null || body.size() != 1 || !(body.get("path") instanceof String)) {
            throw new InvalidRequestException("Expected a JSON object with one string path field");
        }

        return new ActivateScenarioRequest((String) body.get("path"));
    }

    public String getPath() {
        return path;
    }
}
