package local.zeta.runtime;

import local.zeta.catalog.address.ScenarioAddress;
import local.zeta.catalog.address.StubAddress;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Scenario state, accessed only under the owning ZetaService's monitor.
 */
final class ScenarioState {
    private ScenarioAddress activeCatalogScenario;
    private Map<StubAddress, UUID> installedCatalogMappings = Map.of();
    private boolean cleanupRequired = true;

    Map<String, Object> catalogSnapshot() {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("activeScenario", activeCatalogScenario);
        state.put("installedMappings", installedCatalogMappings);
        state.put("cleanupRequired", requiresRuntimeCleanup());
        return Collections.unmodifiableMap(state);
    }

    boolean hasActiveScenario() {
        return activeCatalogScenario != null;
    }

    boolean isActiveCatalogScenario(ScenarioAddress scenario) {
        return scenario.equals(activeCatalogScenario);
    }

    ScenarioAddress activeCatalogScenario() {
        return activeCatalogScenario;
    }

    Map<UUID, StubAddress> sourcesForJournal() {
        if (!hasActiveScenario() || requiresRuntimeCleanup()) return Map.of();

        Map<UUID, StubAddress> sources = new LinkedHashMap<>();
        installedCatalogMappings.forEach((address, id) -> sources.put(id, address));
        return sources;
    }

    UUID findInstalledCatalogId(StubAddress address) {
        return installedCatalogMappings.get(address);
    }

    boolean isCatalogIdUsedByAnotherStub(StubAddress address, UUID id) {
        return installedCatalogMappings.entrySet().stream()
                .anyMatch(entry -> !entry.getKey().equals(address) && id.equals(entry.getValue()));
    }

    void markCatalogScenarioActive(ScenarioAddress scenario, Map<StubAddress, UUID> mappings) {
        installedCatalogMappings = Collections.unmodifiableMap(new LinkedHashMap<>(mappings));
        activeCatalogScenario = scenario;
    }

    void clearActiveScenario() {
        activeCatalogScenario = null;
        installedCatalogMappings = Map.of();
    }

    boolean requiresRuntimeCleanup() {
        return cleanupRequired;
    }

    void requireRuntimeCleanup() {
        cleanupRequired = true;
    }

    void markRuntimeClean() {
        cleanupRequired = false;
    }
}
