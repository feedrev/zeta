package local.zeta.catalog;

import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspacePaths;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;

/** Computes paths for the split Catalog layout without resolving filesystem entries. */
final class CatalogPaths {
    private final Path root;

    CatalogPaths(Path root) {
        this.root = Catalog.normalizeRoot(root);
    }

    Path project(ProjectAddress project) {
        return Catalog.projectPath(root, project);
    }

    Path library(ProjectAddress project) {
        return project(project).resolve(Catalog.LIBRARY);
    }

    Path scenarioTreePath(ScenarioGroupAddress location) {
        Path scenariosRoot = project(location.getProject()).resolve(Catalog.SCENARIOS);
        return WorkspacePaths.targetPath(scenariosRoot, location.getPath(), true);
    }

    Path mappingGroup(StubGroupAddress location) {
        Path mappingsRoot = StubWorkspace.mappingsRoot(scenario(location.getScenario()));
        return WorkspacePaths.targetPath(mappingsRoot, location.getPath(), true);
    }

    Path mappingFile(StubAddress stub) {
        return StubWorkspace.mappingFile(scenario(stub.getScenario()), stub);
    }

    Path responseRoot() {
        return root.resolve(ScenarioTree.BODY_FILES);
    }

    Path responseBranch(ScenarioGroupAddress location) {
        Path projectResponses = Catalog.projectPath(responseRoot(), location.getProject());
        return WorkspacePaths.targetPath(projectResponses, location.getPath(), true);
    }

    Path responseGroup(StubGroupAddress location) {
        Path bodies = scenarioResponses(location.getScenario());
        return WorkspacePaths.targetPath(bodies, location.getPath(), true);
    }

    Path responseFile(StubAddress stub) {
        return WorkspacePaths.targetPath(scenarioResponses(stub.getScenario()), StubWorkspace.bodyFileName(stub), false);
    }

    String wireMockKey(StubAddress stub) {
        return WorkspacePaths.slashPath(responseRoot().relativize(responseFile(stub)));
    }

    /** Checks the provisioned response directory for an explicitly selected split Catalog root. */
    void requireResponseRoot() throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(root)) {
            SecureFileAccess.requireDirectory(directory, responseRoot().getFileName());
        }
    }

    Path scenario(ScenarioAddress scenario) {
        return scenarioTreePath(scenario.location());
    }

    private Path scenarioResponses(ScenarioAddress scenario) {
        return responseBranch(scenario.location()).resolve(ScenarioTree.BODY_FILES);
    }
}
