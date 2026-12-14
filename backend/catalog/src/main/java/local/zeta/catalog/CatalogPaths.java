package local.zeta.catalog;

import local.zeta.catalog.address.ProjectAddress;
import local.zeta.catalog.address.ScenarioAddress;
import local.zeta.catalog.address.ScenarioGroupAddress;
import local.zeta.catalog.address.StubAddress;
import local.zeta.workspace.WorkspacePaths;

import java.nio.file.Path;
import java.util.Objects;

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
        this.root = normalizeRoot(root);
    }

    private static Path normalizeRoot(Path root) {
        if (root == null || !root.isAbsolute()) {
            throw new IllegalArgumentException("The Catalog root must be an absolute path");
        }
        for (Path component : root) {
            if (component.toString().equals("..")) {
                throw new IllegalArgumentException("The Catalog root cannot contain parent path components");
            }
        }
        return root.normalize();
    }

    private static Path projectPath(Path root, ProjectAddress project) {
        return WorkspacePaths.targetPath(root, Objects.requireNonNull(project, "project").getKey(), false);
    }

    Path root() {
        return root;
    }

    Path project(ProjectAddress project) {
        return projectPath(root, project);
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
        return projectPath(responseRoot(), project);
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

    Path scenario(ScenarioAddress scenario) {
        return scenarioTreePath(scenario.location());
    }

    Path scenarioResponses(ScenarioAddress scenario) {
        return responseBranch(scenario.location()).resolve(BODY_FILES);
    }
}
