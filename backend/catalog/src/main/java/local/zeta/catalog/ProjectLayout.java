package local.zeta.catalog;

import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;

import static local.zeta.naming.CatalogNames.LIBRARY;
import static local.zeta.naming.CatalogNames.SCENARIOS;

final class ProjectLayout {
    private ProjectLayout() {}

    static void initialize(Path staging) throws IOException {
        Files.createDirectory(staging.resolve(SCENARIOS));
        Files.createDirectory(staging.resolve(LIBRARY));
    }

    static void requireProject(SecureDirectoryStream<Path> directory, Path name) throws IOException {
        SecureFileAccess.requireDirectory(directory, name);
        try (SecureDirectoryStream<Path> project = directory.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
            SecureFileAccess.requireDirectory(project, name.getFileSystem().getPath(SCENARIOS));
            SecureFileAccess.requireDirectory(project, name.getFileSystem().getPath(LIBRARY));
        }
    }

    static void validateProjectRoot(Path root, Path source) throws IOException {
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
    }
}
