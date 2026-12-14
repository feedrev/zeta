package local.zeta.api.catalog;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.admin.AdminTask;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import local.zeta.api.common.CatalogAddresses;
import local.zeta.api.common.CatalogRequestBody;
import local.zeta.api.common.CatalogRequests;
import local.zeta.api.common.CatalogResponses;
import local.zeta.api.common.InvalidRequestException;
import local.zeta.catalog.Catalog;
import local.zeta.catalog.address.ScenarioAddress;
import local.zeta.workspace.WorkspaceException;

import java.nio.charset.StandardCharsets;
import java.util.function.Function;

public final class CatalogReadRoutes {
    private final Catalog catalog;

    public CatalogReadRoutes(Catalog catalog) {
        this.catalog = catalog;
    }

    public void register(Router router) {
        router.add(RequestMethod.GET, "/zeta/api/projects", get(this::projects)::execute);
        router.add(RequestMethod.GET, "/zeta/api/scenarios/tree", get(request ->
                CatalogTrees.scenarios(catalog, CatalogAddresses.scenarioTreeGroup(request)))::execute);
        router.add(RequestMethod.GET, "/zeta/api/stubs", get(this::stubs)::execute);
        router.add(RequestMethod.GET, "/zeta/api/stubs/mapping", get(this::mapping)::execute);
        router.add(RequestMethod.GET, "/zeta/api/stubs/body", get(this::body)::execute);
    }

    static AdminTask get(Function<Request, ResponseDefinition> read) {
        return (admin, event, params) -> {
            try {
                Request request = event.getRequest();
                CatalogRequestBody.requireEmpty(request);
                return read.apply(request);
            } catch (InvalidRequestException failure) {
                return CatalogResponses.requestFailure(failure);
            } catch (WorkspaceException failure) {
                return CatalogResponses.workspaceFailure(failure);
            } catch (RuntimeException failure) {
                return CatalogResponses.internalFailure(failure);
            }
        };
    }

    private ResponseDefinition projects(Request request) {
        CatalogRequests.query(request);
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        ArrayNode projects = response.putArray("projects");
        catalog.listProjects().forEach(project -> projects.add(CatalogAddresses.json(project)));
        return CatalogResponses.json(response, 200);
    }

    private ResponseDefinition stubs(Request request) {
        ScenarioAddress scenario = CatalogAddresses.scenario(CatalogRequests.query(request, "project", "scenario"));
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        ArrayNode stubs = response.putArray("stubs");
        catalog.listStubs(scenario).forEach(stub -> stubs.add(CatalogAddresses.json(stub)));
        return CatalogResponses.json(response, 200);
    }

    private ResponseDefinition mapping(Request request) {
        String mapping = catalog.readMapping(CatalogAddresses.stubQuery(request));
        return document("text/plain; charset=utf-8", mapping.getBytes(StandardCharsets.UTF_8));
    }

    private ResponseDefinition body(Request request) {
        return document("application/octet-stream", catalog.readBody(CatalogAddresses.stubQuery(request)));
    }

    private static ResponseDefinition document(String mediaType, byte[] bytes) {
        return new ResponseDefinitionBuilder()
                .withStatus(200)
                .withHeader("Content-Type", mediaType)
                .withHeader("Cache-Control", "no-store")
                .withBody(bytes)
                .build();
    }
}
