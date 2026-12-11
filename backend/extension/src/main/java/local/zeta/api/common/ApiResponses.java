package local.zeta.api.common;

import local.zeta.runtime.ScenarioException;
import local.zeta.wiremock.mapping.MappingException;
import local.zeta.workspace.WorkspaceException;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.common.Json;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

public final class ApiResponses {
    private ApiResponses() {}

    static ResponseDefinition error(int status, String code, String message) {
        return ResponseDefinitionBuilder.jsonResponse(
                Map.of("error", Map.of("code", code, "message", message)), status);
    }

    static ResponseDefinition jsonResponse(String json, int status) {
        return jsonResponseBuilder(json, status).build();
    }

    static ResponseDefinitionBuilder jsonResponseBuilder(String json, int status) {
        return new ResponseDefinitionBuilder()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody(json);
    }

    /**
     * Renders a scenario-service failure payload. The payload already carries
     * the {@code error} entry; only {@code state} is re-serialized manually to
     * keep the explicit {@code activeScenario:null} that the WireMock NON_NULL
     * mapper would drop.
     */
    static ResponseDefinition operationError(Map<String, Object> payload, int status) {
        Map<String, Object> result = new LinkedHashMap<>(payload);
        @SuppressWarnings("unchecked")
        Map<String, Object> state = (Map<String, Object>) result.remove("state");
        String json = Json.write(result);
        return jsonResponse(
                json.substring(0, json.lastIndexOf('}'))
                        + ",\"state\":" + lifecycleJson(state) + "}",
                status);
    }

    public static ResponseDefinition scenarioFailure(ScenarioException error) {
        int status = scenarioStatus(error);
        if (status == 500) error.printStackTrace(System.err);
        Map<String, Object> payload = new LinkedHashMap<>(error.getFileResult());
        WorkspaceException fileFailure = error.getFileFailure();
        String code = fileFailure == null ? error.getCode().name() : fileFailure.getProblem().name();
        payload.put("error", Map.of("code", code, "message", error.getMessage()));
        payload.put("state", error.getState());
        return operationError(payload, status);
    }

    private static int scenarioStatus(ScenarioException error) {
        WorkspaceException fileFailure = error.getFileFailure();
        if (fileFailure != null) return workspaceStatus(fileFailure);
        switch (error.getCode()) {
            case MAPPING_ID_CHANGE:
            case MAPPING_ID_CONFLICT:
                return 409;
            case INVALID_MAPPING:
                return 422;
            default:
                return 500;
        }
    }

    public static ResponseDefinition workspaceFailure(WorkspaceException failure) {
        int status = workspaceStatus(failure);
        if (status == 500) failure.printStackTrace(System.err);
        return error(status, failure.getProblem().name(), failure.getMessage());
    }

    public static ResponseDefinition mappingFailure(MappingException failure) {
        return error(422, "INVALID_MAPPING", failure.getMessage());
    }

    public static ResponseDefinition requestOriginDenied() {
        return CatalogResponses.error(new CatalogError(403, "REQUEST_ORIGIN_DENIED", "Request origin is not permitted"));
    }

    public static ResponseDefinition invalidRequest(String message) {
        return error(400, "INVALID_REQUEST", message);
    }

    public static ResponseDefinition notFound(String message) {
        return error(404, "NOT_FOUND", message);
    }

    public static ResponseDefinition internalFailure(RuntimeException failure) {
        failure.printStackTrace(System.err);
        return error(500, "INTERNAL_ERROR",
                "Unable to process the workspace request");
    }

    static int workspaceStatus(WorkspaceException failure) {
        switch (failure.getProblem()) {
            case FORBIDDEN_PATH:
            case ACCESS_DENIED:
                return 403;
            case NOT_FOUND:
                return 404;
            case ALREADY_EXISTS:
                return 409;
            case SCENARIO_LIMIT_EXCEEDED:
                return 422;
            case FILE_TOO_LARGE:
                return 413;
            case UNSUPPORTED_TEXT:
                return 415;
            case IO_ERROR:
                return 500;
            default:
                return 400;
        }
    }

    /**
     * Serializes a lifecycle/state map entry by entry. WireMock's NON_NULL mapper
     * drops null map entries; per-value {@link Json#write(Object)} retains the
     * contract's explicit {@code activeScenario:null}.
     */
    static String lifecycleJson(Map<String, Object> state) {
        StringJoiner fields = new StringJoiner(",", "{", "}");
        state.forEach((key, value) ->
                fields.add(Json.write(key) + ":" + Json.write(value)));
        return fields.toString();
    }

    public static ResponseDefinition lifecycleResponse(Map<String, Object> state) {
        return jsonResponse(lifecycleJson(state), 200);
    }

}