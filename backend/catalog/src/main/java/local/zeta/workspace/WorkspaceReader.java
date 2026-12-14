package local.zeta.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.util.Set;

public class WorkspaceReader {
    public static String readFile(Path file, int maxFileBytes) throws IOException {
        return readFile(file, maxFileBytes, null);
    }

    public static String readFile(Path file, int maxFileBytes, ScenarioMappingBudget budget) throws IOException {
        return decodeText(readFileBytes(file, maxFileBytes, budget));
    }

    public static byte[] readFileBytes(Path file, int maxFileBytes) throws IOException {
        return readFileBytes(file, maxFileBytes, null);
    }

    private static byte[] readFileBytes(Path file, int maxFileBytes, ScenarioMappingBudget budget) throws IOException {
        if (file.getParent() == null)
            throw new WorkspaceException(WorkspaceErrorCode.NOT_FILE, "The requested object is not a regular file");
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(file.getParent())) {
            Path name = file.getFileName();
            SecureFileAccess.requireRegularFile(directory, name);
            long size = SecureFileAccess.readAttributes(directory, name).size();
            checkFileSize(size, maxFileBytes);
            if (budget != null) budget.checkSize(size);
            try (InputStream input = Channels.newInputStream(directory.newByteChannel(name,
                    Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)))) {
                return readBytes(input, maxFileBytes, budget);
            }
        }
    }

    public static void checkReadableFileSize(Path file, int maxFileBytes, ScenarioMappingBudget budget)
            throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(file.getParent())) {
            Path name = file.getFileName();
            SecureFileAccess.requireRegularFile(directory, name);
            try (SeekableByteChannel channel = directory.newByteChannel(name,
                    Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
                long size = channel.size();
                checkFileSize(size, maxFileBytes);
                budget.consume(size);
            }
        }
    }

    private static void checkFileSize(long size, int maxFileBytes) {
        if (size > maxFileBytes) {
            throw new WorkspaceException(WorkspaceErrorCode.FILE_TOO_LARGE, "The file exceeds the configured size limit");
        }
    }

    private static byte[] readBytes(InputStream input, int maxFileBytes, ScenarioMappingBudget budget) throws IOException {
        // Read at most the remaining allowance plus one byte, even if the file grows.
        int limit = budget == null ? maxFileBytes : (int) Math.min(maxFileBytes, budget.remainingBytes());
        byte[] bytes = input.readNBytes(limit + 1);
        checkFileSize(bytes.length, maxFileBytes);
        if (budget != null) budget.consume(bytes.length);
        return bytes;
    }

    private static String decodeText(byte[] bytes) {
        String content;
        try {
            content = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException failure) {
            throw new WorkspaceException(WorkspaceErrorCode.UNSUPPORTED_TEXT, "The file is not valid UTF-8 text", failure);
        }
        WorkspaceText.validate(content);
        return content;
    }
}
