package local.zeta.catalog;

import local.zeta.catalog.address.ScenarioAddress;
import local.zeta.catalog.address.StubAddress;

import java.util.List;

/** Immutable scenario description with references to the permanent response files. */
public final class ScenarioBundle {
    private final ScenarioAddress scenario;
    private final List<Stub> stubs;

    ScenarioBundle(ScenarioAddress scenario, List<Stub> stubs) {
        this.scenario = scenario;
        this.stubs = List.copyOf(stubs);
    }

    public ScenarioAddress getScenario() {
        return scenario;
    }

    public List<Stub> getStubs() {
        return stubs;
    }

    public static final class Stub {
        private final StubAddress address;
        private final String mapping;
        private final String bodyFileName;
        private final String wireMockKey;

        Stub(StubAddress address, String mapping, String bodyFileName, String wireMockKey) {
            this.address = address;
            this.mapping = mapping;
            this.bodyFileName = bodyFileName;
            this.wireMockKey = wireMockKey;
        }

        public StubAddress getAddress() {
            return address;
        }

        public String getMapping() {
            return mapping;
        }

        public String getBodyFileName() {
            return bodyFileName;
        }

        /** Returns the key relative to the global response root at the time of the read. */
        public String getWireMockKey() {
            return wireMockKey;
        }
    }
}
