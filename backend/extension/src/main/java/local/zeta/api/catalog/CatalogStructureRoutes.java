package local.zeta.api.catalog;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import local.zeta.api.common.CatalogRequestBody;
import local.zeta.api.common.CatalogRequests;
import local.zeta.api.common.CatalogResponses;
import local.zeta.api.common.InvalidRequestException;
import local.zeta.catalog.ProjectAddress;
import local.zeta.runtime.CatalogStructure;
import local.zeta.runtime.ScenarioException;
import local.zeta.workspace.WorkspaceException;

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
        json(router, POST, "/projects", 201, body -> structure.createProject(project(body)), "project");
        json(router, PATCH, "/projects", 200, body -> structure.renameProject(
                project(object(body, "source")), new ProjectAddress(text(body, "newName"))), RENAME_FIELDS);
        delete(router, "/projects", query -> structure.deleteProject(project(query)), "project");
    }

    private void registerScenarios(Router router) {
        json(router, POST, "/scenarios", 201, body -> structure.createScenario(
                scenarioGroup(object(body, "parent")), text(body, "name")), CREATE_FIELDS);
        json(router, PATCH, "/scenarios", 200, body -> structure.renameScenario(
                scenario(object(body, "source")), text(body, "newName")), RENAME_FIELDS);
        json(router, POST, "/scenarios/move", 200, body -> structure.moveScenario(
                scenario(object(body, "source")), scenarioGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS);
        json(router, POST, "/scenarios/copy", 201, body -> structure.copyScenario(
                scenario(object(body, "source")), scenarioGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS);
        delete(router, "/scenarios", query -> structure.deleteScenario(scenario(query)), "project", "scenario");

        json(router, POST, "/scenario-groups", 201, body -> structure.createScenarioGroup(
                scenarioGroup(object(body, "parent")), text(body, "name")), CREATE_FIELDS);
        json(router, PATCH, "/scenario-groups", 200, body -> structure.renameScenarioGroup(
                scenarioGroup(object(body, "source")), text(body, "newName")), RENAME_FIELDS);
        json(router, POST, "/scenario-groups/move", 200, body -> structure.moveScenarioGroup(
                scenarioGroup(object(body, "source")), scenarioGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS);
        json(router, POST, "/scenario-groups/copy", 201, body -> structure.copyScenarioGroup(
                scenarioGroup(object(body, "source")), scenarioGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS);
        delete(router, "/scenario-groups", query -> structure.deleteScenarioGroup(scenarioGroup(query)),
                "project", "scenarioGroup");
    }

    private void registerStubs(Router router) {
        json(router, POST, "/stubs", 201, body -> structure.createStub(
                stubGroup(object(body, "parent")), text(body, "name")), CREATE_FIELDS);
        json(router, PATCH, "/stubs", 200, body -> structure.renameStub(
                stub(object(body, "source")), text(body, "newName")), RENAME_FIELDS);
        json(router, POST, "/stubs/move", 200, body -> structure.moveStub(
                stub(object(body, "source")), stubGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS);
        json(router, POST, "/stubs/copy", 201, body -> structure.copyStub(
                stub(object(body, "source")), stubGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS);
        delete(router, "/stubs", query -> structure.deleteStub(stub(query)), "project", "scenario", "stub");

        json(router, POST, "/stub-groups", 201, body -> structure.createStubGroup(
                stubGroup(object(body, "parent")), text(body, "name")), CREATE_FIELDS);
        json(router, PATCH, "/stub-groups", 200, body -> structure.renameStubGroup(
                stubGroup(object(body, "source")), text(body, "newName")), RENAME_FIELDS);
        json(router, POST, "/stub-groups/move", 200, body -> structure.moveStubGroup(
                stubGroup(object(body, "source")), stubGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS);
        json(router, POST, "/stub-groups/copy", 201, body -> structure.copyStubGroup(
                stubGroup(object(body, "source")), stubGroup(object(body, "destinationParent")),
                text(body, "name")), TRANSFER_FIELDS);
        delete(router, "/stub-groups", query -> structure.deleteStubGroup(stubGroup(query)),
                "project", "scenario", "stubGroup");
    }

    private static void json(Router router, RequestMethod method, String path, int status,
                             Function<ObjectNode, Map<String, Object>> operation, String... fields) {
        router.add(method, "/zeta/api" + path, (admin, event, params) ->
                execute(event.getRequest(), status, false, operation, fields));
    }

    private static void delete(Router router, String path, Function<ObjectNode, Map<String, Object>> operation,
                               String... fields) {
        router.add(DELETE, "/zeta/api" + path, (admin, event, params) ->
                execute(event.getRequest(), 200, true, operation, fields));
    }

    private static ResponseDefinition execute(Request request, int status, boolean deletion,
                                              Function<ObjectNode, Map<String, Object>> operation, String[] fields) {
        try {
            ObjectNode input;
            if (deletion) {
                CatalogRequestBody.requireEmpty(request);
                input = CatalogRequests.query(request, fields);
            } else {
                CatalogRequests.query(request);
                input = CatalogRequests.json(request, fields);
            }
            return CatalogResponses.fileOperation(operation.apply(input), status, deletion);
        } catch (ScenarioException failure) {
            return CatalogResponses.operationFailure(failure, status, deletion);
        } catch (InvalidRequestException failure) {
            return CatalogResponses.requestFailure(failure);
        } catch (WorkspaceException failure) {
            return CatalogResponses.workspaceFailure(failure);
        } catch (RuntimeException failure) {
            return CatalogResponses.internalFailure(failure);
        }
    }
}
