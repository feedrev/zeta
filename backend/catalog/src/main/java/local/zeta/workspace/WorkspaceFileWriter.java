package local.zeta.workspace;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import java.util.UUID;

import static local.zeta.naming.CatalogNames.TEMPORARY_PREFIX;
import static local.zeta.naming.CatalogNames.TEMPORARY_SUFFIX;

public final class WorkspaceFileWriter {
    private final int maxFileBytes;

    public WorkspaceFileWriter(int maxFileBytes) {
        this.maxFileBytes = maxFileBytes;
    }

    public void validateContent(String content) {
        encodeText(content);
    }

    public int encodedSize(String content) {
        return encodeText(content).remaining();
    }

    public void validateBinarySize(byte[] content) {
        if (content.length > maxFileBytes) throw tooLarge();
    }

    public void writeFileWithOutcome(Path file, String content) throws IOException {
        writeFile(file, encodeText(content));
    }

    public void writeFileWithOutcome(Path file, byte[] content) throws IOException {
        validateBinarySize(content);
        writeFile(file, ByteBuffer.wrap(content));
    }

    private void writeFile(Path file, ByteBuffer bytes) throws IOException {
        boolean published = false;
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(file.getParent())) {
            Path name = file.getFileName();
            SecureFileAccess.requireRegularFile(directory, name);
            // Check file write access without truncation, even when the parent is writable.
            try (SeekableByteChannel ignored = directory.newByteChannel(name,
                    Set.of(StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS))) {
            }
            PosixFileAttributeView original = directory.getFileAttributeView(name,
                    PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
            var permissions = original == null ? null : original.readAttributes().permissions();
            Path temporary = file.getFileSystem().getPath(TEMPORARY_PREFIX + UUID.randomUUID() + TEMPORARY_SUFFIX);
            boolean created = false;
            Object originalKey;
            Object stagedKey;
            try {
                try (SeekableByteChannel output = directory.newByteChannel(temporary,
                        Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS),
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))) {
                    created = true;
                    while (bytes.hasRemaining()) output.write(bytes);
                    if (permissions != null) directory.getFileAttributeView(temporary,
                            PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS).setPermissions(permissions);
                    if (output instanceof FileChannel) ((FileChannel) output).force(true);
                }
                SecureFileAccess.requireRegularFile(directory, name);
                originalKey = SecureFileAccess.readAttributes(directory, name).fileKey();
                stagedKey = SecureFileAccess.readAttributes(directory, temporary).fileKey();
            } catch (IOException | RuntimeException failure) {
                if (created) cleanupTemporary(directory, temporary, failure);
                throw failure;
            }

            try {
                // SecureDirectoryStream.move has ATOMIC_MOVE semantics and uses the open parent.
                directory.move(temporary, directory, name);
            } catch (IOException | RuntimeException failure) {
                ReplacementOutcome outcome = replacementOutcome(directory, temporary, name, originalKey, stagedKey,
                        failure);
                if (outcome == ReplacementOutcome.UNCHANGED) {
                    cleanupTemporary(directory, temporary, failure);
                    throw failure;
                }
                if (outcome == ReplacementOutcome.UNKNOWN) {
                    failure.addSuppressed(new FileSystemException(file.toString(), file.resolveSibling(temporary).toString(),
                            "Could not confirm file replacement. The temporary path was left untouched"));
                }
                throw new WorkspaceWriteException(outcome == ReplacementOutcome.PUBLISHED, failure);
            }
            published = true;
        } catch (IOException | RuntimeException failure) {
            if (published) {
                throw new WorkspaceWriteException(true, failure);
            }
            throw failure;
        }
    }

    private static ReplacementOutcome replacementOutcome(SecureDirectoryStream<Path> directory, Path staged,
                                                          Path target, Object originalKey, Object stagedKey,
                                                          Exception moveFailure) {
        try {
            BasicFileAttributes targetAfter = SecureFileAccess.attributesIfPresent(directory, target);
            BasicFileAttributes stagedAfter = SecureFileAccess.attributesIfPresent(directory, staged);
            if (matchesFile(originalKey, targetAfter) && matchesFile(stagedKey, stagedAfter)) {
                return ReplacementOutcome.UNCHANGED;
            }
            if (stagedAfter == null && matchesFile(stagedKey, targetAfter)) {
                return ReplacementOutcome.PUBLISHED;
            }
        } catch (IOException | RuntimeException inspectionFailure) {
            if (inspectionFailure != moveFailure) moveFailure.addSuppressed(inspectionFailure);
        }
        return ReplacementOutcome.UNKNOWN;
    }

    private static void cleanupTemporary(SecureDirectoryStream<Path> directory, Path temporary, Exception failure) {
        try {
            directory.deleteFile(temporary);
        } catch (IOException | RuntimeException cleanupFailure) {
            if (cleanupFailure != failure) failure.addSuppressed(cleanupFailure);
        }
    }

    private enum ReplacementOutcome {
        UNCHANGED, PUBLISHED, UNKNOWN
    }

    private static boolean matchesFile(Object fileKey, BasicFileAttributes attributes) {
        return fileKey != null && attributes != null && attributes.isRegularFile()
                && fileKey.equals(attributes.fileKey());
    }

    private ByteBuffer encodeText(String content) {
        WorkspaceText.validate(content);
        if (content.length() > maxFileBytes) throw tooLarge();
        ByteBuffer bytes;
        try {
            bytes = StandardCharsets.UTF_8.newEncoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .encode(CharBuffer.wrap(content));
        } catch (CharacterCodingException failure) {
            throw new WorkspaceException(WorkspaceErrorCode.UNSUPPORTED_TEXT, "The content is not valid UTF-8 text", failure);
        }
        if (bytes.remaining() > maxFileBytes) throw tooLarge();
        return bytes;
    }

    private static WorkspaceException tooLarge() {
        return new WorkspaceException(WorkspaceErrorCode.FILE_TOO_LARGE, "The file exceeds the configured size limit");
    }
}
