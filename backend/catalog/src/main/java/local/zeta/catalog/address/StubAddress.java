package local.zeta.catalog.address;

import local.zeta.naming.CatalogNames;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.util.Objects;

public final class StubAddress {
    private final ScenarioAddress scenario;
    private final String name;

    public StubAddress(ScenarioAddress scenario, String name) {
        this.scenario = Objects.requireNonNull(scenario, "scenario");
        if (!CatalogNames.isValidSegment(name)) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Invalid stub name");
        }
        this.name = name;
    }

    public ScenarioAddress getScenario() {
        return scenario;
    }

    public String getName() {
        return name;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof StubAddress)) return false;
        StubAddress address = (StubAddress) other;
        return scenario.equals(address.scenario) && name.equals(address.name);
    }

    @Override
    public int hashCode() {
        return Objects.hash(scenario, name);
    }
}
