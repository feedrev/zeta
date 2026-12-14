package local.zeta.catalog;

import local.zeta.catalog.address.ProjectAddress;
import local.zeta.naming.CatalogNames;
import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceDeletion;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class ProjectOperations {
    private final CatalogPaths paths;
    private final ScenarioTree scenarios;

    ProjectOperations(CatalogPaths paths, ScenarioTree scenarios) {
        this.paths = paths;
        this.scenarios = scenarios;
    }

    List<ProjectAddress> list() throws IOException {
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
            throw failure.getCause();
        }
        projects.sort(Comparator.comparing(ProjectAddress::getKey));
        return List.copyOf(projects);
    }

    ProjectAddress create(ProjectAddress project) throws IOException {
        CatalogFiles.firstAbsentPath(paths.responseRoot(), paths.projectResponses(project));
        CatalogFiles.publishDirectory(paths.project(project), ProjectLayout::initialize);
        return project;
    }

    ProjectAddress rename(ProjectAddress project, ProjectAddress destination) throws IOException {
        Path source = paths.project(project);
        Path target = paths.project(destination);
        Path responses = paths.projectResponses(project);
        Path targetResponses = paths.projectResponses(destination);
        boolean hasResponses = checkRename(project, destination);

        CatalogFileChanges changes = new CatalogFileChanges();
        try {
            if (hasResponses) changes.moveDirectory(responses, targetResponses);
            changes.moveDirectory(source, target);
        } catch (IOException | RuntimeException failure) {
            changes.rollback(failure);
            throw failure;
        }
        return destination;
    }

    void delete(ProjectAddress project) throws IOException {
        Path source = paths.project(project);
        Path responses = paths.projectResponses(project);
        boolean hasResponses = checkDeletion(project);

        CatalogFileChanges changes = new CatalogFileChanges();
        try {
            changes.retireDirectory(source);
            if (hasResponses) changes.retireDirectory(responses);
        } catch (IOException | RuntimeException failure) {
            changes.rollback(failure);
            throw failure;
        }
        changes.cleanup(null, paths.responseRoot());
    }

    boolean checkRename(ProjectAddress project, ProjectAddress destination) throws IOException {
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

    boolean checkDeletion(ProjectAddress project) throws IOException {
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
}
