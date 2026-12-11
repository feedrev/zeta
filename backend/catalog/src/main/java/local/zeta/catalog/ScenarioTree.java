package local.zeta.catalog;

import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceDeletion;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static local.zeta.catalog.ScenarioTreeEntry.Kind.DAMAGED_SCENARIO;
import static local.zeta.catalog.ScenarioTreeEntry.Kind.GROUP;
import static local.zeta.catalog.ScenarioTreeEntry.Kind.SCENARIO;

/** Resolves scenario objects and applies the same layout rules to reads and mutations. */
final class ScenarioTree {
    static final String MAPPINGS = "mappings";
    static final String BODY_FILES = "__files";
    private final CatalogPaths paths;

    ScenarioTree(CatalogPaths paths) {
        this.paths = paths;
    }

    Path resolveScenario(ScenarioAddress scenario) throws IOException {
        Path source = resolveSource(scenario.location(), SCENARIO);
        checkResponseBranch(scenario.location(), SCENARIO);
        return source;
    }

    List<ScenarioTreeEntry> list(ScenarioGroupAddress group) throws IOException {
        return children(resolveGroup(group), group.getPath());
    }

    void create(ScenarioGroupAddress location, ScenarioTreeEntry.Kind kind) throws IOException {
        Path target = resolveDestination(location);
        CatalogFiles.firstAbsentPath(paths.responseRoot(), paths.responseBranch(location));
        CatalogFiles.publishDirectory(target, staging -> {
            if (kind == SCENARIO) {
                Files.createDirectory(staging.resolve(MAPPINGS));
            }
        });
    }

    void transfer(ScenarioGroupAddress from, ScenarioGroupAddress to, ScenarioTreeEntry.Kind kind,
                  boolean copy, StubWorkspace stubs) throws IOException {
        transfer(from, to, kind, copy, stubs, false);
    }

    void validateMove(ScenarioGroupAddress from, ScenarioGroupAddress to, ScenarioTreeEntry.Kind kind,
                      StubWorkspace stubs) throws IOException {
        transfer(from, to, kind, false, stubs, true);
    }

    private void transfer(ScenarioGroupAddress from, ScenarioGroupAddress to, ScenarioTreeEntry.Kind kind,
                          boolean copy, StubWorkspace stubs, boolean checkOnly) throws IOException {
        if (!from.getProject().equals(to.getProject())) {
            throw invalidPath("Scenario objects can only be transferred within a project");
        }
        Path source = resolveSource(from, kind);
        Path target = resolveDestination(to);
        if (!source.equals(target) && target.startsWith(source)) {
            throw invalidPath("A group cannot be transferred into its own subtree");
        }

        Path sourceResponses = paths.responseBranch(from);
        Path targetResponses = paths.responseBranch(to);
        List<Path> populatedScenarios = new ArrayList<>();
        boolean hasResponseBranch = validateSource(from, kind, stubs, populatedScenarios);

        try (SecureDirectoryStream<Path> parent = SecureFileAccess.openSecureDirectory(target.getParent())) {
            SecureFileAccess.requireAbsent(parent, target.getFileName());
        }
        Path firstAbsent = CatalogFiles.firstAbsentPath(paths.responseRoot(), targetResponses);
        if (!copy) {
            CatalogFiles.checkMoveParents(source, target);
            if (hasResponseBranch) CatalogFiles.checkMoveParents(sourceResponses, firstAbsent);
        }
        if (checkOnly) return;

        StubFileChanges changes = new StubFileChanges();
        try {
            if (copy) {
                Path stagedMain = changes.prepare(target, item -> CatalogFiles.stageDirectoryCopy(source, item));
                if (!populatedScenarios.isEmpty()) {
                    Path stagedResponses = changes.prepare(firstAbsent, item -> copyResponses(
                            item.resolve(firstAbsent.relativize(targetResponses)), sourceResponses, populatedScenarios));
                    changes.moveDirectory(stagedResponses, firstAbsent);
                }
                changes.moveDirectory(stagedMain, target);
            } else {
                if (hasResponseBranch) {
                    moveResponses(changes, sourceResponses, targetResponses, firstAbsent);
                }
                changes.moveDirectory(source, target);
            }
        } catch (IOException | RuntimeException failure) {
            changes.rollback(failure);
            throw failure;
        }
        changes.cleanup(!copy && hasResponseBranch ? sourceResponses.getParent() : null, paths.responseRoot());
    }

    void delete(ScenarioGroupAddress location, ScenarioTreeEntry.Kind kind, StubWorkspace stubs) throws IOException {
        boolean hasResponseBranch = validateDeletion(location, kind, stubs);
        Path source = paths.scenarioTreePath(location);
        Path responses = paths.responseBranch(location);

        StubFileChanges changes = new StubFileChanges();
        try {
            changes.retireDirectory(source);
            if (hasResponseBranch) changes.retireDirectory(responses);
        } catch (IOException | RuntimeException failure) {
            changes.rollback(failure);
            throw failure;
        }
        changes.cleanup(hasResponseBranch ? responses.getParent() : null, paths.responseRoot());
    }

