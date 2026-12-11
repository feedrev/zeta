package local.zeta.runtime;

import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceDeletion;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;
import local.zeta.workspace.WorkspaceFileWriter;
import local.zeta.workspace.WorkspacePaths;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.AccessMode;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Owns disposable response files. The caller serializes operations and decides when rules no longer need them. */
final class RuntimeResponseFiles {
    private static final String WORK_ROOT = "zeta-runtime";
    private static final String ACTIVATION_PREFIX = "activation-";
    private static final Pattern ACTIVATION_NAME = Pattern.compile(
            ACTIVATION_PREFIX + "[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final FileAttribute<Set<PosixFilePermission>> DIRECTORY_PERMISSIONS =
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"));
    private static final FileAttribute<Set<PosixFilePermission>> FILE_PERMISSIONS =
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
    private static final Set<OpenOption> CREATE_FILE =
            Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);

    private final Path wireMockFilesRoot;
    private final Path workRoot;
    private final int maxFileBytes;
    private final WorkspaceFileWriter fileWriter;
    private boolean initialized;

    RuntimeResponseFiles(Path wireMockFilesRoot, int maxFileBytes) {
        if (wireMockFilesRoot == null || !wireMockFilesRoot.isAbsolute()) {
            throw new IllegalArgumentException("The WireMock files root must be an absolute path");
        }
        for (Path part : wireMockFilesRoot) {
            if (part.toString().equals("..")) {
                throw new IllegalArgumentException("The WireMock files root cannot contain parent path components");
            }
        }
        if (maxFileBytes < 1) {
            throw new IllegalArgumentException("The file size limit must be positive");
        }
        this.wireMockFilesRoot = wireMockFilesRoot.normalize();
        this.workRoot = this.wireMockFilesRoot.resolve(WORK_ROOT);
        this.maxFileBytes = maxFileBytes;
        this.fileWriter = new WorkspaceFileWriter(maxFileBytes);
    }

    /** Call during startup, before any rules use this file tree. */
    void initializeAtStartup() throws IOException {
        if (initialized) {
            throw new IllegalStateException("Runtime response files are already initialized");
        }
        try (SecureDirectoryStream<Path> files = SecureFileAccess.openSecureDirectory(wireMockFilesRoot)) {
            requireDirectoryAccess(wireMockFilesRoot);
            ensureDirectory(files, workRoot);
            requireDirectoryAccess(workRoot);
        }
        cleanPreviousActivations();
        initialized = true;
    }

    ActivationDirectory createActivation() throws IOException {
        requireInitialized();
        try (SecureDirectoryStream<Path> root = SecureFileAccess.openSecureDirectory(workRoot)) {
            while (true) {
                Path target = workRoot.resolve(ACTIVATION_PREFIX + UUID.randomUUID());
                try {
                    Files.createDirectory(target, DIRECTORY_PERMISSIONS);
                } catch (FileAlreadyExistsException collision) {
                    continue;
                }
                SecureFileAccess.requireDirectory(root, target.getFileName());
                return new ActivationDirectory(this, target.getFileName());
            }
        }
    }

    String writeNew(ActivationDirectory activation, String relativeName, byte[] body) throws IOException {
        Path activationRoot = writableActivationRoot(activation);
        Path file = responsePath(activationRoot, relativeName);
        checkSize(body);
        createParents(activationRoot, file.getParent());
        try (SecureDirectoryStream<Path> parent = SecureFileAccess.openSecureDirectory(file.getParent())) {
            Path name = file.getFileName();
            SecureFileAccess.requireAbsent(parent, name);
            try (SeekableByteChannel output = parent.newByteChannel(name, CREATE_FILE, FILE_PERMISSIONS)) {
                ByteBuffer bytes = ByteBuffer.wrap(body);
                while (bytes.hasRemaining()) {
                    output.write(bytes);
                }
            }
        }
        return WorkspacePaths.slashPath(wireMockFilesRoot.relativize(file));
    }

    void replace(ActivationDirectory activation, String relativeName, byte[] body) throws IOException {
        Path file = responsePath(writableActivationRoot(activation), relativeName);
        fileWriter.writeFile(file, Objects.requireNonNull(body, "body"));
    }

