package local.zeta.api.common;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import local.zeta.runtime.InvalidJournalInputException;
import local.zeta.runtime.ScenarioException;
import local.zeta.runtime.ScenarioFailurePhase;
import local.zeta.wiremock.mapping.MappingException;
import local.zeta.workspace.WorkspaceException;

import java.util.Map;

public final class CatalogResponses {
    private CatalogResponses() {}

    public static ResponseDefinition json(ObjectNode body, int status) {
        return ApiResponses.jsonResponseBuilder(body.toString(), status)
                .withHeader("Cache-Control", "no-store")
                .build();
    }

    public static ResponseDefinition runtimeState(Map<String, Object> state, boolean includeMappings) {
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        response.set("state", CatalogResultJson.state(state, includeMappings));
        return json(response, 200);
    }

    public static ResponseDefinition fileOperation(Map<String, Object> result, int status, boolean deletion) {
        @SuppressWarnings("unchecked")
        Map<String, Object> state = (Map<String, Object>) result.get("state");
        return json(CatalogResultJson.operation(result, state, deletion), status);
    }

    public static ResponseDefinition operationFailure(ScenarioException failure) {
        return operationFailure(failure, 200, false);
    }

    public static ResponseDefinition operationFailure(ScenarioException failure, int successStatus, boolean deletion) {
        Map<String, Object> result = failure.getFileResult();
        ObjectNode response = CatalogResultJson.operation(result, failure.getState(), deletion);
        boolean confirmed = Boolean.TRUE.equals(result.get("saved")) || Boolean.TRUE.equals(result.get("changed"));
        if (confirmed && failure.getPhase() == ScenarioFailurePhase.FILE
                && result.get("fileWarning") == failure.getCause() && failure.getCause() != null) {
            return json(response, successStatus);
        }
        CatalogError error = CatalogError.scenario(failure, result, confirmed);
        if (error.status() == 500) logFailure(failure);
        response.set("error", error.json());
        return json(response, error.status());
    }

    public static ResponseDefinition requestFailure(InvalidRequestException failure) {
        return error(new CatalogError(failure.getStatus(), failure.getCode(), failure.getMessage()));
    }

    public static ResponseDefinition requestFailure(InvalidJournalInputException failure) {
        return error(new CatalogError(400, "INVALID_REQUEST", failure.getMessage()));
    }

    public static ResponseDefinition journalNotFound() {
        return error(new CatalogError(404, "NOT_FOUND", "Request no longer exists in the journal."));
    }

    public static ResponseDefinition journalClearFailure(RuntimeException failure) {
        logFailure(failure);
        CatalogError error = new CatalogError(500, "JOURNAL_CLEAR_FAILED", "Unable to clear the request journal.");
        error.json().put("phase", "journal");
        return error(error);
    }

    public static ResponseDefinition workspaceFailure(WorkspaceException failure) {
        CatalogError error = CatalogError.workspace(failure, false);
        if (error.status() == 500) logFailure(failure);
        return error(error);
    }

    public static ResponseDefinition mappingFailure(MappingException failure) {
        return error(CatalogError.mapping(failure));
    }

    // Exception messages can contain submitted data. Keep the exception type and stack frames only.
    private static void logFailure(RuntimeException failure) {
        StringBuilder diagnostic = new StringBuilder("Catalog API failure: ").append(failure.getClass().getName());
        Throwable cause = failure.getCause();
        if (cause != null) diagnostic.append(" caused by ").append(cause.getClass().getName());
        for (StackTraceElement frame : (cause == null ? failure : cause).getStackTrace()) {
            diagnostic.append("\n\tat ").append(frame);
        }
        System.err.println(diagnostic);
    }

    public static ResponseDefinition internalFailure(RuntimeException failure) {
        logFailure(failure);
        return error(new CatalogError(500, "INTERNAL_ERROR", "Unable to process the Catalog request."));
    }

    static ResponseDefinition error(CatalogError error) {
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        response.set("error", error.json());
        return json(response, error.status());
    }
}
