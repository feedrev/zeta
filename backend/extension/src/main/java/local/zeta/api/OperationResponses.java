package local.zeta.api;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import local.zeta.runtime.ScenarioException;
import local.zeta.workspace.WorkspaceException;

import java.util.Map;

public final class OperationResponses {
    private OperationResponses() {}

    public static ResponseDefinition runtimeState(Map<String, Object> state, boolean includeMappings) {
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        response.set("state", CatalogResultJson.state(state, includeMappings));
        return ApiResponses.json(response, 200);
    }

    static ResponseDefinition fileOperation(Map<String, Object> result, int status, boolean deletion) {
        @SuppressWarnings("unchecked")
        Map<String, Object> state = (Map<String, Object>) result.get("state");
        return ApiResponses.json(CatalogResultJson.operation(result, state, deletion), status);
    }

    public static ResponseDefinition operationFailure(ScenarioException failure) {
        return operationFailure(failure, false);
    }

    static ResponseDefinition operationFailure(ScenarioException failure, boolean deletion) {
        Map<String, Object> result = failure.getFileResult();
        ObjectNode response = CatalogResultJson.operation(result, failure.getState(), deletion);
        CatalogError error = CatalogError.scenario(failure, result);
        if (error.status() == 500) ApiResponses.logFailure(failure);
        response.set("error", error.json());
        return ApiResponses.json(response, error.status());
    }

    public static ResponseDefinition workspaceFailure(WorkspaceException failure) {
        CatalogError error = CatalogError.workspace(failure, false);
        if (error.status() == 500) ApiResponses.logFailure(failure);
        return ApiResponses.error(error);
    }
}
