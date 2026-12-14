package local.zeta.catalog;

import local.zeta.catalog.address.ProjectAddress;
import local.zeta.catalog.address.ScenarioAddress;
import local.zeta.catalog.address.ScenarioGroupAddress;
import local.zeta.catalog.address.StubAddress;
import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;
import local.zeta.workspace.WorkspacePaths;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;

import static local.zeta.naming.CatalogNames.BODY_FILES;
import static local.zeta.naming.CatalogNames.BODY_SUFFIX;
import static local.zeta.naming.CatalogNames.LIBRARY;
import static local.zeta.naming.CatalogNames.MAPPINGS;
import static local.zeta.naming.CatalogNames.MAPPING_SUFFIX;
import static local.zeta.naming.CatalogNames.SCENARIOS;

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
        return project(project).resolve(LIBRARY);
    }

    Path scenarioTreePath(ScenarioGroupAddress location) {
        Path scenariosRoot = project(location.getProject()).resolve(SCENARIOS);
        return WorkspacePaths.targetPath(scenariosRoot, location.getPath(), true);
    }

    Path mappingFile(StubAddress stub) {
        return WorkspacePaths.targetPath(mappingsRoot(stub.getScenario()), stub.getName() + MAPPING_SUFFIX, false);
    }

    Path mappingsRoot(ScenarioAddress scenario) {
        return scenario(scenario).resolve(MAPPINGS);
    }

    Path responseRoot() {
        return root.resolve(BODY_FILES);
    }

    Path projectResponses(ProjectAddress project) {
        return Catalog.projectPath(responseRoot(), project);
    }

    Path responseBranch(ScenarioGroupAddress location) {
        return WorkspacePaths.targetPath(projectResponses(location.getProject()), location.getPath(), true);
    }

    Path responseFile(StubAddress stub) {
        return WorkspacePaths.targetPath(scenarioResponses(stub.getScenario()), bodyFileName(stub), false);
    }

    static String bodyFileName(StubAddress stub) {
        return stub.getName() + BODY_SUFFIX;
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
        return responseBranch(scenario.location()).resolve(BODY_FILES);
    }
}