    void delete(ActivationDirectory activation) {
        requireOwnedActivation(activation);
        if (activation.deleted) {
            return;
        }
        try (SecureDirectoryStream<Path> root = SecureFileAccess.openSecureDirectory(workRoot)) {
            deleteActivationDirectory(root, activation.name);
        } catch (IOException | WorkspaceException failure) {
            throw cleanupFailure("Unable to remove the activation directory", failure);
        }
        activation.deleted = true;
    }

    private void cleanPreviousActivations() {
        try (SecureDirectoryStream<Path> root = SecureFileAccess.openSecureDirectory(workRoot)) {
            List<Path> previousActivations = new ArrayList<>();
            for (Path entry : root) {
                Path name = entry.getFileName();
                if (ACTIVATION_NAME.matcher(name.toString()).matches()) {
                    previousActivations.add(name);
                }
            }
            for (Path name : previousActivations) {
                deleteActivationDirectory(root, name);
            }
        } catch (DirectoryIteratorException failure) {
            throw cleanupFailure("Unable to list previous activation directories", failure.getCause());
        } catch (IOException | WorkspaceException failure) {
            throw cleanupFailure("Unable to clean previous activation directories", failure);
        }
    }

    // Names come only from the startup scan or a descriptor created by this component.
    private void deleteActivationDirectory(SecureDirectoryStream<Path> root, Path name) throws IOException {
        if (SecureFileAccess.attributesIfPresent(root, name) == null) {
            return;
        }
        SecureFileAccess.requireDirectory(root, name);
        Path directory = workRoot.resolve(name);
        WorkspaceDeletion.validateTree(directory);
        WorkspaceDeletion.deleteTree(directory);
    }

    private Path writableActivationRoot(ActivationDirectory activation) {
        requireOwnedActivation(activation);
        if (activation.deleted) {
            throw new IllegalStateException("The activation directory was already removed");
        }
        return workRoot.resolve(activation.name);
    }

    private void requireOwnedActivation(ActivationDirectory activation) {
        requireInitialized();
        if (activation == null || activation.owner != this) {
            throw new IllegalArgumentException("An activation directory owned by this component is required");
        }
    }

    private void requireInitialized() {
        if (!initialized) {
            throw new IllegalStateException("Runtime response files have not been initialized");
        }
    }

    private static Path responsePath(Path activationRoot, String relativeName) {
        Path target = WorkspacePaths.targetPath(activationRoot, relativeName, false);
        Path relative = activationRoot.relativize(target);
        if (target.equals(activationRoot) || !WorkspacePaths.slashPath(relative).equals(relativeName)) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Expected a canonical relative response path");
        }
        for (Path part : relative) {
            String name = part.toString();
            if (name.isBlank() || name.startsWith(".zeta-") || name.equals("mappings")
                    || name.equals("__files") || name.contains("{{")) {
                throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Invalid response path component");
            }
        }
        return target;
    }

    private void checkSize(byte[] body) {
        if (Objects.requireNonNull(body, "body").length > maxFileBytes) {
            throw new WorkspaceException(WorkspaceErrorCode.FILE_TOO_LARGE, "The file exceeds the configured size limit");
        }
    }

    private static void createParents(Path activationRoot, Path parent) throws IOException {
        Path current = activationRoot;
        if (current.equals(parent)) {
            return;
        }
        for (Path part : activationRoot.relativize(parent)) {
            Path child = current.resolve(part);
            try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(current)) {
                ensureDirectory(directory, child);
            }
            current = child;
        }
    }

    private static void ensureDirectory(SecureDirectoryStream<Path> parent, Path target) throws IOException {
        Path name = target.getFileName();
        if (SecureFileAccess.attributesIfPresent(parent, name) == null) {
            // SecureDirectoryStream has no mkdir. Runtime has sole write access to this tree.
            Files.createDirectory(target, DIRECTORY_PERMISSIONS);
        }
        SecureFileAccess.requireDirectory(parent, name);
    }

    private static void requireDirectoryAccess(Path directory) throws IOException {
        directory.getFileSystem().provider().checkAccess(directory, AccessMode.READ, AccessMode.WRITE, AccessMode.EXECUTE);
    }

    private static WorkspaceException cleanupFailure(String message, Exception failure) {
        return new WorkspaceException(WorkspaceErrorCode.CLEANUP_FAILED, message, failure);
    }

    static final class ActivationDirectory {
        private final RuntimeResponseFiles owner;
        private final Path name;
        private boolean deleted;

        private ActivationDirectory(RuntimeResponseFiles owner, Path name) {
            this.owner = owner;
            this.name = name;
        }
    }
}
