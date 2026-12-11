package local.zeta.api.catalog;

import com.github.tomakehurst.wiremock.admin.Router;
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

    static void add(Router router, RequestMethod method, String path, int successStatus,
                    Function<Request, Map<String, Object>> operation) {
        boolean deletion = method == RequestMethod.DELETE;
        router.add(method, "/zeta/api" + path, (admin, event, params) -> {
            try {
                Map<String, Object> result = operation.apply(event.getRequest());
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
        });
    }
}
