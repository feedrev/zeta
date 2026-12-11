package local.zeta.catalog;

import local.zeta.catalog.mapping.CatalogMapping;
import local.zeta.workspace.WorkspaceDeletion;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static local.zeta.catalog.CatalogPaths.bodyFileName;

final class StubStructure {
    private final StubWorkspace workspace;
    private final CatalogPaths paths;

    StubStructure(StubWorkspace workspace, CatalogPaths paths) {
        this.workspace = workspace;
        this.paths = paths;
    }

    void transfer(StubGroupAddress from, StubGroupAddress to, boolean group, boolean copy) throws IOException {
        if (!from.getScenario().getProject().equals(to.getScenario().getProject())) {
            throw invalidPath("Stubs can only be transferred within a project");
        }
        boolean sameScenario = from.getScenario().equals(to.getScenario());
        if (group && sameScenario && to.getPath().startsWith(from.getPath() + "/")) {
            throw invalidPath("A stub group cannot be transferred into its own subtree");
        }

        Source source = inventorySource(from, group, copy);
        if (!sameScenario) workspace.resolveScenario(to.getScenario());
        Path mappingTarget = mappingPath(to, group);
        Path body = responsePath(to, group);
        Path bodyTarget = workspace.checkDestination(mappingTarget, body, to, group);
        Set<UUID> ids = !copy && !sameScenario ? destinationIds(to.getScenario()) : null;

        if (!copy) validateRetirement(source);

        StubFileChanges changes = new StubFileChanges();
        try {
            Path stagedMapping = changes.prepare(mappingTarget,
                    item -> writeMappings(item, mappingTarget, source, from, to, copy, ids));
            if (!source.stubs.isEmpty()) {
                Path stagedBody = changes.prepare(bodyTarget, item -> writeBodies(item, bodyTarget, source, from, to));
                changes.publish(stagedBody, bodyTarget);
            }
            changes.publish(stagedMapping, mappingTarget);
            if (!copy) retire(changes, source);
        } catch (IOException | RuntimeException failure) {
            changes.rollback(failure);
            throw failure;
        }
        cleanup(changes, source, copy);
    }

    void delete(StubGroupAddress location, boolean group) throws IOException {
        Source source = inventorySource(location, group, false);
        if (group) {
            for (String relative : source.stubs) {
                workspace.readStoredMapping(addressOf(location, relative), null);
            }
        }
        validateRetirement(source);

        StubFileChanges changes = new StubFileChanges();
        try {
            retire(changes, source);
        } catch (IOException | RuntimeException failure) {
            changes.rollback(failure);
            throw failure;
        }
        cleanup(changes, source, false);
    }

    static StubGroupAddress parentOf(StubGroupAddress location) {
        String path = location.getPath();
        if (path.isEmpty()) throw invalidPath("The stub tree root is not an object");
        int separator = path.lastIndexOf('/');
        return new StubGroupAddress(location.getScenario(), separator < 0 ? "" : path.substring(0, separator));
    }

    private Source inventorySource(StubGroupAddress location, boolean group, boolean copy) throws IOException {
        if (location.getPath().isEmpty()) throw invalidPath("The stub tree root is not an object");
        workspace.resolveScenario(location.getScenario());
        Path mapping = mappingPath(location, group);
        Path body = responsePath(location, group);
        StubWorkspace.checkSourceSiblings(mapping, location, group);
        List<String> groups = List.of();
        List<String> stubs = List.of("");
        if (group) {
            StubTreeInventory inventory = new StubTreeInventory(copy);
            inventory.readMappings(mapping);
            groups = inventory.groups();
            stubs = inventory.stubs();
            if (!inventory.checkBodyTree(body)) body = null;
        } else {
            workspace.readStoredMapping(addressOf(location, ""), null);
        }
        return new Source(mapping, body, group, groups, stubs);
    }

    private Path mappingPath(StubGroupAddress location, boolean group) {
        return group ? paths.mappingGroup(location) : paths.mappingFile(addressOf(location, ""));
    }

