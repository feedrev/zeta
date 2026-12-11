package local.zeta.api.catalog;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.admin.AdminTask;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import local.zeta.api.common.CatalogAddresses;
import local.zeta.api.common.CatalogRequestBody;
import local.zeta.api.common.CatalogRequests;
import local.zeta.api.common.CatalogResponses;
import local.zeta.api.common.InvalidRequestException;
import local.zeta.runtime.ScenarioException;
import local.zeta.wiremock.ZetaExtension;
import local.zeta.workspace.WorkspaceException;

import java.util.Map;
import java.util.function.Function;

public final class CatalogRuntimeRoutes {
    private final ZetaExtension extension;

    public CatalogRuntimeRoutes(ZetaExtension extension) {
        this.extension = extension;
    }

    public void register(Router router) {
        router.add(RequestMethod.GET, "/zeta/api/runtime", CatalogReadRoutes.get(this::state)::execute);
        router.add(RequestMethod.POST, "/zeta/api/runtime/activate", command(request ->
                extension.activateCatalogScenario(
                        CatalogAddresses.scenario(CatalogRequests.json(request, "project", "scenario"))))::execute);
        router.add(RequestMethod.POST, "/zeta/api/runtime/stop", command(request -> {
            CatalogRequestBody.requireEmpty(request);
            return extension.stopScenario();
        })::execute);
    }

    private ResponseDefinition state(Request request) {
        ObjectNode query = CatalogRequests.query(request, "includeMappings");
        String flag = query.path("includeMappings").asText("false");
        if (!"true".equals(flag) && !"false".equals(flag)) {
            throw new InvalidRequestException("includeMappings must be true or false");
        }
        return CatalogResponses.runtimeState(extension.scenarioState(), "true".equals(flag));
    }

    private static AdminTask command(Function<Request, Map<String, Object>> operation) {
        return (admin, event, params) -> {
            try {
                Request request = event.getRequest();
                CatalogRequests.query(request);
                return CatalogResponses.runtimeState(operation.apply(request), false);
            } catch (ScenarioException failure) {
                return CatalogResponses.operationFailure(failure);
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
