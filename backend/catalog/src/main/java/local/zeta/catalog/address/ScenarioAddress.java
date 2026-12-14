package local.zeta.catalog.address;

import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.util.Objects;

public final class ScenarioAddress {
    private final ScenarioGroupAddress location;

    public ScenarioAddress(ProjectAddress project, String path) {
        location = new ScenarioGroupAddress(project, path);
        if (path.isEmpty()) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "A scenario path is required");
        }
    }

    public ProjectAddress getProject() {
        return location.getProject();
    }

    public String getPath() {
        return location.getPath();
    }

    public ScenarioGroupAddress location() {
        return location;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ScenarioAddress && location.equals(((ScenarioAddress) other).location);
    }

    @Override
    public int hashCode() {
        return location.hashCode();
    }
}
