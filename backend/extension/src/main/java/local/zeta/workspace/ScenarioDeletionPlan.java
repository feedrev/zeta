package local.zeta.workspace;

import java.nio.file.Path;

public final class ScenarioDeletionPlan {
    final Path target;
    private final String path;
    private final boolean directory;

    ScenarioDeletionPlan(Path target, String path, boolean directory) {
        this.target = target;
        this.path = path;
        this.directory = directory;
    }

    public String getPath() {
        return path;
    }

    public boolean isDirectory() {
        return directory;
    }
}
