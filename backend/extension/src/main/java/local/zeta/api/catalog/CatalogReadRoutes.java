package local.zeta.api.catalog;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import local.zeta.api.ApiRequests;
import local.zeta.api.ApiResponses;
import local.zeta.api.ApiTasks;
import local.zeta.api.CatalogAddresses;
import local.zeta.catalog.Catalog;
import local.zeta.catalog.address.ScenarioAddress;

import java.nio.charset.StandardCharsets;

public final class CatalogReadRoutes {
    private final Catalog catalog;

    public CatalogReadRoutes(Catalog catalog) {
        this.catalog = catalog;
    }

    public void register(Router router) {
        router.add(RequestMethod.GET, "/zeta/api/projects", ApiTasks.get(this::projects)::execute);
        router.add(RequestMethod.GET, "/zeta/api/scenarios/tree", ApiTasks.get(request ->
                CatalogTrees.scenarios(catalog, CatalogAddresses.scenarioTreeGroup(request)))::execute);
        router.add(RequestMethod.GET, "/zeta/api/stubs", ApiTasks.get(this::stubs)::execute);
        router.add(RequestMethod.GET, "/zeta/api/stubs/mapping", ApiTasks.get(this::mapping)::execute);
        router.add(RequestMethod.GET, "/zeta/api/stubs/body", ApiTasks.get(this::body)::execute);
    }

    private ResponseDefinition projects(Request request) {
        ApiRequests.query(request);
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        ArrayNode projects = response.putArray("projects");
        catalog.listProjects().forEach(project -> projects.add(CatalogAddresses.json(project)));
        return ApiResponses.json(response, 200);
    }

    private ResponseDefinition stubs(Request request) {
        ScenarioAddress scenario = CatalogAddresses.scenario(ApiRequests.query(request, "project", "scenario"));
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        ArrayNode stubs = response.putArray("stubs");
        catalog.listStubs(scenario).forEach(stub -> stubs.add(CatalogAddresses.json(stub)));
        return ApiResponses.json(response, 200);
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
