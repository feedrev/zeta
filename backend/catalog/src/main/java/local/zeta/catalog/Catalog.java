package local.zeta.catalog;

import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceDeletion;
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
import java.util.UUID;

/** Project operations for a dedicated root managed by one Catalog instance. */
public final class Catalog {
    private static final String SCENARIOS = "scenarios";
    private static final String LIBRARY = "library";
    private static final String TEMPORARY_PREFIX = ".zeta-";
    private final Path root;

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
        Path name = projectPath(project).getFileName();
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(root)) {
            SecureFileAccess.requireAbsent(directory, name);
            Path staging = Files.createTempDirectory(root, TEMPORARY_PREFIX);
            try {
                Files.createDirectory(staging.resolve(SCENARIOS));
                Files.createDirectory(staging.resolve(LIBRARY));
                directory.move(staging.getFileName(), directory, name);
            } catch (IOException | RuntimeException failure) {
                rollbackCreation(staging, failure);
                throw failure;
            }
        } catch (IOException failure) {
            throw mutationFailure(failure);
        }
        return project;
    }

    public synchronized ProjectAddress renameProject(ProjectAddress project, ProjectAddress destination) {
        Path source = projectPath(project).getFileName();
        Path target = projectPath(destination).getFileName();
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(root)) {
            requireProject(directory, source);
            SecureFileAccess.requireAbsent(directory, target);
            directory.move(source, directory, target);
        } catch (IOException failure) {
            throw mutationFailure(failure);
        }
        return destination;
    }

    public synchronized void deleteProject(ProjectAddress project) {
        Path source = projectPath(project);
        Path staging = root.resolve(TEMPORARY_PREFIX + UUID.randomUUID());
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(root)) {
            requireProject(directory, source.getFileName());
            WorkspaceDeletion.validateTree(source);
            SecureFileAccess.requireAbsent(directory, staging.getFileName());
            directory.move(source.getFileName(), directory, staging.getFileName());
        } catch (IOException failure) {
            throw mutationFailure(failure);
        }

        try {
            WorkspaceDeletion.deleteTree(staging);
        } catch (IOException | RuntimeException failure) {
            throw new WorkspaceException(WorkspaceErrorCode.CLEANUP_FAILED,
                    "The project was removed, but cleanup of its temporary directory failed", failure);
        }
    }

    private Path projectPath(ProjectAddress project) {
        return WorkspacePaths.targetPath(root, Objects.requireNonNull(project, "project").getKey(), false);
    }

    private static void requireProject(SecureDirectoryStream<Path> directory, Path name) throws IOException {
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

    private static void rollbackCreation(Path staging, Throwable failure) {
        try {
            WorkspaceDeletion.deleteTree(staging);
        } catch (IOException | RuntimeException cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
            throw new WorkspaceException(WorkspaceErrorCode.ROLLBACK_FAILED,
                    "Project creation failed and its temporary directory could not be removed", failure);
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
