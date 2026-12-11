package local.zeta.catalog;

import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceDeletion;
import local.zeta.workspace.WorkspaceEnvironment;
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
    static final String LIBRARY = "library";
    private final Path root;
    private final CatalogPaths paths;
    private final ScenarioTree scenarios;
    private final StubWorkspace stubs;
    private final StubStructure stubStructure;
    private final int maxFileBytes;
    private final ScenarioBundleReader bundleReader;

    public static Catalog fromEnvironment(Map<String, String> environment) {
        String configuredRoot = environment.get("ZETA_CATALOG_ROOT");
        if (configuredRoot == null || configuredRoot.isBlank()) {
            throw new IllegalArgumentException("ZETA_CATALOG_ROOT is required");
        }
        return new Catalog(Path.of(configuredRoot), environment);
    }

    public Catalog(Path root) {
        this(root, Map.of());
    }

    private Catalog(Path root, Map<String, String> environment) {
        this.maxFileBytes = WorkspaceEnvironment.maxFileBytes(environment);
        if (maxFileBytes < 1 || maxFileBytes == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("File size limit must be between 1 and 2147483646 bytes");
        }
        this.root = normalizeRoot(root);
        this.paths = new CatalogPaths(this.root);
        this.scenarios = new ScenarioTree(paths);
        this.stubs = new StubWorkspace(scenarios, paths, maxFileBytes);
        this.stubStructure = new StubStructure(stubs, paths);
        this.bundleReader = new ScenarioBundleReader(scenarios, stubs, paths,
                WorkspaceEnvironment.maxScenarioMappings(environment),
                WorkspaceEnvironment.maxScenarioMappingBytes(environment), WorkspaceEnvironment.maxScenarioBodyBytes(environment));
        try (SecureDirectoryStream<Path> ignored = SecureFileAccess.openSecureDirectory(this.root)) {
            this.root.getFileSystem().provider().checkAccess(this.root,
                    AccessMode.READ, AccessMode.WRITE, AccessMode.EXECUTE);
            paths.requireResponseRoot();
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
    }

    /** Root used by readers of the persistent response files. */
    public int maxFileBytes() {
        return maxFileBytes;
    }

    public Path responseRoot() {
        return paths.responseRoot();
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
        return addressedMutation(project, () -> {
            CatalogFiles.firstAbsentPath(paths.responseRoot(), paths.projectResponses(project));
            CatalogFiles.publishDirectory(paths.project(project), staging -> {
                Files.createDirectory(staging.resolve(SCENARIOS));
                Files.createDirectory(staging.resolve(LIBRARY));
            });
            return project;
        });
    }

    public synchronized ProjectAddress renameProject(ProjectAddress project, ProjectAddress destination) {
        return addressedMutation(destination, () -> {
            Path source = paths.project(project);
            Path target = paths.project(destination);
            Path responses = paths.projectResponses(project);
            Path targetResponses = paths.projectResponses(destination);
            boolean hasResponses = checkProjectRename(project, destination);

            StubFileChanges changes = new StubFileChanges();
            try {
                if (hasResponses) changes.moveDirectory(responses, targetResponses);
                changes.moveDirectory(source, target);
            } catch (IOException | RuntimeException failure) {
                changes.rollback(failure);
                throw failure;
            }
            return destination;
        });
    }

    public synchronized void deleteProject(ProjectAddress project) {
        catalogOperation(() -> {
            Path source = paths.project(project);
            Path responses = paths.projectResponses(project);
            boolean hasResponses = checkProjectDeletion(project);

            StubFileChanges changes = new StubFileChanges();
            try {
                changes.retireDirectory(source);
                if (hasResponses) changes.retireDirectory(responses);
            } catch (IOException | RuntimeException failure) {
                changes.rollback(failure);
                throw failure;
            }
            changes.cleanup(null, paths.responseRoot());
            return null;
        });
    }

    public synchronized void validateProjectRename(ProjectAddress project, ProjectAddress destination) {
        catalogOperation(() -> checkProjectRename(project, destination));
    }

    public synchronized void validateProjectDeletion(ProjectAddress project) {
        catalogOperation(() -> checkProjectDeletion(project));
    }

    private boolean checkProjectRename(ProjectAddress project, ProjectAddress destination) throws IOException {
        Path source = paths.project(project);
        Path target = paths.project(destination);
        boolean hasResponses = validateProject(project, source);
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(root)) {
            SecureFileAccess.requireAbsent(directory, target.getFileName());
        }
        Path targetResponses = paths.projectResponses(destination);
        CatalogFiles.firstAbsentPath(paths.responseRoot(), targetResponses);
        CatalogFiles.checkMoveParents(source, target);
        if (hasResponses) CatalogFiles.checkMoveParents(paths.projectResponses(project), targetResponses);
        return hasResponses;
    }

    private boolean checkProjectDeletion(ProjectAddress project) throws IOException {
        Path source = paths.project(project);
        boolean hasResponses = validateProject(project, source);
        WorkspaceDeletion.validateTree(source);
        if (hasResponses) WorkspaceDeletion.validateTree(paths.projectResponses(project));
        return hasResponses;
    }

    private boolean validateProject(ProjectAddress project, Path source) throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(root)) {
            requireProject(directory, source.getFileName());
            try (SecureDirectoryStream<Path> projectDirectory =
                         directory.newDirectoryStream(source.getFileName(), LinkOption.NOFOLLOW_LINKS)) {
                for (Path entry : projectDirectory) {
                    String name = entry.getFileName().toString();
                    if (!name.equals(SCENARIOS) && !name.equals(LIBRARY)) {
                        throw new WorkspaceException(WorkspaceErrorCode.FORBIDDEN_PATH,
                                "Unowned entry in project directory: " + source.resolve(entry.getFileName()));
                    }
                }
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
        CatalogFiles.validateOwnedDirectory(paths.library(project));
        return scenarios.validateProject(project, stubs);
    }

    public synchronized List<ScenarioTreeEntry> listScenarioTree(ScenarioGroupAddress group) {
        return catalogOperation(() -> scenarios.list(group));
    }

    public synchronized ScenarioGroupAddress createScenarioGroup(ScenarioGroupAddress parent, String name) {
        ScenarioGroupAddress target = new ScenarioGroupAddress(parent.getProject(), parent.childPath(name));
        return addressedMutation(target, () -> {
            scenarios.create(target, GROUP);
            return target;
        });
    }

    public synchronized ScenarioAddress createScenario(ScenarioGroupAddress parent, String name) {
        ScenarioAddress target = new ScenarioAddress(parent.getProject(), parent.childPath(name));
        return addressedMutation(target, () -> {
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
        return transferScenarioGroup(group, parent, name, false);
    }

    public synchronized ScenarioAddress moveScenario(ScenarioAddress scenario, ScenarioGroupAddress parent, String name) {
        return transferScenario(scenario, parent, name, false);
    }

    public synchronized ScenarioGroupAddress copyScenarioGroup(ScenarioGroupAddress group, ScenarioGroupAddress parent,
                                                               String name) {
        return transferScenarioGroup(group, parent, name, true);
    }

    public synchronized ScenarioAddress copyScenario(ScenarioAddress scenario, ScenarioGroupAddress parent, String name) {
        return transferScenario(scenario, parent, name, true);
    }

    public synchronized void deleteScenarioGroup(ScenarioGroupAddress group) {
        catalogOperation(() -> {
            scenarios.delete(group, GROUP, stubs);
            return null;
        });
    }

    public synchronized void deleteScenario(ScenarioAddress scenario) {
        catalogOperation(() -> {
            scenarios.delete(scenario.location(), SCENARIO, stubs);
            return null;
        });
    }

    public synchronized void validateScenarioGroupRename(ScenarioGroupAddress group, String name) {
        validateScenarioGroupMove(group, ScenarioTree.parentOf(group), name);
    }

    public synchronized void validateScenarioRename(ScenarioAddress scenario, String name) {
        validateScenarioMove(scenario, ScenarioTree.parentOf(scenario.location()), name);
    }

    public synchronized void validateScenarioGroupMove(ScenarioGroupAddress group, ScenarioGroupAddress parent,
                                                       String name) {
        ScenarioGroupAddress target = new ScenarioGroupAddress(parent.getProject(), parent.childPath(name));
        catalogOperation(() -> {
            scenarios.validateMove(group, target, GROUP, stubs);
            return null;
        });
    }

    public synchronized void validateScenarioMove(ScenarioAddress scenario, ScenarioGroupAddress parent, String name) {
        ScenarioAddress target = new ScenarioAddress(parent.getProject(), parent.childPath(name));
        catalogOperation(() -> {
            scenarios.validateMove(scenario.location(), target.location(), SCENARIO, stubs);
            return null;
        });
    }

    public synchronized void validateScenarioGroupDeletion(ScenarioGroupAddress group) {
        catalogOperation(() -> scenarios.validateDeletion(group, GROUP, stubs));
    }

    public synchronized void validateScenarioDeletion(ScenarioAddress scenario) {
        catalogOperation(() -> scenarios.validateDeletion(scenario.location(), SCENARIO, stubs));
    }

    private ScenarioGroupAddress transferScenarioGroup(ScenarioGroupAddress from, ScenarioGroupAddress parent,
                                                       String name, boolean copy) {
        ScenarioGroupAddress target = new ScenarioGroupAddress(parent.getProject(), parent.childPath(name));
        return addressedMutation(target, () -> {
            scenarios.transfer(from, target, GROUP, copy, stubs);
            return target;
        });
    }

    private ScenarioAddress transferScenario(ScenarioAddress from, ScenarioGroupAddress parent, String name, boolean copy) {
        ScenarioAddress target = new ScenarioAddress(parent.getProject(), parent.childPath(name));
        return addressedMutation(target, () -> {
            scenarios.transfer(from.location(), target.location(), SCENARIO, copy, stubs);
            return target;
        });
    }

    public synchronized ScenarioBundle readScenarioBundle(ScenarioAddress scenario) {
        return catalogOperation(() -> bundleReader.read(scenario));
    }

    public synchronized List<StubTreeEntry> listStubTree(StubGroupAddress group) {
        return catalogOperation(() -> stubs.list(group));
    }

    public synchronized StubGroupAddress createStubGroup(StubGroupAddress parent, String name) {
        StubGroupAddress group = new StubGroupAddress(parent.getScenario(), parent.childPath(name));
        return addressedMutation(group, () -> {
            stubs.createGroup(group);
            return group;
        });
    }

    public synchronized StubAddress createStub(StubGroupAddress parent, String name) {
        StubAddress stub = new StubAddress(parent.getScenario(), parent.childPath(name));
        return addressedMutation(stub, () -> {
            stubs.createStub(stub);
            return stub;
        });
    }

    public synchronized StubAddress renameStub(StubAddress stub, String name) {
        return moveStub(stub, StubStructure.parentOf(stub.location()), name);
    }

    public synchronized StubGroupAddress renameStubGroup(StubGroupAddress group, String name) {
        return moveStubGroup(group, StubStructure.parentOf(group), name);
    }

    public synchronized StubAddress moveStub(StubAddress stub, StubGroupAddress parent, String name) {
        return transferStub(stub, parent, name, false);
    }

    public synchronized StubGroupAddress moveStubGroup(StubGroupAddress group, StubGroupAddress parent, String name) {
        return transferStubGroup(group, parent, name, false);
    }

    public synchronized StubAddress copyStub(StubAddress stub, StubGroupAddress parent, String name) {
        return transferStub(stub, parent, name, true);
    }

    public synchronized StubGroupAddress copyStubGroup(StubGroupAddress group, StubGroupAddress parent, String name) {
        return transferStubGroup(group, parent, name, true);
    }

    public synchronized void deleteStub(StubAddress stub) {
        deleteStubObject(stub.location(), false);
    }

    public synchronized void deleteStubGroup(StubGroupAddress group) {
        deleteStubObject(group, true);
    }

    private StubAddress transferStub(StubAddress from, StubGroupAddress parent, String name, boolean copy) {
        StubAddress target = new StubAddress(parent.getScenario(), parent.childPath(name));
        return addressedMutation(target, () -> {
            stubStructure.transfer(from.location(), target.location(), false, copy);
            return target;
        });
    }

    private StubGroupAddress transferStubGroup(StubGroupAddress from, StubGroupAddress parent, String name,
                                              boolean copy) {
        StubGroupAddress target = new StubGroupAddress(parent.getScenario(), parent.childPath(name));
        return addressedMutation(target, () -> {
            stubStructure.transfer(from, target, true, copy);
            return target;
        });
    }

    private void deleteStubObject(StubGroupAddress location, boolean group) {
        catalogOperation(() -> {
            stubStructure.delete(location, group);
            return null;
        });
    }

    public synchronized String readMapping(StubAddress stub) {
        return catalogOperation(() -> stubs.readMapping(stub));
    }

    public synchronized MappingSavePreview previewMappingSave(StubAddress stub, String text) {
        return catalogOperation(() -> {
            stubs.validateMappingSave(stub, text);
            return new MappingSavePreview(CatalogPaths.bodyFileName(stub), paths.wireMockKey(stub));
        });
    }

    public synchronized void checkMappingSaveLimits(StubAddress stub, String text) {
        catalogOperation(() -> {
            bundleReader.checkReplacementLimits(stub, stubs.mappingSize(text), true);
            return null;
        });
    }

    public synchronized void checkBodySaveLimits(StubAddress stub, byte[] bytes) {
        catalogOperation(() -> {
            stubs.validateBodySave(stub, bytes);
            bundleReader.checkReplacementLimits(stub, bytes.length, false);
            return null;
        });
    }

    public synchronized void saveMapping(StubAddress stub, String text) {
        catalogOperation(() -> {
            stubs.saveMapping(stub, text);
            return null;
        });
    }

    public synchronized byte[] readBody(StubAddress stub) {
        return catalogOperation(() -> stubs.readBody(stub));
    }

    public synchronized void saveBody(StubAddress stub, byte[] bytes) {
        catalogOperation(() -> {
            stubs.saveBody(stub, bytes);
            return null;
        });
    }

    static Path normalizeRoot(Path root) {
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

    private interface CatalogOperation<T> {
        T run() throws IOException;
    }

    private static <T> T catalogOperation(CatalogOperation<T> operation) {
        try {
            return operation.run();
        } catch (IOException failure) {
            throw mutationFailure(failure);
        }
    }

    private static <T> T addressedMutation(T address, CatalogOperation<T> operation) {
        try {
            return catalogOperation(operation);
        } catch (CatalogMutationException failure) {
            failure.attachAppliedAddress(address);
            throw failure;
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
