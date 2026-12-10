package local.zeta.catalog;

import java.util.List;

public final class StubTreeEntry {
    public enum Kind {
        GROUP, STUB
    }

    private final String path;
    private final Kind kind;
    private final List<StubTreeEntry> children;

    StubTreeEntry(String path, Kind kind, List<StubTreeEntry> children) {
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

    public List<StubTreeEntry> getChildren() {
        return children;
    }
}
