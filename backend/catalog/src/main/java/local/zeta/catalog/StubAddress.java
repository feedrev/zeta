package local.zeta.catalog;

import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

public final class StubAddress {
    private final StubGroupAddress location;

    public StubAddress(ScenarioAddress scenario, String path) {
        location = new StubGroupAddress(scenario, path);
        if (path.isEmpty()) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "A stub path is required");
        }
    }

    public ScenarioAddress getScenario() {
        return location.getScenario();
    }

    public String getPath() {
        return location.getPath();
    }

    StubGroupAddress location() {
        return location;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof StubAddress && location.equals(((StubAddress) other).location);
    }

    @Override
    public int hashCode() {
        return location.hashCode();
    }
}
