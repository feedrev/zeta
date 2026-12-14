package local.zeta.wiremock.mapping;

import local.zeta.catalog.address.ScenarioAddress;
import local.zeta.catalog.address.StubAddress;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Complete candidate mappings keyed by source address in preparation order. */
public final class PreparedScenario {
    private final ScenarioAddress scenario;
    private final Map<StubAddress, PreparedMapping> mappings;

    PreparedScenario(ScenarioAddress scenario, Map<StubAddress, PreparedMapping> mappings) {
        this.scenario = scenario;
        this.mappings = Collections.unmodifiableMap(new LinkedHashMap<>(mappings));
    }

    public ScenarioAddress getScenario() {
        return scenario;
    }

    public Map<StubAddress, PreparedMapping> getMappings() {
        return mappings;
    }
}
