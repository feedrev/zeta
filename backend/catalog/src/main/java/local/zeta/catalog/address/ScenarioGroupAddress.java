package local.zeta.catalog.address;

import local.zeta.naming.CatalogNames;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.util.Objects;

/** A group or the root of one project's scenario tree. */
public final class ScenarioGroupAddress {
    private final ProjectAddress project;
    private final String path;

    public ScenarioGroupAddress(ProjectAddress project, String path) {
        this.project = Objects.requireNonNull(project, "project");
        this.path = Objects.requireNonNull(path, "path");
        if (!path.isEmpty()) {
            for (String part : path.split("/", -1)) requireName(part);
        }
    }

    public static ScenarioGroupAddress root(ProjectAddress project) {
        return new ScenarioGroupAddress(project, "");
    }

    public ProjectAddress getProject() {
        return project;
    }

    public String getPath() {
        return path;
    }

    private static void requireName(String name) {
        if (!CatalogNames.isValidSegment(name)) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Invalid scenario tree name");
        }
    }

    public ScenarioGroupAddress parent() {
        if (path.isEmpty()) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "The scenario tree root is not an object");
        }
        int separator = path.lastIndexOf('/');
        return new ScenarioGroupAddress(project, separator < 0 ? "" : path.substring(0, separator));
    }

    public String childPath(String name) {
        requireName(name);
        return path.isEmpty() ? name : path + "/" + name;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof ScenarioGroupAddress)) return false;
        ScenarioGroupAddress address = (ScenarioGroupAddress) other;
        return project.equals(address.project) && path.equals(address.path);
    }

    @Override
    public int hashCode() {
        return Objects.hash(project, path);
    }
}
