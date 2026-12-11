package local.zeta.catalog;

import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspacePaths;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;

/** Computes paths for the split Catalog layout without resolving filesystem entries. */
final class CatalogPaths {
    static final String MAPPING_SUFFIX = ".json";
    static final String BODY_SUFFIX = ".body";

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
        Path mappingsRoot = mappingsRoot(location.getScenario());
        return WorkspacePaths.targetPath(mappingsRoot, location.getPath(), true);
    }

    Path mappingFile(StubAddress stub) {
        return WorkspacePaths.targetPath(mappingsRoot(stub.getScenario()), stub.getPath() + MAPPING_SUFFIX, false);
    }

    Path mappingsRoot(ScenarioAddress scenario) {
        return scenario(scenario).resolve(ScenarioTree.MAPPINGS);
    }

    Path responseRoot() {
        return root.resolve(ScenarioTree.BODY_FILES);
    }

    Path projectResponses(ProjectAddress project) {
        return Catalog.projectPath(responseRoot(), project);
    }

    Path responseBranch(ScenarioGroupAddress location) {
        return WorkspacePaths.targetPath(projectResponses(location.getProject()), location.getPath(), true);
    }

    Path responseGroup(StubGroupAddress location) {
        Path bodies = scenarioResponses(location.getScenario());
        return WorkspacePaths.targetPath(bodies, location.getPath(), true);
    }

    Path responseFile(StubAddress stub) {
        return WorkspacePaths.targetPath(scenarioResponses(stub.getScenario()), bodyFileName(stub), false);
    }

    static String bodyFileName(StubAddress stub) {
        return stub.getPath() + BODY_SUFFIX;
    }

    String wireMockKey(StubAddress stub) {
        return WorkspacePaths.slashPath(responseRoot().relativize(responseFile(stub)));
    }

    /** Checks the provisioned response directory for an explicitly selected split Catalog root. */
    void requireResponseRoot() throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(root)) {
            SecureFileAccess.requireDirectory(directory, responseRoot().getFileName());
        } catch (NoSuchFileException failure) {
            throw new WorkspaceException(WorkspaceErrorCode.NOT_FOUND,
                    "The Catalog requires a pre-created __files directory", failure);
        }
    }

    Path scenario(ScenarioAddress scenario) {
        return scenarioTreePath(scenario.location());
    }

    Path scenarioResponses(ScenarioAddress scenario) {
        return responseBranch(scenario.location()).resolve(ScenarioTree.BODY_FILES);
    }
}
