package local.zeta.catalog.address;

import local.zeta.naming.CatalogNames;
import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

/** Address of a project within a Catalog. */
public final class ProjectAddress {
    private final String key;

    public ProjectAddress(String key) {
        if (!CatalogNames.isValidSegment(key)) {
            throw new WorkspaceException(WorkspaceErrorCode.INVALID_PATH, "Invalid project name");
        }
        this.key = key;
    }

    public String getKey() {
        return key;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ProjectAddress && key.equals(((ProjectAddress) other).key);
    }

    @Override
    public int hashCode() {
        return key.hashCode();
    }
}
