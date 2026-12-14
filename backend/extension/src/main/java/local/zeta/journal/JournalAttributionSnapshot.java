package local.zeta.journal;

import local.zeta.catalog.address.StubAddress;

import java.util.Map;
import java.util.UUID;

final class JournalAttributionSnapshot {
    final long revision;
    final Map<UUID, StubAddress> catalogSources;

    JournalAttributionSnapshot(long revision, Map<UUID, StubAddress> catalogSources) {
        this.revision = revision;
        this.catalogSources = Map.copyOf(catalogSources);
    }
}
