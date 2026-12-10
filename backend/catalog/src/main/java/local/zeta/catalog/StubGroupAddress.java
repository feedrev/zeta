package local.zeta.catalog;

import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.util.Objects;

/** A group or the root of one scenario's stub tree. */
public final class StubGroupAddress {
    private final ScenarioAddress scenario;
    private final String path;

    public StubGroupAddress(ScenarioAddress scenario, String path) {
        this.scenario = Objects.requireNonNull(scenario, "scenario");
        this.path = Objects.requireNonNull(path, "path");
        if (!path.isEmpty()) {
            for (String part : path.split("/", -1)) requireName(part);
        }
    }

    public static StubGroupAddress root(ScenarioAddress scenario) {
        return new StubGroupAddress(scenario, "");
    }

    public ScenarioAddress getScenario() {
        return scenario;
    }

    public String getPath() {
        return path;
    }

    static boolean isValidName(String name) {
        return ProjectAddress.isValidKey(name) && !name.contains("{{");
    }

    private static void requireName(String name) {
        if (!isValidName(name)) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Invalid stub tree name");
        }
    }

    String childPath(String name) {
        requireName(name);
        return path.isEmpty() ? name : path + "/" + name;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof StubGroupAddress)) return false;
        StubGroupAddress address = (StubGroupAddress) other;
        return scenario.equals(address.scenario) && path.equals(address.path);
    }

    @Override
    public int hashCode() {
        return Objects.hash(scenario, path);
    }
}
