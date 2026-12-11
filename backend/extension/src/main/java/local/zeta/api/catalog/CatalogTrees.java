package local.zeta.api.catalog;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import local.zeta.api.common.CatalogAddresses;
import local.zeta.api.common.CatalogResponses;
import local.zeta.catalog.Catalog;
import local.zeta.catalog.ProjectAddress;
import local.zeta.catalog.ScenarioAddress;
import local.zeta.catalog.ScenarioGroupAddress;
import local.zeta.catalog.ScenarioTreeEntry;
import local.zeta.catalog.StubAddress;
import local.zeta.catalog.StubGroupAddress;
import local.zeta.catalog.StubTreeEntry;

import java.util.List;

final class CatalogTrees {
    private CatalogTrees() {}

    static ResponseDefinition scenarios(Catalog catalog, ScenarioGroupAddress root) {
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        response.set("root", CatalogAddresses.json(root));
        scenarioNodes(response.putArray("nodes"), root.getProject(), catalog.listScenarioTree(root));
        return CatalogResponses.json(response, 200);
    }

    private static void scenarioNodes(ArrayNode nodes, ProjectAddress project, List<ScenarioTreeEntry> entries) {
        for (ScenarioTreeEntry entry : entries) {
            ObjectNode node = nodes.addObject().put("kind", entry.getKind().name());
            if (entry.getKind() == ScenarioTreeEntry.Kind.GROUP) {
                node.set("address", CatalogAddresses.json(new ScenarioGroupAddress(project, entry.getPath())));
                scenarioNodes(node.putArray("children"), project, entry.getChildren());
            } else {
                node.set("address", CatalogAddresses.json(new ScenarioAddress(project, entry.getPath())));
            }
        }
    }

    static ResponseDefinition stubs(Catalog catalog, StubGroupAddress root) {
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        response.set("root", CatalogAddresses.json(root));
        stubNodes(response.putArray("nodes"), root.getScenario(), catalog.listStubTree(root));
        return CatalogResponses.json(response, 200);
    }

    private static void stubNodes(ArrayNode nodes, ScenarioAddress scenario, List<StubTreeEntry> entries) {
        for (StubTreeEntry entry : entries) {
            ObjectNode node = nodes.addObject().put("kind", entry.getKind().name());
            if (entry.getKind() == StubTreeEntry.Kind.GROUP) {
                node.set("address", CatalogAddresses.json(new StubGroupAddress(scenario, entry.getPath())));
                stubNodes(node.putArray("children"), scenario, entry.getChildren());
            } else {
                node.set("address", CatalogAddresses.json(new StubAddress(scenario, entry.getPath())));
            }
        }
    }
}
