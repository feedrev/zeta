package local.zeta.workspace;

import java.nio.file.Path;

public final class ScenarioPaths {
    private ScenarioPaths() {}

    public static boolean isScenarioLocation(Path scenariosRoot, Path directory) {
        Path relative = WorkspaceArea.scenarios(scenariosRoot).getRoot().relativize(directory);

        for (int i = 1; i < relative.getNameCount(); i++) {
            if (relative.getName(i).toString().equals("mappings")) return false;
        }
        return true;
    }

    public static String mappingsScenario(Path scenariosRoot, Path directory) {
        Path root = WorkspaceArea.scenarios(scenariosRoot).getRoot();
        for (; directory != null && !directory.equals(root); directory = directory.getParent()) {
            Path scenario = directory.getParent();
            if (directory.getFileName().toString().equals("mappings") && !scenario.equals(root)
                    && ScenarioPaths.isScenarioLocation(root, scenario)) return WorkspacePaths.slashPath(root.relativize(scenario));
        }
        return null;
    }
}