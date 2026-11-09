package local.zeta.workspace;

import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Set;

public final class ResponseWorkspace {
    private final Path responsesRoot;
    private final WorkspaceFileWriter fileWriter;
    private final int maxFileBytes;

    public ResponseWorkspace(Path responsesRoot, WorkspaceFileWriter fileWriter, int maxFileBytes) {
        this.responsesRoot = responsesRoot;
        this.fileWriter = fileWriter;
        this.maxFileBytes = maxFileBytes;
    }

    public List<FileTreeEntry> readResponseTree() {
        return WorkspaceReader.readTree(WorkspaceArea.responses(responsesRoot));
    }

    public String readResponseFile(String relativePath) {
        return WorkspaceReader.readFile(WorkspaceArea.responses(responsesRoot), relativePath, maxFileBytes);
    }

    public void writeResponseFile(String relativePath, String content) throws IOException {
        fileWriter.writeFile(WorkspaceArea.responses(responsesRoot), relativePath, content);
    }

    public void createResponseObject(String relativePath, boolean directory) throws IOException {
        WorkspaceArea area = WorkspaceArea.responses(responsesRoot);
        Path target = WorkspacePaths.targetPath(area.getRoot(), relativePath, false);
        for (String part : relativePath.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..")) {
                throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "A non-empty object name is required in every path component");
            }
        }
        SecureFileAccess.checkedAttributes(target.getParent());
        try (SecureDirectoryStream<Path> parent = SecureFileAccess.openSecureDirectory(target.getParent())) {
            Path name = target.getFileName();
            SecureFileAccess.requireAbsent(parent, name);
            if (directory) {
                // External parent replacement after validation is outside the MVP guarantees.
                Files.createDirectory(target);
            } else {
                try (SeekableByteChannel ignored = parent.newByteChannel(name,
                        Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS))) {
                    // CREATE_NEW publishes a complete empty file in one filesystem operation.
                }
            }
        }
    }

    public String renameResponseObject(String relativePath, String newName) throws IOException {
        WorkspaceArea area = WorkspaceArea.responses(responsesRoot);

        Path source = WorkspacePaths.targetPath(area.getRoot(), relativePath, false);
        for (String part : relativePath.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..")) {
                throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "A non-empty object name is required in every path component");
            }
        }
        if (newName == null || newName.isBlank() || newName.equals(".") || newName.equals("..")
                || newName.indexOf('/') >= 0 || newName.indexOf('\\') >= 0
                || newName.matches("^[A-Za-z]:.*") || newName.chars().anyMatch(Character::isISOControl)) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "The new name must be one non-empty path component");
        }
        Path target;
        try {
            target = source.resolveSibling(newName);
        } catch (InvalidPathException invalid) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Invalid object name", invalid);
        }
        try (SecureDirectoryStream<Path> parent = SecureFileAccess.openSecureDirectory(source.getParent())) {
            BasicFileAttributes attributes = parent.getFileAttributeView(source.getFileName(),
                    BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS).readAttributes();
            if (attributes.isSymbolicLink()) {
                throw new WorkspaceException(WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
            }
            if (!attributes.isRegularFile() && !attributes.isDirectory()) {
                throw new WorkspaceException(WorkspaceErrorCode.NOT_FILE, "The requested object is not a regular file or directory");
            }
            SecureFileAccess.requireAbsent(parent, target.getFileName());
            // The Workspace lock protects API conflicts; external target creation can still race this move.
            parent.move(source.getFileName(), parent, target.getFileName());
        }
        return WorkspaceArea.responses(responsesRoot).getRoot().relativize(target).toString();
    }

    public void deleteResponseObject(String relativePath) throws IOException {
        WorkspaceArea area = WorkspaceArea.responses(responsesRoot);
        Path target = WorkspaceDeletion.targetForDeletion(area, relativePath);
        SecureFileAccess.checkedAttributes(target);
        WorkspaceDeletion.validateTree(target);
        WorkspaceDeletion.deleteTree(target);
    }
}