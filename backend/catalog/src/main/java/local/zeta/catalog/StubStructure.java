package local.zeta.catalog;

import local.zeta.catalog.address.ScenarioAddress;
import local.zeta.catalog.address.StubAddress;
import local.zeta.catalog.mapping.CatalogMapping;
import local.zeta.workspace.WorkspaceDeletion;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

import static local.zeta.catalog.CatalogPaths.bodyFileName;

final class StubStructure {
    private final StubWorkspace workspace;
    private final CatalogPaths paths;

    StubStructure(StubWorkspace workspace, CatalogPaths paths) {
        this.workspace = workspace;
        this.paths = paths;
    }

    void transfer(StubAddress from, StubAddress to, boolean copy) throws IOException {
        if (!from.getScenario().getProject().equals(to.getScenario().getProject())) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH,
                    "Stubs can only be transferred within a project");
        }
        String original = workspace.readMapping(from);
        boolean sameScenario = from.getScenario().equals(to.getScenario());
        if (!sameScenario) workspace.requireScenario(to.getScenario());
        Path mapping = paths.mappingFile(to);
        Path body = paths.responseFile(to);
        Path bodyTarget = workspace.checkDestination(mapping, body);
        if (!copy && !sameScenario) {
            checkDestinationId(to.getScenario(), CatalogMapping.declaredId(original, bodyFileName(from)));
        }
        String text = CatalogMapping.transfer(original, bodyFileName(from), bodyFileName(to), copy);
        workspace.validateMappingSize(text);

        Path sourceMapping = paths.mappingFile(from);
        Path sourceBody = paths.responseFile(from);
        if (!copy) validateRetirement(sourceMapping, sourceBody);

        CatalogFileChanges changes = new CatalogFileChanges();
        try {
            Path stagedMapping = changes.prepare(mapping,
                    item -> Files.writeString(item, text, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE));
            Path stagedBody = changes.prepare(bodyTarget, item -> {
                // A first response may publish the entire missing branch of the mirror.
                Path file = item.resolve(bodyTarget.relativize(body));
                Files.createDirectories(file.getParent());
                Files.write(file, workspace.readBodyFile(sourceBody), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            });
            if (bodyTarget.equals(body)) {
                changes.moveFile(stagedBody, bodyTarget);
            } else {
                changes.moveDirectory(stagedBody, bodyTarget);
            }
            changes.moveFile(stagedMapping, mapping);
            if (!copy) {
                changes.retire(sourceMapping);
                changes.retire(sourceBody);
            }
        } catch (IOException | RuntimeException failure) {
            changes.rollback(failure);
            throw failure;
        }
        changes.cleanup(copy ? null : sourceBody.getParent(), paths.responseRoot());
    }

    void delete(StubAddress stub) throws IOException {
        workspace.readMapping(stub);
        Path mapping = paths.mappingFile(stub);
        Path body = paths.responseFile(stub);
        validateRetirement(mapping, body);

        CatalogFileChanges changes = new CatalogFileChanges();
        try {
            changes.retire(mapping);
            changes.retire(body);
        } catch (IOException | RuntimeException failure) {
            changes.rollback(failure);
            throw failure;
        }
        changes.cleanup(body.getParent(), paths.responseRoot());
    }

    private static void validateRetirement(Path mapping, Path body) throws IOException {
        WorkspaceDeletion.validateTree(mapping);
        WorkspaceDeletion.validateTree(body);
    }

    private void checkDestinationId(ScenarioAddress destination, UUID incoming) throws IOException {
        for (StubAddress stub : workspace.list(destination)) {
            String text = workspace.readMappingFile(paths.mappingFile(stub));
            UUID id = CatalogMapping.declaredId(text, bodyFileName(stub));
            if (id != null && id.equals(incoming)) {
                throw new WorkspaceException(WorkspaceErrorCode.ALREADY_EXISTS,
                        "A native mapping UUID would conflict in the destination scenario");
            }
        }
    }
}
