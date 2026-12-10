package local.zeta.catalog;

import local.zeta.catalog.mapping.CatalogMapping;
import local.zeta.workspace.ScenarioMappingBudget;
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
    static final String MAPPING_SUFFIX = ".json";
    static final String BODY_SUFFIX = ".body";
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
        Path target = mappingPath(scenario, group, true);
        checkDestination(scenario, group, true);
        CatalogFiles.publishDirectory(target, staging -> {});
    }

    void createStub(StubAddress stub) throws IOException {
        Path scenario = scenarios.resolveScenario(stub.getScenario());
        Path mapping = mappingFile(scenario, stub);
        Path body = bodyFile(scenario, stub);
        String initial = CatalogMapping.initial(bodyFileName(stub));
        writer.validateContent(initial);
        Path bodyTarget = checkDestination(scenario, stub.location(), false);
        try (SecureDirectoryStream<Path> mappings = SecureFileAccess.openSecureDirectory(mapping.getParent())) {
            publishStub(mappings, mapping, initial, body, bodyTarget);
        }
    }

    static Path checkDestination(Path scenario, StubGroupAddress location, boolean group) throws IOException {
        Path target = mappingPath(scenario, location, group);
        try (SecureDirectoryStream<Path> mappings = SecureFileAccess.openSecureDirectory(target.getParent())) {
            SecureFileAccess.requireAbsent(mappings, target.getFileName());
            checkObjectSiblings(mappings, target, location, group);
        }
        return firstAbsentPath(bodyRoot(scenario), responsePath(scenario, location, group));
    }

    static void checkSourceSiblings(Path source, StubGroupAddress location, boolean group) throws IOException {
        try (SecureDirectoryStream<Path> mappings = SecureFileAccess.openSecureDirectory(source.getParent())) {
            try {
                checkObjectSiblings(mappings, source, location, group);
            } catch (WorkspaceException failure) {
                if (failure.getProblem() == WorkspaceErrorCode.ALREADY_EXISTS) {
                    throw damagedStub("The source has conflicting names in the stub tree", failure);
                }
                throw failure;
            }
        }
    }

    private static void checkObjectSiblings(SecureDirectoryStream<Path> mappings, Path path,
                                            StubGroupAddress location, boolean group) throws IOException {
        String name = location.getPath().substring(location.getPath().lastIndexOf('/') + 1);
        if (group) {
            checkSibling(mappings, siblingName(path, name + MAPPING_SUFFIX), false);
            if (name.endsWith(BODY_SUFFIX)) {
                String stub = withoutSuffix(name, BODY_SUFFIX);
                checkSibling(mappings, siblingName(path, stub + MAPPING_SUFFIX), false);
            }
        } else {
            checkSibling(mappings, siblingName(path, name), true);
            checkSibling(mappings, siblingName(path, name + BODY_SUFFIX), true);
        }
    }

    private static void checkSibling(SecureDirectoryStream<Path> directory, Path name, boolean group)
            throws IOException {
        BasicFileAttributes attributes = SecureFileAccess.attributesIfPresent(directory, name);
        if (attributes == null) return;
        if (attributes.isSymbolicLink()) {
            throw new WorkspaceException(WorkspaceErrorCode.FORBIDDEN_PATH, "Symbolic links are not allowed");
        }
        if (group ? attributes.isDirectory() : attributes.isRegularFile()) {
            throw new WorkspaceException(WorkspaceErrorCode.ALREADY_EXISTS,
                    "An object's name or response path conflicts with another stub tree object");
        }
    }

    Path resolveScenario(ScenarioAddress scenario) throws IOException {
        return scenarios.resolveScenario(scenario);
    }

    void validateMappingSize(String text) {
        writer.validateContent(text);
    }

    byte[] readBodyFile(Path file) throws IOException {
        return readBodyFile(file, null);
    }

    byte[] readBodyFile(Path file, ScenarioMappingBudget budget) throws IOException {
        return WorkspaceReader.readFileBytes(file, maxFileBytes, budget);
    }

    String readMappingFile(Path file) throws IOException {
        return WorkspaceReader.readFile(file, maxFileBytes);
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

    String readStoredMapping(Path scenario, StubAddress stub) throws IOException {
        return readStoredMapping(scenario, stub, null);
    }

    String readStoredMapping(Path scenario, StubAddress stub, ScenarioMappingBudget budget) throws IOException {
        String text = WorkspaceReader.readFile(mappingFile(scenario, stub), maxFileBytes, budget);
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

    static Path mappingPath(Path scenario, StubGroupAddress location, boolean group) {
        String path = group ? location.getPath() : location.getPath() + MAPPING_SUFFIX;
        return WorkspacePaths.targetPath(mappingsRoot(scenario), path, false);
    }

    static Path responsePath(Path scenario, StubGroupAddress location, boolean group) {
        String path = group ? location.getPath() : location.getPath() + BODY_SUFFIX;
        return WorkspacePaths.targetPath(bodyRoot(scenario), path, false);
    }

    static Path mappingFile(Path scenario, StubAddress stub) {
        return mappingPath(scenario, stub.location(), false);
    }

    static Path bodyFile(Path scenario, StubAddress stub) {
        return responsePath(scenario, stub.location(), false);
    }

    static String bodyFileName(StubAddress stub) {
        return stub.getPath() + BODY_SUFFIX;
    }

    static Path mappingsRoot(Path scenario) {
        return scenario.resolve(ScenarioTree.MAPPINGS);
    }

    static Path bodyRoot(Path scenario) {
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

    static WorkspaceException damagedStub(String message, Throwable failure) {
        return new WorkspaceException(WorkspaceErrorCode.DAMAGED_STUB, message, failure);
    }
}
