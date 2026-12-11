package local.zeta.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

public class WorkspaceReader {
    public static List<FileTreeEntry> readTree(WorkspaceArea area) {
        try {
            Path root = WorkspacePaths.resolve(area.getRoot(), "", true);
            try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(root)) {
                return readTree(area, root, directory, new HashSet<>());
            }
        } catch (DirectoryIteratorException failure) {
            throw WorkspaceException.fromIOException(failure.getCause());
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
    }

    public static String readFile(WorkspaceArea area, String relativePath, int maxFileBytes) {
        try {
            Path file = WorkspacePaths.resolve(area.getRoot(), relativePath, false);
            return readFile(file, maxFileBytes);
        } catch (IOException failure) {
            throw WorkspaceException.fromIOException(failure);
        }
    }

    public static String readFile(Path file, int maxFileBytes) throws IOException {
        return readFile(file, maxFileBytes, null);
    }

    public static String readFile(Path file, int maxFileBytes, ScenarioMappingBudget budget) throws IOException {
        return decodeText(readFileBytes(file, maxFileBytes, budget));
    }

    public static byte[] readFileBytes(Path file, int maxFileBytes) throws IOException {
        return readFileBytes(file, maxFileBytes, null);
    }

    public static byte[] readFileBytes(Path file, int maxFileBytes, ScenarioMappingBudget budget) throws IOException {
        if (file.getParent() == null)
            throw failure(WorkspaceErrorCode.NOT_FILE, "The requested object is not a regular file");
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
        if (size > maxFileBytes) throw tooLarge();
    }

    public static WorkspaceException tooLarge() {
        return failure(WorkspaceErrorCode.FILE_TOO_LARGE, "The file exceeds the configured size limit");
    }

    public static String readText(InputStream input, int maxFileBytes) throws IOException {
        return readText(input, maxFileBytes, null);
    }

    public static String readText(InputStream input, int maxFileBytes, ScenarioMappingBudget budget) throws IOException {
        return decodeText(readBytes(input, maxFileBytes, budget));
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

    private static List<FileTreeEntry> readTree(
            WorkspaceArea area,
            Path path,
            SecureDirectoryStream<Path> directory,
            Set<Object> ancestors
    ) throws IOException {
        Object key = directory.getFileAttributeView(BasicFileAttributeView.class).readAttributes().fileKey();

        if (key != null && !ancestors.add(key)) {
            throw failure(WorkspaceErrorCode.FORBIDDEN_PATH, "Recursive directory cycles are not allowed");
        }

        try {
            List<FileTreeEntry> entries = new ArrayList<>();

            for (Path child : directory) {
                Path name = child.getFileName();
                BasicFileAttributes attributes = directory.getFileAttributeView(
                                name,
                                BasicFileAttributeView.class,
                                LinkOption.NOFOLLOW_LINKS)
                        .readAttributes();

                if (attributes.isSymbolicLink()) {
                    throw failure(WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
                }

                if (attributes.isDirectory()) {
                    Path childPath = path.resolve(name);
                    try (SecureDirectoryStream<Path> nested = directory.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                        List<FileTreeEntry> children = readTree(area, childPath, nested, ancestors);
                        entries.add(FileTreeEntry.directory(name.toString(), children,
                                isScenario(area, childPath, children)));
                    }
                } else if (attributes.isRegularFile()) {
                    entries.add(FileTreeEntry.file(name.toString()));
                } else {
                    throw failure(WorkspaceErrorCode.NOT_FILE, "Workspace contains an unsupported filesystem object");
                }
            }

            entries.sort(Comparator.comparing(FileTreeEntry::getType)
                    .thenComparing(FileTreeEntry::getName));
            return entries;
        } finally {
            if (key != null) ancestors.remove(key);
        }
    }

    private static boolean isScenario(WorkspaceArea area, Path directory, List<FileTreeEntry> children) {
        if (!area.isScenario()) return false;
        return ScenarioPaths.isScenarioLocation(area.getRoot(), directory) && children.stream().anyMatch(child -> child.getName().equals("mappings")
                && child.getType().equals("directory"));
    }

    public static WorkspaceException failure(WorkspaceErrorCode problem, String message) {
        return new WorkspaceException(problem, message);
    }

    public static WorkspaceException ioFailure(IOException failure) {
        return WorkspaceException.fromIOException(failure);
    }
}
