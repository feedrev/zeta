package local.zeta.api;

import com.github.tomakehurst.wiremock.admin.AdminTask;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import local.zeta.runtime.ScenarioException;
import local.zeta.workspace.WorkspaceException;

import java.util.Map;
import java.util.function.Function;

public final class ApiTasks {
    private ApiTasks() {}

    public static AdminTask get(Function<Request, ResponseDefinition> read) {
        return (admin, event, params) -> {
            try {
                Request request = event.getRequest();
                ApiRequestBody.requireEmpty(request);
                return read.apply(request);
            } catch (InvalidRequestException failure) {
                return ApiResponses.requestFailure(failure);
            } catch (WorkspaceException failure) {
                return OperationResponses.workspaceFailure(failure);
            } catch (RuntimeException failure) {
                return ApiResponses.internalFailure(failure);
            }
        };
    }

    public static AdminTask operation(int successStatus, Function<Request, Map<String, Object>> operation) {
        return (admin, event, params) -> {
            Request request = event.getRequest();
            boolean deletion = RequestMethod.DELETE.equals(request.getMethod());
            try {
                Map<String, Object> result = operation.apply(request);
                return OperationResponses.fileOperation(result, successStatus, deletion);
            } catch (ScenarioException failure) {
                return OperationResponses.operationFailure(failure, successStatus, deletion);
            } catch (InvalidRequestException failure) {
                return ApiResponses.requestFailure(failure);
            } catch (WorkspaceException failure) {
                return OperationResponses.workspaceFailure(failure);
            } catch (RuntimeException failure) {
                return ApiResponses.internalFailure(failure);
            }
        };
    }
}
