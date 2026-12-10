package local.zeta.catalog;

import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;
import local.zeta.workspace.WorkspacePaths;

import java.io.IOException;
import java.nio.file.AccessMode;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static local.zeta.catalog.ScenarioTreeEntry.Kind.GROUP;
import static local.zeta.catalog.ScenarioTreeEntry.Kind.SCENARIO;

/** Operations for a dedicated root managed by one Catalog instance. */
public final class Catalog {
    static final String SCENARIOS = "scenarios";
    private static final String LIBRARY = "library";
    private final Path root;
    private final ScenarioTree scenarios;

    public static Catalog fromEnvironment(Map<String, String> environment) {
        String configuredRoot = environment.get("ZETA_CATALOG_ROOT");
        if (configuredRoot == null || configuredRoot.isBlank()) {
            throw new IllegalArgumentException("ZETA_CATALOG_ROOT is required");
        }
        return new Catalog(Path.of(configuredRoot));
    }

    public Catalog(Path root) {
        if (root == null || !root.isAbsolute()) {
            throw new IllegalArgumentException("The Catalog root must be an absolute path");
        }
        for (Path component : root) {
            if (component.toString().equals("..")) {
                throw new IllegalArgumentException("The Catalog root cannot contain parent path components");
            }
        }
        this.root = root.normalize();
        this.scenarios = new ScenarioTree(this.root);
        try (SecureDirectoryStream<Path> ignored = SecureFileAccess.openSecureDirectory(this.root)) {
            this.root.getFileSystem().provider().checkAccess(this.root,
                    AccessMode.READ, AccessMode.WRITE, AccessMode.EXECUTE);
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
    }

    public synchronized List<ProjectAddress> listProjects() {
        List<ProjectAddress> projects = new ArrayList<>();
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(root)) {
            for (Path entry : directory) {
                Path name = entry.getFileName();
                String key = name.toString();
                if (ProjectAddress.isValidKey(key) && isProject(directory, name)) {
                    projects.add(new ProjectAddress(key));
                }
            }
        } catch (DirectoryIteratorException failure) {
            throw WorkspaceException.fromIOException(failure.getCause());
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
        projects.sort(Comparator.comparing(ProjectAddress::getKey));
        return List.copyOf(projects);
    }

    public synchronized ProjectAddress createProject(ProjectAddress project) {
        try {
            CatalogFiles.publishDirectory(projectPath(root, project), staging -> {
                Files.createDirectory(staging.resolve(SCENARIOS));
                Files.createDirectory(staging.resolve(LIBRARY));
            });
            return project;
        } catch (IOException failure) {
            throw mutationFailure(failure);
        }
    }

    public synchronized ProjectAddress renameProject(ProjectAddress project, ProjectAddress destination) {
        Path source = projectPath(root, project);
        Path target = projectPath(root, destination);
        try {
            requireProject(source);
            CatalogFiles.moveDirectory(source, target);
            return destination;
        } catch (IOException failure) {
            throw mutationFailure(failure);
        }
    }

    public synchronized void deleteProject(ProjectAddress project) {
        Path source = projectPath(root, project);
        try {
            requireProject(source);
            CatalogFiles.deleteDirectory(source);
        } catch (IOException failure) {
            throw mutationFailure(failure);
        }
    }

    public synchronized List<ScenarioTreeEntry> listScenarioTree(ScenarioGroupAddress group) {
        return scenarioOperation(() -> scenarios.list(group));
    }

    public synchronized ScenarioGroupAddress createScenarioGroup(ScenarioGroupAddress parent, String name) {
        ScenarioGroupAddress target = new ScenarioGroupAddress(parent.getProject(), parent.childPath(name));
        return scenarioOperation(() -> {
            scenarios.create(target, GROUP);
            return target;
        });
    }

    public synchronized ScenarioAddress createScenario(ScenarioGroupAddress parent, String name) {
        ScenarioAddress target = new ScenarioAddress(parent.getProject(), parent.childPath(name));
        return scenarioOperation(() -> {
            scenarios.create(target.location(), SCENARIO);
            return target;
        });
    }

    public synchronized ScenarioGroupAddress renameScenarioGroup(ScenarioGroupAddress group, String name) {
        return moveScenarioGroup(group, ScenarioTree.parentOf(group), name);
    }

    public synchronized ScenarioAddress renameScenario(ScenarioAddress scenario, String name) {
        return moveScenario(scenario, ScenarioTree.parentOf(scenario.location()), name);
    }

    public synchronized ScenarioGroupAddress moveScenarioGroup(ScenarioGroupAddress group, ScenarioGroupAddress parent,
                                                               String name) {
        ScenarioGroupAddress target = new ScenarioGroupAddress(parent.getProject(), parent.childPath(name));
        return scenarioOperation(() -> {
            scenarios.transfer(group, target, GROUP, false);
            return target;
        });
    }

    public synchronized ScenarioAddress moveScenario(ScenarioAddress scenario, ScenarioGroupAddress parent, String name) {
        ScenarioAddress target = new ScenarioAddress(parent.getProject(), parent.childPath(name));
        return scenarioOperation(() -> {
            scenarios.transfer(scenario.location(), target.location(), SCENARIO, false);
            return target;
        });
    }

    public synchronized ScenarioGroupAddress copyScenarioGroup(ScenarioGroupAddress group, ScenarioGroupAddress parent,
                                                               String name) {
        ScenarioGroupAddress target = new ScenarioGroupAddress(parent.getProject(), parent.childPath(name));
        return scenarioOperation(() -> {
            scenarios.transfer(group, target, GROUP, true);
            return target;
        });
    }

    public synchronized ScenarioAddress copyScenario(ScenarioAddress scenario, ScenarioGroupAddress parent, String name) {
        ScenarioAddress target = new ScenarioAddress(parent.getProject(), parent.childPath(name));
        return scenarioOperation(() -> {
            scenarios.transfer(scenario.location(), target.location(), SCENARIO, true);
            return target;
        });
    }

    public synchronized void deleteScenarioGroup(ScenarioGroupAddress group) {
        scenarioOperation(() -> {
            scenarios.delete(group, GROUP);
            return null;
        });
    }

    public synchronized void deleteScenario(ScenarioAddress scenario) {
        scenarioOperation(() -> {
            scenarios.delete(scenario.location(), SCENARIO);
            return null;
        });
    }

    private void requireProject(Path source) throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(root)) {
            requireProject(directory, source.getFileName());
        }
    }

    static Path projectPath(Path root, ProjectAddress project) {
        return WorkspacePaths.targetPath(root, Objects.requireNonNull(project, "project").getKey(), false);
    }

    static void requireProject(SecureDirectoryStream<Path> directory, Path name) throws IOException {
        SecureFileAccess.requireDirectory(directory, name);
        try (SecureDirectoryStream<Path> project = directory.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
            SecureFileAccess.requireDirectory(project, name.getFileSystem().getPath(SCENARIOS));
            SecureFileAccess.requireDirectory(project, name.getFileSystem().getPath(LIBRARY));
        }
    }

    private static boolean isProject(SecureDirectoryStream<Path> directory, Path name) throws IOException {
        try {
            requireProject(directory, name);
            return true;
        } catch (NoSuchFileException missing) {
            return false;
        } catch (WorkspaceException failure) {
            if (failure.getProblem() == WorkspaceErrorCode.NOT_DIRECTORY
                    || failure.getProblem() == WorkspaceErrorCode.FORBIDDEN_PATH) {
                return false;
            }
            throw failure;
        }
    }

    private interface ScenarioOperation<T> {
        T run() throws IOException;
    }

    private static <T> T scenarioOperation(ScenarioOperation<T> operation) {
        try {
            return operation.run();
        } catch (IOException failure) {
            throw mutationFailure(failure);
        }
    }

    private static WorkspaceException mutationFailure(IOException failure) {
        if (failure instanceof FileAlreadyExistsException) {
            return new WorkspaceException(WorkspaceErrorCode.ALREADY_EXISTS,
                    "An object with this name already exists", failure);
        }
        return WorkspaceException.fromIOException(failure);
    }
}
