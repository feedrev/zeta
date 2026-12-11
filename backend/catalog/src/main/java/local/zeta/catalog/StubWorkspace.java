package local.zeta.catalog;

import local.zeta.catalog.mapping.CatalogMapping;
import local.zeta.workspace.ScenarioMappingBudget;
import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;
import local.zeta.workspace.WorkspaceFileWriter;
import local.zeta.workspace.WorkspaceReader;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.FileAlreadyExistsException;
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

import static local.zeta.catalog.CatalogMutationException.Outcome.APPLIED;
import static local.zeta.catalog.CatalogMutationException.Outcome.UNCHANGED;
import static local.zeta.catalog.CatalogMutationException.Outcome.UNKNOWN;
import static local.zeta.catalog.CatalogPaths.BODY_SUFFIX;
import static local.zeta.catalog.CatalogPaths.MAPPING_SUFFIX;
import static local.zeta.catalog.CatalogPaths.bodyFileName;

final class StubWorkspace {
    private static final Set<StandardOpenOption> CREATE_FILE = Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);

    private final ScenarioTree scenarios;
    private final CatalogPaths paths;
    private final WorkspaceFileWriter writer;
    private final int maxFileBytes;

    StubWorkspace(ScenarioTree scenarios, CatalogPaths paths, int maxFileBytes) {
        this.scenarios = scenarios;
        this.paths = paths;
        this.writer = new WorkspaceFileWriter(maxFileBytes);
        this.maxFileBytes = maxFileBytes;
    }

    List<StubTreeEntry> list(StubGroupAddress group) throws IOException {
        scenarios.resolveScenario(group.getScenario());
        Path path = paths.mappingGroup(group);
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(path)) {
            return list(directory, group.getPath());
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
    }

    void createGroup(StubGroupAddress group) throws IOException {
        scenarios.resolveScenario(group.getScenario());
        Path target = paths.mappingGroup(group);
        checkDestination(target, paths.responseGroup(group), group, true);
        CatalogFiles.publishDirectory(target, staging -> {});
    }

    void createStub(StubAddress stub) throws IOException {
        scenarios.resolveScenario(stub.getScenario());
        Path mapping = paths.mappingFile(stub);
        Path body = paths.responseFile(stub);
        String initial = CatalogMapping.initial(bodyFileName(stub));
        writer.validateContent(initial);
        Path bodyTarget = checkDestination(mapping, body, stub.location(), false);
        boolean published = false;
        try (SecureDirectoryStream<Path> mappings = SecureFileAccess.openSecureDirectory(mapping.getParent())) {
            publishStub(mappings, mapping, initial, body, bodyTarget);
            published = true;
        } catch (IOException | RuntimeException failure) {
            if (published) throw CatalogFiles.publicationFailure(failure);
            throw failure;
        }
    }

    Path checkDestination(Path target, Path body, StubGroupAddress location, boolean group) throws IOException {
        try (SecureDirectoryStream<Path> mappings = SecureFileAccess.openSecureDirectory(target.getParent())) {
            SecureFileAccess.requireAbsent(mappings, target.getFileName());
            checkObjectSiblings(mappings, target, location, group);
        }
        Path bodyTarget = CatalogFiles.firstAbsentPath(paths.responseRoot(), body);
        if (bodyTarget.equals(body)) {
            String name = body.getFileName().toString();
            try (SecureDirectoryStream<Path> responses = SecureFileAccess.openSecureDirectory(body.getParent())) {
                if (group) {
                    checkSibling(responses, siblingName(body, name + BODY_SUFFIX), false);
                } else {
                    checkSibling(responses, siblingName(body, withoutSuffix(name, BODY_SUFFIX)), true);
                }
            }
        }
        return bodyTarget;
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
        return WorkspaceReader.readFileBytes(file, maxFileBytes);
    }

    void checkBodySize(StubAddress stub, ScenarioMappingBudget budget) throws IOException {
        WorkspaceReader.checkReadableFileSize(paths.responseFile(stub), maxFileBytes, budget);
    }

    String readMappingFile(Path file) throws IOException {
        return WorkspaceReader.readFile(file, maxFileBytes);
    }

    String readMapping(StubAddress stub) throws IOException {
        scenarios.resolveScenario(stub.getScenario());
        return readStoredMapping(stub, null);
    }

    void validateMappingSave(StubAddress stub, String text) throws IOException {
        readMapping(stub);
        writer.validateContent(text);
        CatalogMapping.validate(text, bodyFileName(stub));
    }

    long mappingSize(String text) {
        return writer.encodedSize(text);
    }

    void saveMapping(StubAddress stub, String text) throws IOException {
        validateMappingSave(stub, text);
        writer.writeFileWithOutcome(paths.mappingFile(stub), text);
    }

    byte[] readBody(StubAddress stub) throws IOException {
        readMapping(stub);
        return readBodyFile(paths.responseFile(stub));
    }

    void validateBodySave(StubAddress stub, byte[] bytes) throws IOException {
        readMapping(stub);
        writer.validateBinarySize(bytes);
    }

    void saveBody(StubAddress stub, byte[] bytes) throws IOException {
        readMapping(stub);
        writer.writeFileWithOutcome(paths.responseFile(stub), bytes);
    }

    String readStoredMapping(StubAddress stub, ScenarioMappingBudget budget) throws IOException {
        String text = WorkspaceReader.readFile(paths.mappingFile(stub), maxFileBytes, budget);
        try {
            CatalogMapping.validate(text, bodyFileName(stub));
        } catch (WorkspaceException failure) {
            throw damagedStub("The stored mapping violates the rules for a managed response", failure);
        }
        requireBody(paths.responseFile(stub));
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
            try {
                publishBody(body, bodyTarget);
            } catch (CatalogMutationException failure) {
                if (CatalogMutationException.outcomeOf(failure) == APPLIED) {
                    publishedBody = bodyTarget;
                    // Publishing the response alone has not created a stub.
                    throw new WorkspaceException(WorkspaceErrorCode.IO_ERROR, failure.getMessage(), failure);
                }
                throw failure;
            }
            publishedBody = bodyTarget;
            SecureFileAccess.requireAbsent(mappings, mapping.getFileName());
            CatalogFiles.publishEntry(mappings, stagedMapping, mapping);
        } catch (IOException | RuntimeException failure) {
            CatalogMutationException.Outcome outcome = CatalogMutationException.reportedOutcome(failure);
            if (outcome == null || outcome == UNCHANGED) {
                CatalogFiles.rollbackCreation(failure, UNKNOWN, publishedBody);
                CatalogFiles.rollbackCreation(failure, UNCHANGED, stagedMapping);
            }
            throw failure;
        }
    }

    private static void publishBody(Path body, Path target) throws IOException {
        if (target.equals(body)) {
            boolean published = false;
            try (SecureDirectoryStream<Path> responses = SecureFileAccess.openSecureDirectory(body.getParent())) {
                try (SeekableByteChannel ignored = responses.newByteChannel(body.getFileName(), CREATE_FILE)) {
                    // CREATE_NEW publishes the complete empty body in a single operation.
                    published = true;
                } catch (IOException | RuntimeException failure) {
                    if (!published && responseCreationUnconfirmed(responses, body.getFileName(), failure)) {
                        throw new CatalogMutationException(WorkspaceErrorCode.ROLLBACK_FAILED, UNKNOWN,
                                "Cannot confirm creation of the stub response " + body, failure);
                    }
                    throw failure;
                }
            } catch (IOException | RuntimeException failure) {
                if (published) throw CatalogFiles.publicationFailure(failure);
                throw failure;
            }
            return;
        }
        CatalogFiles.publishDirectory(target, staging -> {
            Path file = staging.resolve(target.relativize(body));
            Files.createDirectories(file.getParent());
            Files.createFile(file);
        });
    }

    private static boolean responseCreationUnconfirmed(SecureDirectoryStream<Path> directory, Path name,
                                                        Throwable failure) {
        if (failure instanceof FileAlreadyExistsException) return false;
        try {
            return SecureFileAccess.attributesIfPresent(directory, name) != null;
        } catch (IOException | RuntimeException inspectionFailure) {
            if (inspectionFailure != failure) failure.addSuppressed(inspectionFailure);
            return true;
        }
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
