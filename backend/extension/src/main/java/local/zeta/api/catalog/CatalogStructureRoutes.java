package local.zeta.api.catalog;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.admin.AdminTask;
import com.github.tomakehurst.wiremock.admin.Router;
import local.zeta.api.common.CatalogRequestBody;
import local.zeta.api.common.CatalogRequests;
import local.zeta.catalog.ProjectAddress;
import local.zeta.runtime.CatalogStructure;

import java.util.Map;
import java.util.function.Function;

import static com.github.tomakehurst.wiremock.http.RequestMethod.DELETE;
import static com.github.tomakehurst.wiremock.http.RequestMethod.PATCH;
import static com.github.tomakehurst.wiremock.http.RequestMethod.POST;
import static local.zeta.api.common.CatalogAddresses.project;
import static local.zeta.api.common.CatalogAddresses.scenario;
import static local.zeta.api.common.CatalogAddresses.scenarioGroup;
import static local.zeta.api.common.CatalogAddresses.stub;
import static local.zeta.api.common.CatalogAddresses.stubGroup;
import static local.zeta.api.common.CatalogRequests.object;
import static local.zeta.api.common.CatalogRequests.text;

public final class CatalogStructureRoutes {
    private static final String[] CREATE_FIELDS = {"parent", "name"};
    private static final String[] RENAME_FIELDS = {"source", "newName"};
    private static final String[] TRANSFER_FIELDS = {"source", "destinationParent", "name"};

    private final CatalogStructure structure;

    public CatalogStructureRoutes(CatalogStructure structure) {
        this.structure = structure;
    }

    public void register(Router router) {
        registerProjects(router);
        registerScenarios(router);
        registerStubs(router);
    }

    private void registerProjects(Router router) {
        router.add(POST, "/zeta/api/projects", json(201, body -> structure.createProject(project(body)),
                "project")::execute);
        router.add(PATCH, "/zeta/api/projects", json(200, body -> structure.renameProject(
                project(object(body, "source")), new ProjectAddress(text(body, "newName"))), RENAME_FIELDS)::execute);
        router.add(DELETE, "/zeta/api/projects", delete(query -> structure.deleteProject(project(query)),
                "project")::execute);
    }

    private void registerScenarios(Router router) {
        router.add(POST, "/zeta/api/scenarios", json(201, body -> structure.createScenario(
                scenarioGroup(object(body, "parent")), text(body, "name")), CREATE_FIELDS)::execute);
        router.add(PATCH, "/zeta/api/scenarios", json(200, body -> structure.renameScenario(
                scenario(object(body, "source")), text(body, "newName")), RENAME_FIELDS)::execute);
        router.add(POST, "/zeta/api/scenarios/move", json(200, body -> structure.moveScenario(
                scenario(object(body, "source")), scenarioGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS)::execute);
        router.add(POST, "/zeta/api/scenarios/copy", json(201, body -> structure.copyScenario(
                scenario(object(body, "source")), scenarioGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS)::execute);
        router.add(DELETE, "/zeta/api/scenarios", delete(query -> structure.deleteScenario(scenario(query)),
                "project", "scenario")::execute);

        router.add(POST, "/zeta/api/scenario-groups", json(201, body -> structure.createScenarioGroup(
                scenarioGroup(object(body, "parent")), text(body, "name")), CREATE_FIELDS)::execute);
        router.add(PATCH, "/zeta/api/scenario-groups", json(200, body -> structure.renameScenarioGroup(
                scenarioGroup(object(body, "source")), text(body, "newName")), RENAME_FIELDS)::execute);
        router.add(POST, "/zeta/api/scenario-groups/move", json(200, body -> structure.moveScenarioGroup(
                scenarioGroup(object(body, "source")), scenarioGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS)::execute);
        router.add(POST, "/zeta/api/scenario-groups/copy", json(201, body -> structure.copyScenarioGroup(
                scenarioGroup(object(body, "source")), scenarioGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS)::execute);
        router.add(DELETE, "/zeta/api/scenario-groups", delete(query -> structure.deleteScenarioGroup(scenarioGroup(query)),
                "project", "scenarioGroup")::execute);
    }

    private void registerStubs(Router router) {
        router.add(POST, "/zeta/api/stubs", json(201, body -> structure.createStub(
                stubGroup(object(body, "parent")), text(body, "name")), CREATE_FIELDS)::execute);
        router.add(PATCH, "/zeta/api/stubs", json(200, body -> structure.renameStub(
                stub(object(body, "source")), text(body, "newName")), RENAME_FIELDS)::execute);
        router.add(POST, "/zeta/api/stubs/move", json(200, body -> structure.moveStub(
                stub(object(body, "source")), stubGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS)::execute);
        router.add(POST, "/zeta/api/stubs/copy", json(201, body -> structure.copyStub(
                stub(object(body, "source")), stubGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS)::execute);
        router.add(DELETE, "/zeta/api/stubs", delete(query -> structure.deleteStub(stub(query)),
                "project", "scenario", "stub")::execute);

        router.add(POST, "/zeta/api/stub-groups", json(201, body -> structure.createStubGroup(
                stubGroup(object(body, "parent")), text(body, "name")), CREATE_FIELDS)::execute);
        router.add(PATCH, "/zeta/api/stub-groups", json(200, body -> structure.renameStubGroup(
                stubGroup(object(body, "source")), text(body, "newName")), RENAME_FIELDS)::execute);
        router.add(POST, "/zeta/api/stub-groups/move", json(200, body -> structure.moveStubGroup(
                stubGroup(object(body, "source")), stubGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS)::execute);
        router.add(POST, "/zeta/api/stub-groups/copy", json(201, body -> structure.copyStubGroup(
                stubGroup(object(body, "source")), stubGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS)::execute);
        router.add(DELETE, "/zeta/api/stub-groups", delete(query -> structure.deleteStubGroup(stubGroup(query)),
                "project", "scenario", "stubGroup")::execute);
    }

    private static AdminTask json(int status,
                                  Function<ObjectNode, Map<String, Object>> operation, String... fields) {
        return CatalogFileRoutes.operation(status, request -> {
            CatalogRequests.query(request);
            return operation.apply(CatalogRequests.json(request, fields));
        });
    }

    private static AdminTask delete(Function<ObjectNode, Map<String, Object>> operation, String... fields) {
        return CatalogFileRoutes.operation(200, request -> {
            CatalogRequestBody.requireEmpty(request);
            return operation.apply(CatalogRequests.query(request, fields));
        });
    }
}
