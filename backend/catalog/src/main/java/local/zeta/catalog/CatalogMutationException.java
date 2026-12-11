package local.zeta.catalog;

import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

/** A structural failure with an explicit outcome for the managed objects. */
public final class CatalogMutationException extends WorkspaceException {
    public enum Outcome { UNCHANGED, APPLIED, UNKNOWN }

    private final Outcome outcome;

    CatalogMutationException(WorkspaceErrorCode code, Outcome outcome, String message, Throwable cause) {
        super(code, message, cause);
        this.outcome = outcome;
    }

    public static Outcome outcomeOf(Throwable failure) {
        return failure instanceof CatalogMutationException
                ? ((CatalogMutationException) failure).outcome : Outcome.UNCHANGED;
    }
}
