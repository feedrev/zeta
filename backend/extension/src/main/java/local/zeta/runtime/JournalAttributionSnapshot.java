package local.zeta.runtime;

import local.zeta.catalog.StubAddress;

import java.util.Map;
import java.util.UUID;

final class JournalAttributionSnapshot {
    final String scenario;
    final long revision;
    final Map<UUID, String> sources;
    final Map<UUID, StubAddress> catalogSources;

    JournalAttributionSnapshot(String scenario, long revision, Map<UUID, String> sources,
                               Map<UUID, StubAddress> catalogSources) {
        this.scenario = scenario;
        this.revision = revision;
        this.sources = Map.copyOf(sources);
        this.catalogSources = Map.copyOf(catalogSources);
    }
}
