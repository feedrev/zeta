package local.zeta.api.runtime;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.admin.AdminTask;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import local.zeta.api.ApiRequestBody;
import local.zeta.api.ApiRequests;
import local.zeta.api.ApiResponses;
import local.zeta.api.ApiTasks;
import local.zeta.api.CatalogAddresses;
import local.zeta.api.InvalidRequestException;
import local.zeta.api.OperationResponses;
import local.zeta.runtime.ScenarioException;
import local.zeta.runtime.ZetaService;
import local.zeta.workspace.WorkspaceException;

import java.util.Map;
import java.util.function.Function;

public final class RuntimeRoutes {
    private final ZetaService service;

    public RuntimeRoutes(ZetaService service) {
        this.service = service;
    }

    public void register(Router router) {
        router.add(RequestMethod.GET, "/zeta/api/runtime", ApiTasks.get(this::state)::execute);
        router.add(RequestMethod.POST, "/zeta/api/runtime/activate", command(request ->
                service.activateCatalogScenario(
                        CatalogAddresses.scenario(ApiRequests.json(request, "project", "scenario"))))::execute);
        router.add(RequestMethod.POST, "/zeta/api/runtime/stop", command(request -> {
            ApiRequestBody.requireEmpty(request);
            return service.stop();
        })::execute);
    }

    private ResponseDefinition state(Request request) {
        ObjectNode query = ApiRequests.query(request, "includeMappings");
        String flag = query.path("includeMappings").asText("false");
        if (!"true".equals(flag) && !"false".equals(flag)) {
            throw new InvalidRequestException("includeMappings must be true or false");
        }
        return OperationResponses.runtimeState(service.state(), "true".equals(flag));
    }

    private static AdminTask command(Function<Request, Map<String, Object>> operation) {
        return (admin, event, params) -> {
            try {
                Request request = event.getRequest();
                ApiRequests.query(request);
                return OperationResponses.runtimeState(operation.apply(request), false);
            } catch (ScenarioException failure) {
                return OperationResponses.operationFailure(failure);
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
