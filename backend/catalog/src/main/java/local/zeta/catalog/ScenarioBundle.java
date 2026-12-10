package local.zeta.catalog;

import java.util.List;

/** A self-contained snapshot of a saved scenario for in-process use. */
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
        private final byte[] body;

        /** Takes ownership of the freshly read response bytes. */
        Stub(StubAddress address, String mapping, String bodyFileName, byte[] body) {
            this.address = address;
            this.mapping = mapping;
            this.bodyFileName = bodyFileName;
            this.body = body;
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

        public byte[] getBody() {
            return body.clone();
        }
    }
}
