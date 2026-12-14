package local.zeta.runtime;

import local.zeta.catalog.CatalogMutationException.Outcome;

final class StructureMutationResult {
    final Outcome outcome;
    final RuntimeException failure;

    StructureMutationResult(Outcome outcome, RuntimeException failure) {
        this.outcome = outcome;
        this.failure = failure;
    }
}