    boolean validateDeletion(ScenarioGroupAddress location, ScenarioTreeEntry.Kind kind, StubWorkspace stubs)
            throws IOException {
        Path source = resolveSource(location, kind);
        boolean hasResponseBranch = validateSource(location, kind, stubs, new ArrayList<>());
        WorkspaceDeletion.validateTree(source);
        if (hasResponseBranch) WorkspaceDeletion.validateTree(paths.responseBranch(location));
        return hasResponseBranch;
    }

    private static void copyResponses(Path target, Path source, List<Path> populatedScenarios) throws IOException {
        for (Path scenario : populatedScenarios) {
            Path destination = target.resolve(source.relativize(scenario));
            Files.createDirectories(destination.getParent());
            CatalogFiles.stageDirectoryCopy(scenario, destination);
        }
    }

    private static void moveResponses(StubFileChanges changes, Path source, Path target, Path firstAbsent)
            throws IOException {
        if (firstAbsent.equals(target)) {
            changes.moveDirectory(source, target);
            return;
        }

        // Keep new parents in staging so rollback never removes pre-existing parents.
        Path suffix = firstAbsent.relativize(target);
        Path staged = changes.prepare(firstAbsent, item -> Files.createDirectories(item.resolve(suffix).getParent()));
        changes.moveDirectory(source, staged.resolve(suffix));
        changes.moveDirectory(staged, firstAbsent);
    }

    static ScenarioGroupAddress parentOf(ScenarioGroupAddress location) {
        String path = location.getPath();
        if (path.isEmpty()) throw invalidPath("The scenario tree root is not an object");
        int separator = path.lastIndexOf('/');
        return new ScenarioGroupAddress(location.getProject(), separator < 0 ? "" : path.substring(0, separator));
    }

    private Path resolveDestination(ScenarioGroupAddress location) throws IOException {
        resolveGroup(parentOf(location));
        return paths.scenarioTreePath(location);
    }

    private Path resolveSource(ScenarioGroupAddress location, ScenarioTreeEntry.Kind expected) throws IOException {
        Path source = resolveDestination(location);
        ScenarioTreeEntry.Kind kind = kindOf(source);
        requireHealthy(kind);
        if (kind != expected) throw invalidPath("Unexpected scenario tree object type");
        return source;
    }

    private Path resolveGroup(ScenarioGroupAddress group) throws IOException {
        Path project = paths.project(group.getProject());
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(project.getParent())) {
            Catalog.requireProject(directory, project.getFileName());
        }

