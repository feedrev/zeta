package local.zeta.api.common;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.http.Request;
import local.zeta.catalog.address.ProjectAddress;
import local.zeta.catalog.address.ScenarioAddress;
import local.zeta.catalog.address.ScenarioGroupAddress;
import local.zeta.catalog.address.StubAddress;

import static local.zeta.api.common.CatalogRequests.onlyFields;
import static local.zeta.api.common.CatalogRequests.text;

/** Converts the flat HTTP address without duplicating Catalog's name and path validation. */
public final class CatalogAddresses {
    private CatalogAddresses() {}

    public static ProjectAddress project(ObjectNode fields) {
        onlyFields(fields, "project");
        return readProject(fields);
    }

    public static ScenarioAddress scenario(ObjectNode fields) {
        onlyFields(fields, "project", "scenario");
        return readScenario(fields);
    }

    public static ScenarioGroupAddress scenarioGroup(ObjectNode fields) {
        onlyFields(fields, "project", "scenarioGroup");
        return new ScenarioGroupAddress(readProject(fields), text(fields, "scenarioGroup"));
    }

    public static StubAddress stubQuery(Request request) {
        return stub(CatalogRequests.query(request, "project", "scenario", "stub"));
    }

    public static StubAddress stub(ObjectNode fields) {
        onlyFields(fields, "project", "scenario", "stub");
        return new StubAddress(readScenario(fields), text(fields, "stub"));
    }

    public static ScenarioGroupAddress scenarioTreeGroup(Request request) {
        ObjectNode fields = CatalogRequests.query(request, "project", "scenarioGroup");
        return fields.has("scenarioGroup") ? scenarioGroup(fields) : ScenarioGroupAddress.root(readProject(fields));
    }

    private static ProjectAddress readProject(ObjectNode fields) {
        return new ProjectAddress(text(fields, "project"));
    }

    private static ScenarioAddress readScenario(ObjectNode fields) {
        return new ScenarioAddress(readProject(fields), text(fields, "scenario"));
    }

    public static ObjectNode json(ProjectAddress address) {
        return JsonNodeFactory.instance.objectNode().put("project", address.getKey());
    }

    public static ObjectNode json(ScenarioAddress address) {
        return json(address.getProject()).put("scenario", address.getPath());
    }

    public static ObjectNode json(ScenarioGroupAddress address) {
        return json(address.getProject()).put("scenarioGroup", address.getPath());
    }

    public static ObjectNode json(StubAddress address) {
        return json(address.getScenario()).put("stub", address.getName());
    }
}
