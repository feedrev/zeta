package local.zeta.runtime;

import java.util.Map;
import java.util.UUID;

final class JournalAttributionSnapshot {
    final String scenario;
    final long revision;
    final Map<UUID, String> sources;

    JournalAttributionSnapshot(String scenario, long revision, Map<UUID, String> sources) {
        this.scenario = scenario;
        this.revision = revision;
        this.sources = sources;
    }
}
