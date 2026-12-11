package local.zeta.api.catalog;

import com.github.tomakehurst.wiremock.admin.AdminTask;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import local.zeta.api.common.CatalogResponses;
import local.zeta.api.common.InvalidRequestException;
import local.zeta.runtime.ScenarioException;
import local.zeta.workspace.WorkspaceException;

import java.util.Map;
import java.util.function.Function;

/** Common response and failure handling for Catalog mutations with a file result. */
final class CatalogFileRoutes {
    private CatalogFileRoutes() {}

    static AdminTask operation(int successStatus, Function<Request, Map<String, Object>> operation) {
        return (admin, event, params) -> {
            Request request = event.getRequest();
            boolean deletion = RequestMethod.DELETE.equals(request.getMethod());
            try {
                Map<String, Object> result = operation.apply(request);
                return CatalogResponses.fileOperation(result, successStatus, deletion);
            } catch (ScenarioException failure) {
                return CatalogResponses.operationFailure(failure, successStatus, deletion);
            } catch (InvalidRequestException failure) {
                return CatalogResponses.requestFailure(failure);
            } catch (WorkspaceException failure) {
                return CatalogResponses.workspaceFailure(failure);
            } catch (RuntimeException failure) {
                return CatalogResponses.internalFailure(failure);
            }
        };
    }
}
