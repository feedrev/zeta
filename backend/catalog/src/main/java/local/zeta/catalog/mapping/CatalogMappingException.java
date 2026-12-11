package local.zeta.catalog.mapping;

import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

/** Catalog mapping validation with a public diagnostic kept apart from the internal message. */
public final class CatalogMappingException extends WorkspaceException {
    private final String diagnostic;

    CatalogMappingException(String message, String diagnostic, Throwable cause) {
        super(WorkspaceErrorCode.INVALID_MAPPING, message, cause);
        this.diagnostic = diagnostic;
    }

    public String getDiagnostic() {
        return diagnostic;
    }
}
