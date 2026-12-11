package local.zeta.api.common;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import local.zeta.catalog.ProjectAddress;
import local.zeta.catalog.ScenarioAddress;
import local.zeta.catalog.ScenarioGroupAddress;
import local.zeta.catalog.StubAddress;
import local.zeta.catalog.StubGroupAddress;

import java.util.Map;
import java.util.UUID;

/** Projects the known internal result fields without exposing Java diagnostics or native keys. */
final class CatalogResultJson {
    private CatalogResultJson() {}

    static ObjectNode operation(Map<String, Object> result, Map<String, Object> state, boolean deletion) {
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        response.set("state", state(state, false));
        if (result.containsKey("saved")) {
            response.set("address", CatalogAddresses.json((StubAddress) result.get("address")));
            response.put("saved", (Boolean) result.get("saved"));
            response.put("runtimeUpdateRequired", Boolean.TRUE.equals(result.get("runtimeUpdateRequired")));
            response.put("applied", Boolean.TRUE.equals(result.get("applied")));
            addWarnings(response, result);
        } else if (result.containsKey("changed")) {
            Boolean changed = (Boolean) result.get("changed");
            response.put("changed", changed);
            writeAddress(response, !deletion && Boolean.TRUE.equals(changed) ? result.get("address") : null);
            response.put("stopRequired", Boolean.TRUE.equals(result.get("stopRequired")));
            response.put("stopped", Boolean.TRUE.equals(result.get("stopped")));
            response.put("reactivationRequired", Boolean.TRUE.equals(result.get("reactivationRequired")));
            response.put("reactivated", Boolean.TRUE.equals(result.get("reactivated")));
            response.put("manualRecoveryRequired", Boolean.TRUE.equals(result.get("manualRecoveryRequired")));
            addWarnings(response, result);
        }
        return response;
    }

    static ObjectNode state(Map<String, Object> state, boolean includeMappings) {
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        ScenarioAddress active = (ScenarioAddress) state.get("activeScenario");
        if (active == null) response.putNull("activeScenario");
        else response.set("activeScenario", CatalogAddresses.json(active));
        response.put("cleanupRequired", Boolean.TRUE.equals(state.get("cleanupRequired")));
        if (includeMappings) {
            ArrayNode mappings = response.putArray("installedMappings");
            Map<?, ?> installed = (Map<?, ?>) state.get("installedMappings");
            installed.forEach((address, id) -> {
                ObjectNode entry = mappings.addObject();
                entry.set("address", CatalogAddresses.json((StubAddress) address));
                entry.put("id", ((UUID) id).toString());
            });
        }
        return response;
    }

    private static void writeAddress(ObjectNode response, Object address) {
        if (address == null) response.putNull("address");
        else if (address instanceof ProjectAddress) response.set("address", CatalogAddresses.json((ProjectAddress) address));
        else if (address instanceof ScenarioAddress) response.set("address", CatalogAddresses.json((ScenarioAddress) address));
        else if (address instanceof ScenarioGroupAddress) response.set("address", CatalogAddresses.json((ScenarioGroupAddress) address));
        else if (address instanceof StubAddress) response.set("address", CatalogAddresses.json((StubAddress) address));
        else if (address instanceof StubGroupAddress) response.set("address", CatalogAddresses.json((StubGroupAddress) address));
        else throw new IllegalArgumentException("Unexpected Catalog result address type");
    }

    private static void addWarnings(ObjectNode response, Map<String, Object> result) {
        ArrayNode warnings = response.putArray("warnings");
        if (result.get("fileWarning") != null) {
            warnings.addObject()
                    .put("code", "FILE_PUBLICATION_WARNING")
                    .put("phase", "file")
                    .put("message", "The file change was confirmed, but the filesystem reported an additional problem.");
        }
    }
}
