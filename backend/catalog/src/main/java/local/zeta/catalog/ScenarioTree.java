package local.zeta.catalog;

import local.zeta.workspace.SecureFileAccess;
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
import java.util.List;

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
        return children(resolveGroup(group), group.getPath(), false);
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
                  boolean copy) throws IOException {
        if (!from.getProject().equals(to.getProject())) {
            throw invalidPath("Scenario objects can only be transferred within a project");
        }
        Path source = resolveSource(from, kind);
        Path target = resolveDestination(to);
        if (!source.equals(target) && target.startsWith(source)) {
            throw invalidPath("A group cannot be transferred into its own subtree");
        }
        if (copy) {
            CatalogFiles.copyDirectory(source, target);
        } else {
            CatalogFiles.moveDirectory(source, target);
        }
    }

    void delete(ScenarioGroupAddress location, ScenarioTreeEntry.Kind kind) throws IOException {
        CatalogFiles.deleteDirectory(resolveSource(location, kind));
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
        if (kind == GROUP) children(source, location.getPath(), true);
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

    private static List<ScenarioTreeEntry> children(Path group, String path, boolean validate) throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(group)) {
            return children(directory, path, validate);
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
    }

    private static List<ScenarioTreeEntry> children(SecureDirectoryStream<Path> directory, String path,
                                                      boolean validate) throws IOException {
        List<ScenarioTreeEntry> result = new ArrayList<>();
        for (Path child : directory) {
            Path name = child.getFileName();
            String component = name.toString();
            if (component.startsWith(CatalogFiles.TEMPORARY_PREFIX)
                    || (!validate && !ProjectAddress.isValidKey(component))) continue;
            BasicFileAttributes attributes = SecureFileAccess.readAttributes(directory, name);
            if (validate && attributes.isSymbolicLink()) {
                throw new WorkspaceException(WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
            }
            if (!attributes.isDirectory()) continue;

            String relativePath = path.isEmpty() ? component : path + "/" + component;
            try (SecureDirectoryStream<Path> nested = directory.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                ScenarioTreeEntry.Kind kind = kindOf(nested, name);
                if (validate) requireHealthy(kind);
                List<ScenarioTreeEntry> entries = kind == GROUP ? children(nested, relativePath, validate) : List.of();
                if (!validate) result.add(new ScenarioTreeEntry(relativePath, kind, entries));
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
