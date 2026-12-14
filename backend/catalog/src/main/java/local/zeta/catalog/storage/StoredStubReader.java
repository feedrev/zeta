package local.zeta.catalog.storage;

import local.zeta.catalog.mapping.CatalogMapping;
import local.zeta.workspace.ScenarioMappingBudget;
import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;
import local.zeta.workspace.WorkspaceReader;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;

/** Reads a stored mapping and checks its expected response file at caller-resolved paths. */
public final class StoredStubReader {
    private final int maxFileBytes;

    public StoredStubReader(int maxFileBytes) {
        this.maxFileBytes = maxFileBytes;
    }

    public String readMapping(Path mapping, Path body, ScenarioMappingBudget budget) throws IOException {
        String text = WorkspaceReader.readFile(mapping, maxFileBytes, budget);
        try {
            CatalogMapping.validate(text, body.getFileName().toString());
        } catch (WorkspaceException failure) {
            throw damagedStub("The stored mapping violates the rules for a managed response", failure);
        }
        requireBody(body);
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

    public void checkBodySize(Path body, ScenarioMappingBudget budget) throws IOException {
        WorkspaceReader.checkReadableFileSize(body, maxFileBytes, budget);
    }

    static WorkspaceException damagedStub(String message, Throwable failure) {
        return new WorkspaceException(WorkspaceErrorCode.DAMAGED_STUB, message, failure);
    }
}
