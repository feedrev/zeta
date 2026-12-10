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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static local.zeta.catalog.StubWorkspace.BODY_SUFFIX;
import static local.zeta.catalog.StubWorkspace.MAPPING_SUFFIX;
import static local.zeta.catalog.StubWorkspace.bodyFileName;

final class StubStructure {
    private final StubWorkspace workspace;

    StubStructure(StubWorkspace workspace) {
        this.workspace = workspace;
    }

    void transfer(StubGroupAddress from, StubGroupAddress to, boolean group, boolean copy) throws IOException {
        if (!from.getScenario().getProject().equals(to.getScenario().getProject())) {
            throw invalidPath("Stubs can only be transferred within a project");
        }
        boolean sameScenario = from.getScenario().equals(to.getScenario());
        if (group && sameScenario && to.getPath().startsWith(from.getPath() + "/")) {
            throw invalidPath("A stub group cannot be transferred into its own subtree");
        }

        Source source = readSource(from, group, copy);
        Path destination = sameScenario ? source.scenario : workspace.resolveScenario(to.getScenario());
        Path mappingTarget = StubWorkspace.mappingPath(destination, to, group);
        Path bodyTarget = StubWorkspace.checkDestination(destination, to, group);
        Path body = StubWorkspace.responsePath(destination, to, group);
        Set<UUID> ids = !copy && !sameScenario ? destinationIds(to.getScenario(), destination) : null;

        Map<String, String> targetMappings = new LinkedHashMap<>();
        for (Map.Entry<String, String> mapping : source.contents.entrySet()) {
            String relative = mapping.getKey();
            String sourceBodyName = bodyFileName(addressOf(from, relative));
            if (ids != null) {
                UUID id = CatalogMapping.declaredId(mapping.getValue(), sourceBodyName);
                if (id != null && !ids.add(id)) {
                    throw new WorkspaceException(WorkspaceErrorCode.ALREADY_EXISTS,
                            "A native mapping UUID would conflict in the destination scenario");
                }
            }
            String text = CatalogMapping.transfer(mapping.getValue(), sourceBodyName,
                    bodyFileName(addressOf(to, relative)), copy);
            workspace.validateMappingSize(text);
            targetMappings.put(relative, text);
        }

        StubFileChanges changes = new StubFileChanges();
        try {
            Path stagedMapping = changes.prepare(mappingTarget,
                    item -> writeMappings(item, source.groups, targetMappings, group));
            if (!targetMappings.isEmpty()) {
                Path stagedBody = changes.prepare(bodyTarget, item ->
                        writeBodies(source, item.resolve(bodyTarget.relativize(body)), group));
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
        Source source = readSource(location, group, false);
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

    private Source readSource(StubGroupAddress location, boolean group, boolean copy) throws IOException {
        Path scenario = workspace.resolveScenario(location.getScenario());
        Path mapping = StubWorkspace.mappingPath(scenario, location, group);
        Path body = StubWorkspace.responsePath(scenario, location, group);
        StubWorkspace.checkSourceSiblings(mapping, location, group);
        Map<String, String> contents = new LinkedHashMap<>();
        List<String> groups = List.of();
        if (group) {
            StubTreeInventory inventory = new StubTreeInventory(copy);
            inventory.readMappings(mapping);
            groups = inventory.groups();
            for (String relative : inventory.stubs()) {
                contents.put(relative, workspace.readStoredMapping(scenario, addressOf(location, relative)));
            }
            if (!inventory.checkBodyTree(body)) body = null;
        } else {
            contents.put("", workspace.readStoredMapping(scenario, addressOf(location, "")));
        }
        if (!copy) {
            WorkspaceDeletion.validateTree(mapping);
            if (body != null) WorkspaceDeletion.validateTree(body);
        }
        return new Source(scenario, mapping, body, groups, contents);
    }

    private Set<UUID> destinationIds(ScenarioAddress address, Path scenario) throws IOException {
        List<StubTreeEntry> tree = workspace.list(StubGroupAddress.root(address));
        Set<UUID> result = new HashSet<>();
        List<StubTreeEntry> pending = new ArrayList<>(tree);
        for (int i = 0; i < pending.size(); i++) {
            StubTreeEntry entry = pending.get(i);
            if (entry.getKind() == StubTreeEntry.Kind.GROUP) {
                pending.addAll(entry.getChildren());
            } else {
                StubAddress stub = new StubAddress(address, entry.getPath());
                String text = workspace.readMappingFile(StubWorkspace.mappingFile(scenario, stub));
                UUID id = CatalogMapping.declaredId(text, bodyFileName(stub));
                if (id != null) result.add(id);
            }
        }
        return result;
    }

    private static void writeMappings(Path root, List<String> groups, Map<String, String> mappings,
                                      boolean group) throws IOException {
        if (group) {
            Files.createDirectory(root);
            for (String path : groups) Files.createDirectories(root.resolve(path));
        }
        for (Map.Entry<String, String> entry : mappings.entrySet()) {
            Path file = group ? root.resolve(entry.getKey() + MAPPING_SUFFIX) : root;
            Files.writeString(file, entry.getValue(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        }
    }

    private void writeBodies(Source source, Path target, boolean group) throws IOException {
        for (String relative : source.contents.keySet()) {
            Path from = group ? source.body.resolve(relative + BODY_SUFFIX) : source.body;
            Path to = group ? target.resolve(relative + BODY_SUFFIX) : target;
            Files.createDirectories(to.getParent());
            Files.write(to, workspace.readBodyFile(from), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        }
    }

    private static void retire(StubFileChanges changes, Source source) throws IOException {
        changes.retire(source.mapping);
        if (source.body != null) changes.retire(source.body);
    }

    private static void cleanup(StubFileChanges changes, Source source, boolean copy) {
        Path bodyParent = copy || source.body == null ? null : source.body.getParent();
        changes.cleanup(bodyParent, StubWorkspace.bodyRoot(source.scenario));
    }

    private static StubAddress addressOf(StubGroupAddress location, String relative) {
        String path = relative.isEmpty() ? location.getPath() : location.getPath() + "/" + relative;
        return new StubAddress(location.getScenario(), path);
    }

    private static WorkspaceException invalidPath(String message) {
        return new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, message);
    }

    private static final class Source {
        private final Path scenario;
        private final Path mapping;
        private final Path body;
        private final List<String> groups;
        private final Map<String, String> contents;

        private Source(Path scenario, Path mapping, Path body, List<String> groups, Map<String, String> contents) {
            this.scenario = scenario;
            this.mapping = mapping;
            this.body = body;
            this.groups = groups;
            this.contents = contents;
        }
    }
}
