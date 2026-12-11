package local.zeta.catalog;

import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static local.zeta.catalog.CatalogPaths.BODY_SUFFIX;
import static local.zeta.catalog.CatalogPaths.MAPPING_SUFFIX;
import static local.zeta.catalog.StubWorkspace.damagedStub;

/** Lists managed entries and checks that a group has no unrelated contents. */
final class StubTreeInventory {
    private final Set<String> groups = new HashSet<>();
    private final Set<String> stubs = new HashSet<>();
    private final boolean ignoreTemporary;
    private final int maxStubs;

    StubTreeInventory(boolean ignoreTemporary) {
        this(ignoreTemporary, Integer.MAX_VALUE);
    }

    StubTreeInventory(boolean ignoreTemporary, int maxStubs) {
        this.ignoreTemporary = ignoreTemporary;
        this.maxStubs = maxStubs;
    }

    void readMappings(Path directory) throws IOException {
        try (SecureDirectoryStream<Path> mappings = SecureFileAccess.openSecureDirectory(directory)) {
            readMappings(mappings, "");
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
        for (String stub : stubs) {
            if (groups.contains(stub) || groups.contains(stub + BODY_SUFFIX)) {
                throw unexpectedEntry();
            }
        }
    }

    private void readMappings(SecureDirectoryStream<Path> directory, String prefix) throws IOException {
        for (Path child : directory) {
            Path name = child.getFileName();
            String component = name.toString();
            if (skipTemporary(component)) continue;
            BasicFileAttributes attributes = SecureFileAccess.readAttributes(directory, name);
            if (attributes.isDirectory() && StubGroupAddress.isValidName(component)) {
                String group = childPath(prefix, component);
                groups.add(group);
                try (SecureDirectoryStream<Path> nested = directory.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                    readMappings(nested, group);
                }
            } else if (attributes.isRegularFile() && component.endsWith(MAPPING_SUFFIX)) {
                String stub = component.substring(0, component.length() - MAPPING_SUFFIX.length());
                if (!StubGroupAddress.isValidName(stub)) throw unexpectedEntry();
                if (stubs.size() == maxStubs) {
                    throw new WorkspaceException(WorkspaceErrorCode.SCENARIO_LIMIT_EXCEEDED,
                            "Scenario exceeds ZETA_MAX_SCENARIO_MAPPINGS (" + maxStubs + ")");
                }
                stubs.add(childPath(prefix, stub));
            } else {
                throw unexpectedEntry();
            }
        }
    }

    boolean checkBodyTree(Path directory) throws IOException {
        try {
            if (!SecureFileAccess.checkedAttributes(directory).isDirectory()) {
                throw new NotDirectoryException("Expected a mirrored response directory");
            }
        } catch (NoSuchFileException absent) {
            if (!stubs.isEmpty()) throw damagedStub("The stub group's response directory is missing", absent);
            return false;
        } catch (NotDirectoryException | WorkspaceException failure) {
            throw damagedStub("The stub group's response directory is invalid", failure);
        }
        try (SecureDirectoryStream<Path> bodies = SecureFileAccess.openSecureDirectory(directory)) {
            if (countBodies(bodies, "") != stubs.size()) {
                throw damagedStub("A stub in the group is missing its response file", null);
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
        return true;
    }

    private int countBodies(SecureDirectoryStream<Path> directory, String prefix) throws IOException {
        int count = 0;
        for (Path child : directory) {
            Path name = child.getFileName();
            String component = name.toString();
            if (skipTemporary(component)) continue;
            String path = childPath(prefix, component);
            BasicFileAttributes attributes = SecureFileAccess.readAttributes(directory, name);
            if (attributes.isDirectory() && groups.contains(path)) {
                try (SecureDirectoryStream<Path> nested = directory.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                    count += countBodies(nested, path);
                }
            } else if (!attributes.isRegularFile() || !path.endsWith(BODY_SUFFIX)
                    || !stubs.contains(path.substring(0, path.length() - BODY_SUFFIX.length()))) {
                throw unexpectedEntry();
            } else {
                count++;
            }
        }
        return count;
    }

    List<String> groups() {
        return sorted(groups);
    }

    List<String> stubs() {
        return sorted(stubs);
    }

    private boolean skipTemporary(String name) {
        if (!name.startsWith(CatalogFiles.TEMPORARY_PREFIX)) return false;
        if (ignoreTemporary) return true;
        throw damagedStub("Resolve leftover temporary entries before removing the stub group", null);
    }

    private static String childPath(String prefix, String name) {
        return prefix.isEmpty() ? name : prefix + "/" + name;
    }

    private static WorkspaceException unexpectedEntry() {
        return damagedStub("The stub tree contains conflicting or unmanaged filesystem entries", null);
    }

    private static List<String> sorted(Set<String> entries) {
        List<String> result = new ArrayList<>(entries);
        result.sort(String::compareTo);
        return result;
    }
}