        ScenarioGroupAddress currentGroup = ScenarioGroupAddress.root(group.getProject());
        Path current = paths.scenarioTreePath(currentGroup);
        if (kindOf(current) != GROUP) {
            throw new WorkspaceException(WorkspaceErrorCode.DAMAGED_SCENARIO,
                    "The scenario tree root contains reserved scenario entries");
        }
        checkResponseBranch(currentGroup, GROUP);
        if (group.getPath().isEmpty()) return current;
        for (String part : group.getPath().split("/")) {
            currentGroup = new ScenarioGroupAddress(group.getProject(), currentGroup.childPath(part));
            current = paths.scenarioTreePath(currentGroup);
            ScenarioTreeEntry.Kind kind = kindOf(current);
            requireHealthy(kind);
            if (kind != GROUP) throw invalidPath("Cannot traverse a scenario as a group");
            checkResponseBranch(currentGroup, GROUP);
        }
        return current;
    }

    private void checkResponseBranch(ScenarioGroupAddress location, ScenarioTreeEntry.Kind kind) throws IOException {
        Path branch = paths.responseBranch(location);
        Path marker = branch.getFileSystem().getPath(BODY_FILES);
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(branch)) {
            if (kind == GROUP) {
                if (SecureFileAccess.attributesIfPresent(directory, marker) != null) {
                    throw new WorkspaceException(WorkspaceErrorCode.DAMAGED_SCENARIO,
                            "A scenario group cannot own a response directory");
                }
                return;
            }

            for (Path child : directory) {
                Path name = child.getFileName();
                if (name.equals(marker)) {
                    SecureFileAccess.requireDirectory(directory, name);
                } else if (!name.toString().startsWith(CatalogFiles.TEMPORARY_PREFIX)) {
                    throw new WorkspaceException(WorkspaceErrorCode.DAMAGED_SCENARIO,
                            "A scenario response branch contains unexpected entries outside __files");
                }
            }
        } catch (NoSuchFileException absent) {
            // A scenario or group without bodies may have no response branch.
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
    }

    boolean validateProject(ProjectAddress project, StubWorkspace stubs) throws IOException {
        return validateSource(ScenarioGroupAddress.root(project), GROUP, stubs, new ArrayList<>());
    }

    private boolean validateSource(ScenarioGroupAddress location, ScenarioTreeEntry.Kind kind, StubWorkspace stubs,
                                   List<Path> populatedScenarios) throws IOException {
        Path source = paths.scenarioTreePath(location);
        Path responses = paths.responseBranch(location);
        Set<Path> children = new HashSet<>();
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(source)) {
            for (Path entry : directory) {
                Path name = entry.getFileName();
                if (kind == SCENARIO && name.toString().equals(MAPPINGS)) continue;
                if (kind != GROUP || !ProjectAddress.isValidKey(name.toString())) {
                    throw damagedStructure("Unexpected entry in scenario tree", source.resolve(name));
                }
                SecureFileAccess.requireDirectory(directory, name);
                children.add(name);
                ScenarioGroupAddress child = new ScenarioGroupAddress(
                        location.getProject(), location.childPath(name.toString()));
                Path childPath = paths.scenarioTreePath(child);
                ScenarioTreeEntry.Kind childKind = kindOf(childPath);
                requireHealthy(childKind);
                validateSource(child, childKind, stubs, populatedScenarios);
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }

        if (kind == SCENARIO) {
            ScenarioAddress scenario = new ScenarioAddress(location.getProject(), location.getPath());
            StubTreeInventory inventory = new StubTreeInventory(false);
            inventory.readMappings(paths.mappingsRoot(scenario));
            inventory.checkBodyTree(paths.scenarioResponses(scenario));
            List<String> stubPaths = inventory.stubs();
            for (String path : stubPaths) {
                stubs.readStoredMapping(new StubAddress(scenario, path), null);
            }
            if (!stubPaths.isEmpty()) populatedScenarios.add(responses);
            children.add(responses.getFileSystem().getPath(BODY_FILES));
        }

        return validateResponseEntries(responses, children);
    }

    private static boolean validateResponseEntries(Path branch, Set<Path> expected) throws IOException {
        SecureDirectoryStream<Path> opened;
        try {
            opened = SecureFileAccess.openSecureDirectory(branch);
        } catch (NoSuchFileException absent) {
            return false;
        }
        try (SecureDirectoryStream<Path> directory = opened) {
            for (Path entry : directory) {
                Path name = entry.getFileName();
                if (!expected.contains(name)) {
                    throw damagedStructure("Unowned entry in scenario response tree", branch.resolve(name));
                }
                SecureFileAccess.requireDirectory(directory, name);
            }
            return true;
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
    }

    private static WorkspaceException damagedStructure(String message, Path path) {
        return new WorkspaceException(WorkspaceErrorCode.DAMAGED_SCENARIO, message + " at " + path);
    }

    private static List<ScenarioTreeEntry> children(Path group, String path) throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(group)) {
            return children(directory, path);
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
    }

    private static List<ScenarioTreeEntry> children(SecureDirectoryStream<Path> directory, String path) throws IOException {
        List<ScenarioTreeEntry> result = new ArrayList<>();
        for (Path child : directory) {
            Path name = child.getFileName();
            String component = name.toString();
            if (!ProjectAddress.isValidKey(component)) continue;
            BasicFileAttributes attributes = SecureFileAccess.readAttributes(directory, name);
            if (!attributes.isDirectory()) continue;

            String relativePath = path.isEmpty() ? component : path + "/" + component;
            try (SecureDirectoryStream<Path> nested = directory.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                ScenarioTreeEntry.Kind kind = kindOf(nested, name);
                List<ScenarioTreeEntry> entries = kind == GROUP ? children(nested, relativePath) : List.of();
                result.add(new ScenarioTreeEntry(relativePath, kind, entries));
            }
        }
        result.sort(Comparator.comparing(ScenarioTreeEntry::getPath));
        return result;
    }

    private static ScenarioTreeEntry.Kind kindOf(Path path) throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(path)) {
            return kindOf(directory, path);
        }
    }

    private static ScenarioTreeEntry.Kind kindOf(SecureDirectoryStream<Path> directory, Path path) throws IOException {
        BasicFileAttributes mappings = SecureFileAccess.attributesIfPresent(directory, path.getFileSystem().getPath(MAPPINGS));
        BasicFileAttributes bodies = SecureFileAccess.attributesIfPresent(directory, path.getFileSystem().getPath(BODY_FILES));
        if (bodies != null) return DAMAGED_SCENARIO;
        if (mappings == null) return GROUP;
        return mappings.isDirectory() ? SCENARIO : DAMAGED_SCENARIO;
    }

    private static void requireHealthy(ScenarioTreeEntry.Kind kind) {
        if (kind == DAMAGED_SCENARIO) {
            throw new WorkspaceException(WorkspaceErrorCode.DAMAGED_SCENARIO,
                    "Invalid scenario structure: mappings must be a directory and a local __files entry is incompatible");
        }
    }

    private static WorkspaceException invalidPath(String message) {
        return new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, message);
    }
}
