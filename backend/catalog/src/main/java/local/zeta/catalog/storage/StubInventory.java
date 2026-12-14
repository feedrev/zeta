package local.zeta.catalog.storage;

import local.zeta.naming.CatalogNames;
import local.zeta.workspace.SecureFileAccess;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static local.zeta.catalog.storage.StoredStubReader.damagedStub;
import static local.zeta.naming.CatalogNames.BODY_SUFFIX;
import static local.zeta.naming.CatalogNames.MAPPING_SUFFIX;
import static local.zeta.naming.CatalogNames.TEMPORARY_PREFIX;

/** Strict inventory for scenario bundles and operations on whole scenarios. */
public final class StubInventory {
    private final boolean ignoreTemporary;
    private final int maxStubs;

    public StubInventory(boolean ignoreTemporary, int maxStubs) {
        this.ignoreTemporary = ignoreTemporary;
        this.maxStubs = maxStubs;
    }

    public List<String> read(Path mappings, Path bodies) throws IOException {
        Set<String> names = new TreeSet<>();
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(mappings)) {
            for (Path child : directory) {
                String name = fileStem(directory, child.getFileName(), MAPPING_SUFFIX);
                if (name == null) continue;
                if (names.size() == maxStubs) {
                    throw new WorkspaceException(WorkspaceErrorCode.SCENARIO_LIMIT_EXCEEDED,
                            "Scenario exceeds ZETA_MAX_SCENARIO_MAPPINGS (" + maxStubs + ")");
                }
                names.add(name);
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
        checkBodies(bodies, names);
        return List.copyOf(names);
    }

    private void checkBodies(Path bodies, Set<String> names) throws IOException {
        try {
            if (!SecureFileAccess.checkedAttributes(bodies).isDirectory()) {
                throw new NotDirectoryException("Expected a mirrored response directory");
            }
        } catch (NoSuchFileException absent) {
            if (names.isEmpty()) return;
            throw damagedStub("The scenario's response directory is missing", absent);
        } catch (NotDirectoryException | WorkspaceException failure) {
            throw damagedStub("The scenario's response directory is invalid", failure);
        }

        int count = 0;
        try (SecureDirectoryStream<Path> directory = SecureFileAccess.openSecureDirectory(bodies)) {
            for (Path child : directory) {
                String name = fileStem(directory, child.getFileName(), BODY_SUFFIX);
                if (name == null) continue;
                if (!names.contains(name)) throw damagedStub("A response file has no mapping", null);
                count++;
            }
        } catch (DirectoryIteratorException failure) {
            throw failure.getCause();
        }
        if (count != names.size()) throw damagedStub("A stub is missing its response file", null);
    }

    private String fileStem(SecureDirectoryStream<Path> directory, Path file, String suffix) throws IOException {
        String name = file.toString();
        if (ignoreTemporary && name.startsWith(TEMPORARY_PREFIX)) return null;
        BasicFileAttributes attributes = SecureFileAccess.readAttributes(directory, file);
        if (!attributes.isRegularFile()) throw damagedStub("Expected a regular file in a flat scenario", null);
        if (!name.endsWith(suffix)) throw damagedStub("Unexpected file in a scenario", null);
        String stem = name.substring(0, name.length() - suffix.length());
        if (!CatalogNames.isValidSegment(stem)) throw damagedStub("Invalid stub name in a scenario", null);
        return stem;
    }
}
