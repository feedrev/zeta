package local.zeta.api.files.routes;

import local.zeta.api.common.ApiResponses;
import local.zeta.api.common.InvalidRequestException;

import local.zeta.workspace.WorkspaceException;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;

import java.net.HttpURLConnection;
import java.util.function.Supplier;

final class FileHttpResponses {
    private FileHttpResponses() {}

    static ResponseDefinition handleFile(Supplier<?> operation) {
        return handleFile(operation, HttpURLConnection.HTTP_OK);
    }

    static ResponseDefinition handleFile(Supplier<?> operation, int status) {
        try {
            Object result = operation.get();

            switch (status) {
                case HttpURLConnection.HTTP_NO_CONTENT:
                    return new ResponseDefinitionBuilder().withStatus(status).build();
                default:
                    return ResponseDefinitionBuilder.jsonResponse(result, status);
            }
        } catch (InvalidRequestException failure) {
            return ApiResponses.invalidRequest(failure.getMessage());
        } catch (WorkspaceException failure) {
            return ApiResponses.workspaceFailure(failure);
        } catch (RuntimeException failure) {
            return ApiResponses.internalFailure(failure);
        }
    }
}
