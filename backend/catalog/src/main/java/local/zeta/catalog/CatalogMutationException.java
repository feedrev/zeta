package local.zeta.catalog;

import local.zeta.workspace.WorkspaceErrorCode;
import local.zeta.workspace.WorkspaceException;

/** A structural failure with an explicit outcome for the managed objects. */
public final class CatalogMutationException extends WorkspaceException {
    public enum Outcome { UNCHANGED, APPLIED, UNKNOWN }

    private final Outcome outcome;
    private Object appliedAddress;

    CatalogMutationException(WorkspaceErrorCode code, Outcome outcome, String message, Throwable cause) {
        super(code, message, cause);
        this.outcome = outcome;
    }

    /** The result address for an applied mutation, or null if there is no result object. */
    public Object getAppliedAddress() {
        return appliedAddress;
    }

    void attachAppliedAddress(Object address) {
        if (outcome == Outcome.APPLIED) appliedAddress = address;
    }

    /** Classifies a failure returned by a Catalog mutation. */
    public static Outcome outcomeOf(Throwable failure) {
        Outcome reported = reportedOutcome(failure);
        if (reported != null) return reported;
        return failure instanceof WorkspaceException ? Outcome.UNCHANGED : Outcome.UNKNOWN;
    }

    /** Explicit outcome, if any, used by the filesystem rollback code. */
    static Outcome reportedOutcome(Throwable failure) {
        return failure instanceof CatalogMutationException
                ? ((CatalogMutationException) failure).outcome : null;
    }
}
