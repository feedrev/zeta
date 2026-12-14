package local.zeta.catalog;

import local.zeta.catalog.address.ScenarioAddress;
import local.zeta.catalog.address.StubAddress;
import local.zeta.catalog.mapping.CatalogMapping;
import local.zeta.naming.CatalogNames;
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
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static local.zeta.catalog.CatalogMutationException.Outcome.APPLIED;
import static local.zeta.catalog.CatalogMutationException.Outcome.UNCHANGED;
import static local.zeta.catalog.CatalogMutationException.Outcome.UNKNOWN;
import static local.zeta.catalog.CatalogPaths.bodyFileName;
import static local.zeta.naming.CatalogNames.MAPPING_SUFFIX;
import static local.zeta.naming.CatalogNames.TEMPORARY_PREFIX;
import static local.zeta.naming.CatalogNames.TEMPORARY_SUFFIX;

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

    List<StubAddress> list(ScenarioAddress scenario) throws IOException {
        scenarios.resolveScenario(scenario);
        List<StubAddress> entries = new ArrayList<>();
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(paths.mappingsRoot(scenario))) {
            for (Path child : directory) {
                Path file = child.getFileName();
                String name = file.toString();
                if (!name.endsWith(MAPPING_SUFFIX)) continue;
                String stub = name.substring(0, name.length() - MAPPING_SUFFIX.length());
                if (CatalogNames.isValidSegment(stub) && SecureFileAccess.readAttributes(directory, file).isRegularFile()) {
                    entries.add(new StubAddress(scenario, stub));
                }
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
        entries.sort(Comparator.comparing(StubAddress::getName));
        return List.copyOf(entries);
    }

    void createStub(StubAddress stub) throws IOException {
        scenarios.resolveScenario(stub.getScenario());
        Path mapping = paths.mappingFile(stub);
        Path body = paths.responseFile(stub);
        String initial = CatalogMapping.initial(bodyFileName(stub));
        writer.validateContent(initial);
        Path bodyTarget = checkDestination(mapping, body);
        boolean published = false;
        try (SecureDirectoryStream<Path> mappings = SecureFileAccess.openSecureDirectory(mapping.getParent())) {
            publishStub(mappings, mapping, initial, body, bodyTarget);
            published = true;
        } catch (IOException | RuntimeException failure) {
            if (published) throw CatalogFiles.publicationFailure(failure);
            throw failure;
        }
    }

    Path checkDestination(Path mapping, Path body) throws IOException {
        try (SecureDirectoryStream<Path> mappings = SecureFileAccess.openSecureDirectory(mapping.getParent())) {
            SecureFileAccess.requireAbsent(mappings, mapping.getFileName());
        }
        return CatalogFiles.firstAbsentPath(paths.responseRoot(), body);
    }

    void requireScenario(ScenarioAddress scenario) throws IOException {
        scenarios.resolveScenario(scenario);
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
        Path temporaryName = mapping.getFileSystem().getPath(TEMPORARY_PREFIX + UUID.randomUUID() + TEMPORARY_SUFFIX);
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

    static WorkspaceException damagedStub(String message, Throwable failure) {
        return new WorkspaceException(WorkspaceErrorCode.DAMAGED_STUB, message, failure);
    }
}
