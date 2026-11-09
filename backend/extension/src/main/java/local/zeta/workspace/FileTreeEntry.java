package local.zeta.workspace;

import java.util.List;
import java.util.Objects;

public final class FileTreeEntry {
    private final String name;
    private final String type;
    private final List<FileTreeEntry> children;
    private final Boolean isScenario;

    private FileTreeEntry(String name, String type, List<FileTreeEntry> children, Boolean isScenario) {
        this.name = Objects.requireNonNull(name);
        this.type = type;
        this.children = children;
        this.isScenario = isScenario;
    }

    public static FileTreeEntry file(String name) {
        return new FileTreeEntry(name, "file", null, null);
    }

    public static FileTreeEntry directory(String name, List<FileTreeEntry> children, boolean isScenario) {
        return new FileTreeEntry(name, "directory", List.copyOf(children), isScenario);
    }

    public String getName() {
        return name;
    }
    public String getType() {
        return type;
    }
    public List<FileTreeEntry> getChildren() {
        return children;
    }
    public Boolean getIsScenario() {
        return isScenario;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof FileTreeEntry)) return false;
        FileTreeEntry that = (FileTreeEntry) other;
        return name.equals(that.name) && type.equals(that.type)
                && Objects.equals(children, that.children) && Objects.equals(isScenario, that.isScenario);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, type, children, isScenario);
    }
}
