package local.zeta.catalog;

import java.util.List;

public final class ScenarioTreeEntry {
    public enum Kind {
        GROUP, SCENARIO, DAMAGED_SCENARIO
    }

    private final String path;
    private final Kind kind;
    private final List<ScenarioTreeEntry> children;

    ScenarioTreeEntry(String path, Kind kind, List<ScenarioTreeEntry> children) {
        this.path = path;
        this.kind = kind;
        this.children = List.copyOf(children);
    }

    public String getPath() {
        return path;
    }

    public Kind getKind() {
        return kind;
    }

    public List<ScenarioTreeEntry> getChildren() {
        return children;
    }
}
