package local.zeta.catalog;

import local.zeta.catalog.address.ProjectAddress;
import local.zeta.catalog.address.ScenarioAddress;
import local.zeta.catalog.address.ScenarioGroupAddress;
import local.zeta.catalog.address.StubAddress;
import local.zeta.catalog.storage.StoredStubReader;
import local.zeta.naming.CatalogNames;
import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceDeletion;
import local.zeta.workspace.WorkspaceEnvironment;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.io.IOException;
import java.nio.file.AccessMode;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static local.zeta.catalog.ScenarioTreeEntry.Kind.GROUP;
import static local.zeta.catalog.ScenarioTreeEntry.Kind.SCENARIO;

/** Operations for a dedicated root managed by one Catalog instance. */
public final class Catalog {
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
        this.paths = new CatalogPaths(root);
        StoredStubReader reader = new StoredStubReader(maxFileBytes);
        this.scenarios = new ScenarioTree(paths, reader);
        this.stubs = new StubWorkspace(scenarios, paths, reader, maxFileBytes);
        this.stubStructure = new StubStructure(stubs, paths);
        this.bundleReader = new ScenarioBundleReader(scenarios, reader, paths,
                WorkspaceEnvironment.maxScenarioMappings(environment),
                WorkspaceEnvironment.maxScenarioMappingBytes(environment), WorkspaceEnvironment.maxScenarioBodyBytes(environment));
        try (SecureDirectoryStream<Path> ignored = SecureFileAccess.openSecureDirectory(paths.root())) {
            paths.root().getFileSystem().provider().checkAccess(paths.root(),
                    AccessMode.READ, AccessMode.WRITE, AccessMode.EXECUTE);
            requireResponseRoot();
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
    }

    public int maxFileBytes() {
        return maxFileBytes;
    }

    /** Checks the provisioned response directory for an explicitly selected split Catalog root. */
    private void requireResponseRoot() throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(paths.root())) {
            SecureFileAccess.requireDirectory(directory, responseRoot().getFileName());
        } catch (NoSuchFileException failure) {
            throw new WorkspaceException(WorkspaceErrorCode.NOT_FOUND,
                    "The Catalog requires a pre-created __files directory", failure);
        }
    }

    /** Root used by readers of the persistent response files. */
    public Path responseRoot() {
        return paths.responseRoot();
    }

    public synchronized List<ProjectAddress> listProjects() {
        List<ProjectAddress> projects = new ArrayList<>();
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(paths.root())) {
            for (Path entry : directory) {
                Path name = entry.getFileName();
                String key = name.toString();
                if (CatalogNames.isValidSegment(key) && isProject(directory, name)) {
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
            CatalogFiles.publishDirectory(paths.project(project), ProjectLayout::initialize);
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
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(paths.root())) {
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
        ProjectLayout.validateProjectRoot(paths.root(), source);
        CatalogFiles.validateOwnedDirectory(paths.library(project));
        return scenarios.validateProject(project);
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
        return moveScenarioGroup(group, group.parent(), name);
    }

    public synchronized ScenarioAddress renameScenario(ScenarioAddress scenario, String name) {
        return moveScenario(scenario, scenario.location().parent(), name);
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
            scenarios.delete(group, GROUP);
            return null;
        });
    }

    public synchronized void deleteScenario(ScenarioAddress scenario) {
        catalogOperation(() -> {
            scenarios.delete(scenario.location(), SCENARIO);
            return null;
        });
    }

    public synchronized void validateScenarioGroupRename(ScenarioGroupAddress group, String name) {
        validateScenarioGroupMove(group, group.parent(), name);
    }

    public synchronized void validateScenarioRename(ScenarioAddress scenario, String name) {
        validateScenarioMove(scenario, scenario.location().parent(), name);
    }

    public synchronized void validateScenarioGroupMove(ScenarioGroupAddress group, ScenarioGroupAddress parent,
                                                       String name) {
        ScenarioGroupAddress target = new ScenarioGroupAddress(parent.getProject(), parent.childPath(name));
        catalogOperation(() -> {
            scenarios.validateMove(group, target, GROUP);
            return null;
        });
    }

    public synchronized void validateScenarioMove(ScenarioAddress scenario, ScenarioGroupAddress parent, String name) {
        ScenarioAddress target = new ScenarioAddress(parent.getProject(), parent.childPath(name));
        catalogOperation(() -> {
            scenarios.validateMove(scenario.location(), target.location(), SCENARIO);
            return null;
        });
    }

    public synchronized void validateScenarioGroupDeletion(ScenarioGroupAddress group) {
        catalogOperation(() -> scenarios.validateDeletion(group, GROUP));
    }

    public synchronized void validateScenarioDeletion(ScenarioAddress scenario) {
        catalogOperation(() -> scenarios.validateDeletion(scenario.location(), SCENARIO));
    }

    private ScenarioGroupAddress transferScenarioGroup(ScenarioGroupAddress from, ScenarioGroupAddress parent,
                                                       String name, boolean copy) {
        ScenarioGroupAddress target = new ScenarioGroupAddress(parent.getProject(), parent.childPath(name));
        return addressedMutation(target, () -> {
            scenarios.transfer(from, target, GROUP, copy);
            return target;
        });
    }

    private ScenarioAddress transferScenario(ScenarioAddress from, ScenarioGroupAddress parent, String name, boolean copy) {
        ScenarioAddress target = new ScenarioAddress(parent.getProject(), parent.childPath(name));
        return addressedMutation(target, () -> {
            scenarios.transfer(from.location(), target.location(), SCENARIO, copy);
            return target;
        });
    }

    public synchronized ScenarioBundle readScenarioBundle(ScenarioAddress scenario) {
        return catalogOperation(() -> bundleReader.read(scenario));
    }

    public synchronized List<StubAddress> listStubs(ScenarioAddress scenario) {
        return catalogOperation(() -> stubs.list(scenario));
    }

    public synchronized StubAddress createStub(ScenarioAddress scenario, String name) {
        StubAddress stub = new StubAddress(scenario, name);
        return addressedMutation(stub, () -> {
            stubs.createStub(stub);
            return stub;
        });
    }

    public synchronized StubAddress renameStub(StubAddress stub, String name) {
        return moveStub(stub, stub.getScenario(), name);
    }

    public synchronized StubAddress moveStub(StubAddress stub, ScenarioAddress destination, String name) {
        return transferStub(stub, destination, name, false);
    }

    public synchronized StubAddress copyStub(StubAddress stub, ScenarioAddress destination, String name) {
        return transferStub(stub, destination, name, true);
    }

    private StubAddress transferStub(StubAddress from, ScenarioAddress destination, String name, boolean copy) {
        StubAddress target = new StubAddress(destination, name);
        return addressedMutation(target, () -> {
            stubStructure.transfer(from, target, copy);
            return target;
        });
    }

    public synchronized void deleteStub(StubAddress stub) {
        catalogOperation(() -> {
            stubStructure.delete(stub);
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

    private static boolean isProject(SecureDirectoryStream<Path> directory, Path name) throws IOException {
        try {
            ProjectLayout.requireProject(directory, name);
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