    private Path responsePath(StubGroupAddress location, boolean group) {
        return group ? paths.responseGroup(location) : paths.responseFile(addressOf(location, ""));
    }

    private static void validateRetirement(Source source) throws IOException {
        WorkspaceDeletion.validateTree(source.mapping);
        if (source.body != null) WorkspaceDeletion.validateTree(source.body);
    }

    private Set<UUID> destinationIds(ScenarioAddress address) throws IOException {
        List<StubTreeEntry> tree = workspace.list(StubGroupAddress.root(address));
        Set<UUID> result = new HashSet<>();
        List<StubTreeEntry> pending = new ArrayList<>(tree);
        for (int i = 0; i < pending.size(); i++) {
            StubTreeEntry entry = pending.get(i);
            if (entry.getKind() == StubTreeEntry.Kind.GROUP) {
                pending.addAll(entry.getChildren());
            } else {
                StubAddress stub = new StubAddress(address, entry.getPath());
                String text = workspace.readMappingFile(paths.mappingFile(stub));
                UUID id = CatalogMapping.declaredId(text, bodyFileName(stub));
                if (id != null) result.add(id);
            }
        }
        return result;
    }

    private void writeMappings(Path root, Path target, Source source, StubGroupAddress from, StubGroupAddress to,
                               boolean copy, Set<UUID> ids) throws IOException {
        if (source.group) {
            Files.createDirectory(root);
            for (String path : source.groups) Files.createDirectories(root.resolve(path));
        }
        for (String relative : source.stubs) {
            StubAddress stub = addressOf(from, relative);
            String original = workspace.readStoredMapping(stub, null);
            String sourceBodyName = bodyFileName(stub);
            if (ids != null) {
                UUID id = CatalogMapping.declaredId(original, sourceBodyName);
                if (id != null && !ids.add(id)) {
                    throw new WorkspaceException(WorkspaceErrorCode.ALREADY_EXISTS,
                            "A native mapping UUID would conflict in the destination scenario");
                }
            }

            StubAddress destination = addressOf(to, relative);
            String text = CatalogMapping.transfer(original, sourceBodyName, bodyFileName(destination), copy);
            workspace.validateMappingSize(text);
            Path file = root.resolve(target.relativize(paths.mappingFile(destination)));
            Files.writeString(file, text, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        }
    }

    private void writeBodies(Path root, Path target, Source source, StubGroupAddress from,
                             StubGroupAddress to) throws IOException {
        for (String relative : source.stubs) {
            Path original = paths.responseFile(addressOf(from, relative));
            Path destination = paths.responseFile(addressOf(to, relative));
            Path file = root.resolve(target.relativize(destination));
            Files.createDirectories(file.getParent());
            Files.write(file, workspace.readBodyFile(original), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        }
    }

    private static void retire(StubFileChanges changes, Source source) throws IOException {
        changes.retire(source.mapping);
        if (source.body != null) changes.retire(source.body);
    }

    private void cleanup(StubFileChanges changes, Source source, boolean copy) {
        Path bodyParent = copy || source.body == null ? null : source.body.getParent();
        changes.cleanup(bodyParent, paths.responseRoot());
    }

    private static StubAddress addressOf(StubGroupAddress location, String relative) {
        String path = relative.isEmpty() ? location.getPath() : location.getPath() + "/" + relative;
        return new StubAddress(location.getScenario(), path);
    }

    private static WorkspaceException invalidPath(String message) {
        return new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, message);
    }

    private static final class Source {
        private final Path mapping;
        private final Path body;
        private final boolean group;
        private final List<String> groups;
        private final List<String> stubs;

        private Source(Path mapping, Path body, boolean group, List<String> groups, List<String> stubs) {
            this.mapping = mapping;
            this.body = body;
            this.group = group;
            this.groups = groups;
            this.stubs = stubs;
        }
    }
}
