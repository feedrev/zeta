package local.zeta.catalog;

import local.zeta.catalog.mapping.CatalogMapping;
import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;
import local.zeta.workspace.WorkspaceFileWriter;
import local.zeta.workspace.WorkspacePaths;
import local.zeta.workspace.WorkspaceReader;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class StubWorkspace {
    private static final String MAPPING_SUFFIX = ".json";
    private static final String BODY_SUFFIX = ".body";
    private static final Set<StandardOpenOption> CREATE_FILE = Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);

    private final ScenarioTree scenarios;
    private final WorkspaceFileWriter writer;
    private final int maxFileBytes;

    StubWorkspace(ScenarioTree scenarios, int maxFileBytes) {
        this.scenarios = scenarios;
        this.writer = new WorkspaceFileWriter(maxFileBytes);
        this.maxFileBytes = maxFileBytes;
    }

    List<StubTreeEntry> list(StubGroupAddress group) throws IOException {
        Path mappings = mappingsRoot(scenarios.resolveScenario(group.getScenario()));
        Path path = WorkspacePaths.targetPath(mappings, group.getPath(), true);
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(path)) {
            return list(directory, group.getPath());
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
    }

    void createGroup(StubGroupAddress group) throws IOException {
        Path scenario = scenarios.resolveScenario(group.getScenario());
        Path target = WorkspacePaths.targetPath(mappingsRoot(scenario), group.getPath(), false);
        try (SecureDirectoryStream<Path> parent = SecureFileAccess.openSecureDirectory(target.getParent())) {
            Path name = target.getFileName();
            SecureFileAccess.requireAbsent(parent, name);
            SecureFileAccess.requireAbsent(parent, siblingName(name, name + MAPPING_SUFFIX));
        }
        Path responseRoot = bodyRoot(scenario);
        Path mirror = WorkspacePaths.targetPath(responseRoot, group.getPath(), false);
        firstAbsentPath(responseRoot, mirror);
        CatalogFiles.publishDirectory(target, staging -> {});
    }

    void createStub(StubAddress stub) throws IOException {
        Path scenario = scenarios.resolveScenario(stub.getScenario());
        Path mapping = mappingFile(scenario, stub);
        Path responseRoot = bodyRoot(scenario);
        Path body = bodyFile(scenario, stub);
        String initial = CatalogMapping.initial(bodyFileName(stub));
        writer.validateContent(initial);

        try (SecureDirectoryStream<Path> mappings = SecureFileAccess.openSecureDirectory(mapping.getParent())) {
            Path name = mapping.getFileName();
            String stubName = withoutSuffix(name.toString(), MAPPING_SUFFIX);
            SecureFileAccess.requireAbsent(mappings, siblingName(name, stubName));
            SecureFileAccess.requireAbsent(mappings, name);
            BasicFileAttributes bodyGroup = SecureFileAccess.attributesIfPresent(
                    mappings, siblingName(name, stubName + BODY_SUFFIX));
            if (bodyGroup != null && bodyGroup.isDirectory()) {
                throw new WorkspaceException(WorkspaceErrorCode.ALREADY_EXISTS,
                        "The response path is reserved by a stub group");
            }
            Path bodyTarget = firstAbsentPath(responseRoot, body);
            publishStub(mappings, mapping, initial, body, bodyTarget);
        }
    }

    String readMapping(StubAddress stub) throws IOException {
        return readStoredMapping(scenarios.resolveScenario(stub.getScenario()), stub);
    }

    void saveMapping(StubAddress stub, String text) throws IOException {
        Path scenario = scenarios.resolveScenario(stub.getScenario());
        readStoredMapping(scenario, stub);
        writer.validateContent(text);
        CatalogMapping.validate(text, bodyFileName(stub));
        writer.writeFile(mappingFile(scenario, stub), text);
    }

    byte[] readBody(StubAddress stub) throws IOException {
        Path scenario = scenarios.resolveScenario(stub.getScenario());
        readStoredMapping(scenario, stub);
        return WorkspaceReader.readFileBytes(bodyFile(scenario, stub), maxFileBytes);
    }

    void saveBody(StubAddress stub, byte[] bytes) throws IOException {
        Path scenario = scenarios.resolveScenario(stub.getScenario());
        readStoredMapping(scenario, stub);
        writer.writeFile(bodyFile(scenario, stub), bytes);
    }

    private String readStoredMapping(Path scenario, StubAddress stub) throws IOException {
        String text = WorkspaceReader.readFile(mappingFile(scenario, stub), maxFileBytes);
        try {
            CatalogMapping.validate(text, bodyFileName(stub));
        } catch (WorkspaceException failure) {
            throw damagedStub("The stored mapping violates the rules for a managed response", failure);
        }
        requireBody(bodyFile(scenario, stub));
        return text;
    }

    private static void requireBody(Path body) throws IOException {
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(body.getParent())) {
            SecureFileAccess.requireRegularFile(directory, body.getFileName());
        } catch (NoSuchFileException | NotDirectoryException failure) {
            throw damagedStub("The stub's response file is missing or invalid", failure);
        } catch (WorkspaceException failure) {
            if (failure.getProblem() == WorkspaceErrorCode.NOT_FILE
                    || failure.getProblem() == WorkspaceErrorCode.FORBIDDEN_PATH) {
                throw damagedStub("The stub's response file is missing or invalid", failure);
            }
            throw failure;
        }
    }

    private static void publishStub(SecureDirectoryStream<Path> mappings, Path mapping, String initial,
                                    Path body, Path bodyTarget) throws IOException {
        Path temporaryName = siblingName(mapping, CatalogFiles.TEMPORARY_PREFIX + UUID.randomUUID() + ".tmp");
        Path stagedMapping = null;
        Path publishedBody = null;
        try {
            try (SeekableByteChannel output = mappings.newByteChannel(temporaryName, CREATE_FILE)) {
                stagedMapping = mapping.resolveSibling(temporaryName);
                ByteBuffer bytes = StandardCharsets.UTF_8.encode(initial);
                while (bytes.hasRemaining()) output.write(bytes);
                if (output instanceof FileChannel) ((FileChannel) output).force(true);
            }
            publishBody(body, bodyTarget);
            publishedBody = bodyTarget;
            SecureFileAccess.requireAbsent(mappings, mapping.getFileName());
            mappings.move(temporaryName, mappings, mapping.getFileName());
        } catch (IOException | RuntimeException failure) {
            CatalogFiles.rollbackCreation(failure, publishedBody, stagedMapping);
            throw failure;
        }
    }

    private static void publishBody(Path body, Path target) throws IOException {
        if (target.equals(body)) {
            try (SecureDirectoryStream<Path> responses = SecureFileAccess.openSecureDirectory(body.getParent());
                 SeekableByteChannel ignored = responses.newByteChannel(body.getFileName(), CREATE_FILE)) {
                // CREATE_NEW publishes the complete empty body in a single operation.
            }
            return;
        }
        CatalogFiles.publishDirectory(target, staging -> {
            Path file = staging.resolve(target.relativize(body));
            Files.createDirectories(file.getParent());
            Files.createFile(file);
        });
    }

    /** Finds the first path that needs publication, rejecting any collision before staging. */
    private static Path firstAbsentPath(Path root, Path target) throws IOException {
        Path parent = root;
        for (Path name : root.relativize(target)) {
            Path current = parent.resolve(name);
            try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(parent)) {
                if (current.equals(target)) {
                    SecureFileAccess.requireAbsent(directory, name);
                    return current;
                }
                if (SecureFileAccess.attributesIfPresent(directory, name) == null) return current;
                SecureFileAccess.requireDirectory(directory, name);
            }
            parent = current;
        }
        throw new IllegalArgumentException("Expected a path below the response root");
    }

    private static List<StubTreeEntry> list(SecureDirectoryStream<Path> directory, String prefix) throws IOException {
        List<StubTreeEntry> entries = new ArrayList<>();
        for (Path child : directory) {
            Path name = child.getFileName();
            String fileName = name.toString();
            if (!StubGroupAddress.isValidName(fileName)) continue;
            BasicFileAttributes attributes = SecureFileAccess.readAttributes(directory, name);
            if (attributes.isDirectory()) {
                String group = childPath(prefix, fileName);
                try (SecureDirectoryStream<Path> nested = directory.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                    entries.add(new StubTreeEntry(group, StubTreeEntry.Kind.GROUP, list(nested, group)));
                }
            } else if (attributes.isRegularFile() && fileName.endsWith(MAPPING_SUFFIX)) {
                String stub = withoutSuffix(fileName, MAPPING_SUFFIX);
                if (StubGroupAddress.isValidName(stub)) {
                    entries.add(new StubTreeEntry(childPath(prefix, stub), StubTreeEntry.Kind.STUB, List.of()));
                }
            }
        }
        entries.sort(Comparator.comparing(StubTreeEntry::getPath));
        return List.copyOf(entries);
    }

    private static Path mappingFile(Path scenario, StubAddress stub) {
        return WorkspacePaths.targetPath(mappingsRoot(scenario), stub.getPath() + MAPPING_SUFFIX, false);
    }

    private static Path bodyFile(Path scenario, StubAddress stub) {
        return WorkspacePaths.targetPath(bodyRoot(scenario), bodyFileName(stub), false);
    }

    private static String bodyFileName(StubAddress stub) {
        return stub.getPath() + BODY_SUFFIX;
    }

    private static Path mappingsRoot(Path scenario) {
        return scenario.resolve(ScenarioTree.MAPPINGS);
    }

    private static Path bodyRoot(Path scenario) {
        return scenario.resolve(ScenarioTree.BODY_FILES);
    }

    private static Path siblingName(Path file, String name) {
        return file.getFileSystem().getPath(name);
    }

    private static String childPath(String prefix, String name) {
        return prefix.isEmpty() ? name : prefix + "/" + name;
    }

    private static String withoutSuffix(String name, String suffix) {
        return name.substring(0, name.length() - suffix.length());
    }

    private static WorkspaceException damagedStub(String message, Throwable failure) {
        return new WorkspaceException(WorkspaceErrorCode.DAMAGED_STUB, message, failure);
    }
}
