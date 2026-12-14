package local.zeta.api;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;

public final class ApiResponses {
    private ApiResponses() {}

    public static ResponseDefinition json(ObjectNode body, int status) {
        return new ResponseDefinitionBuilder()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody(body.toString())
                .withHeader("Cache-Control", "no-store")
                .build();
    }

    public static ResponseDefinition requestOriginDenied() {
        return error(403, "REQUEST_ORIGIN_DENIED", "Request origin is not permitted");
    }

    public static ResponseDefinition error(int status, String code, String message) {
        return error(new CatalogError(status, code, message));
    }

    public static ResponseDefinition requestFailure(InvalidRequestException failure) {
        return error(failure.getStatus(), failure.getCode(), failure.getMessage());
    }

    public static ResponseDefinition internalFailure(RuntimeException failure) {
        logFailure(failure);
        return error(500, "INTERNAL_ERROR", "Unable to process the Catalog request.");
    }

    public static ResponseDefinition internalFailure(RuntimeException failure, String code,
                                                     String message, String phase) {
        logFailure(failure);
        CatalogError error = new CatalogError(500, code, message);
        error.json().put("phase", phase);
        return error(error);
    }

    // Exception messages can contain submitted data. Keep the exception type and stack frames only.
    static void logFailure(RuntimeException failure) {
        StringBuilder diagnostic = new StringBuilder("Catalog API failure: ").append(failure.getClass().getName());
        Throwable cause = failure.getCause();
        if (cause != null) diagnostic.append(" caused by ").append(cause.getClass().getName());
        for (StackTraceElement frame : (cause == null ? failure : cause).getStackTrace()) {
            diagnostic.append("\n\tat ").append(frame);
        }
        System.err.println(diagnostic);
    }

    static ResponseDefinition error(CatalogError error) {
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        response.set("error", error.json());
        return json(response, error.status());
    }
}
