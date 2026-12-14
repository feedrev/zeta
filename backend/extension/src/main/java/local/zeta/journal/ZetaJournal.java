package local.zeta.journal;

import local.zeta.catalog.Catalog;
import local.zeta.catalog.address.ProjectAddress;
import local.zeta.catalog.address.ScenarioAddress;
import local.zeta.catalog.address.StubAddress;
import local.zeta.journal.sanitization.JournalDataSanitizer;
import local.zeta.workspace.WorkspaceException;
import com.github.tomakehurst.wiremock.core.Admin;
import com.github.tomakehurst.wiremock.http.HttpHeader;
import com.github.tomakehurst.wiremock.http.HttpHeaders;
import com.github.tomakehurst.wiremock.http.LoggedResponse;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.github.tomakehurst.wiremock.stubbing.SubEvent;
import com.github.tomakehurst.wiremock.verification.diff.DiffEventData;

import java.util.*;
import java.util.stream.Collectors;

/** Attribution and projections of the native journal; owns no request history. */
public final class ZetaJournal {
    private static final String SCENARIO = "ZETA_SCENARIO";
    private static final String CATALOG_SOURCE = "ZETA_CATALOG_SOURCE";
    private final Admin admin;
    private final Catalog catalog;
    private final JournalDataSanitizer sanitizer = new JournalDataSanitizer();
    private volatile JournalAttributionSnapshot journalSnapshot = new JournalAttributionSnapshot(0, Map.of());

    public ZetaJournal(Admin admin, Catalog catalog) {
        this.admin = admin;
        this.catalog = catalog;
    }

    // Called only under the coordinator's monitor; callbacks read the volatile snapshot without it.
    public void publishSources(Map<UUID, StubAddress> catalogSources) {
        journalSnapshot = new JournalAttributionSnapshot(journalSnapshot.revision + 1, catalogSources);
    }

    public void beforeMatch(ServeEvent event) {
        event.appendSubEvent(SCENARIO, Map.of("revision", journalSnapshot.revision));
    }

    public void afterMatch(ServeEvent event) {
        Map<String, Object> attribution = attribution(event);
        JournalAttributionSnapshot snapshot = journalSnapshot;
        if (attribution == null || !event.getWasMatched() || event.getStubMapping() == null
                || !(attribution.get("revision") instanceof Number)
                || ((Number) attribution.get("revision")).longValue() != snapshot.revision) return;
        UUID id = event.getStubMapping().getId();
        if (id == null) return;
        StubAddress address = snapshot.catalogSources.get(id);
        if (address != null) {
            ScenarioAddress scenario = address.getScenario();
            event.appendSubEvent(CATALOG_SOURCE, Map.of(
                    "project", scenario.getProject().getKey(), "scenario", scenario.getPath(), "stub", address.getName()));
        }
    }

    private static Map<String, Object> attribution(ServeEvent event) {
        return data(event, SCENARIO);
    }

    private static Map<String, Object> data(ServeEvent event, String type) {
        return event.getSubEvents().stream().filter(item -> type.equals(item.getType()))
                .map(SubEvent::getData).findFirst().orElse(null);
    }

    private List<ServeEvent> events() {
        return admin.getServeEvents().getServeEvents().stream()
                .filter(event -> attribution(event) != null).collect(Collectors.toList());
    }

    public Map<String, Object> listCatalog(JournalMatch match, int limit, int offset) {
        Objects.requireNonNull(match, "match");
        if (limit < 1 || limit > 100) throw new InvalidJournalInputException("limit must be between 1 and 100");
        if (offset < 0 || offset > 1000000) throw new InvalidJournalInputException("offset must be between 0 and 1000000");
        List<ServeEvent> events = events();
        List<ServeEvent> selected = match == JournalMatch.ALL ? events
                : events.stream().filter(event -> match.accepts(event.getWasMatched())).collect(Collectors.toList());
        List<Map<String, Object>> page = selected.stream().skip(offset).limit(limit)
                .map(this::catalogSummary).collect(Collectors.toList());
        return Map.of("requests", page, "hasMore", (long) offset + page.size() < selected.size(),
                "total", selected.size(), "limit", limit, "offset", offset);
    }

    public Map<String, Object> catalogDetail(UUID id) {
        ServeEvent event = findEvent(id);
        Map<String, Object> detail = details(event, catalogSummary(event));
        if (event.getWasMatched() && event.getStubMapping() != null) {
            UUID mappingId = event.getStubMapping().getId();
            if (mappingId != null) detail.put("mapping", Map.of("id", mappingId.toString()));
        }
        StubAddress source = (StubAddress) detail.get("source");
        detail.put("sourceAvailable", source != null && isSourceAvailable(source));
        return detail;
    }

    private boolean isSourceAvailable(StubAddress source) {
        try {
            catalog.readMapping(source);
            return true;
        } catch (WorkspaceException | SecurityException unavailable) {
            return false;
        }
    }

    private ServeEvent findEvent(UUID id) {
        var result = admin.getServedStub(id);
        if (!result.isPresent() || attribution(result.getItem()) == null)
            throw new JournalEntryNotFoundException("Request no longer exists in the journal");
        return result.getItem();
    }

    private Map<String, Object> details(ServeEvent event, Map<String, Object> detail) {
        HttpHeaders requestHeaders = event.getRequest().getHeaders();
        Map<String, Object> requestData = new LinkedHashMap<>();
        requestData.put("timestamp", detail.get("timestamp"));
        requestData.put("method", event.getRequest().getMethod().getName());
        requestData.put("url", detail.get("url"));
        requestData.put("headers", sanitizer.headers(requestHeaders));
        requestData.put("body", sanitizer.body(event.getRequest().getBody(), requestHeaders));
        detail.put("request", requestData);
        detail.put("response", response(event));
        return detail;
    }

    private static StubAddress catalogSource(ServeEvent event) {
        Map<String, Object> source = data(event, CATALOG_SOURCE);
        if (source == null || !(source.get("project") instanceof String)
                || !(source.get("scenario") instanceof String) || !(source.get("stub") instanceof String)) {
            return null;
        }
        try {
            ProjectAddress project = new ProjectAddress((String) source.get("project"));
            ScenarioAddress scenario = new ScenarioAddress(project, (String) source.get("scenario"));
            return new StubAddress(scenario, (String) source.get("stub"));
        } catch (WorkspaceException invalidAddress) {
            return null;
        }
    }

    private Map<String, Object> catalogSummary(ServeEvent event) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", event.getId().toString());
        row.put("timestamp", event.getRequest().getLoggedDate().toInstant().toString());
        row.put("method", event.getRequest().getMethod().getName());
        row.put("url", sanitizer.url(event.getRequest().getUrl()));
        row.put("status", event.getResponse() == null ? null : event.getResponse().getStatus());
        row.put("matched", event.getWasMatched());
        row.put("source", catalogSource(event));
        return row;
    }

    private Map<String, Object> response(ServeEvent event) {
        Map<String, Object> result = new LinkedHashMap<>();
        LoggedResponse response = event.getResponse();
        boolean matched = event.getWasMatched();
        if (response != null) {
            result.put("status", response.getStatus());
            if (matched) {
                result.put("headers", headers(response.getHeaders()));
                result.put("body", response.getBodyAsString());
            }
            if (response.getFault() != null) result.put("fault", response.getFault().name());
        }
        if (matched) return result;

        // Never copy native diagnostic body/headers before the report has been checked.
        result.put("headers", Map.of("Content-Type", List.of("text/plain;charset=utf-8")));
        result.put("body", sanitizer.diff(null));
        try {
            event.getDiffSubEvent().ifPresent(item -> {
                DiffEventData diff = item.getDataAs(DiffEventData.class);
                result.put("status", diff.getStatus());
                result.put("body", sanitizer.diff(diff.getReport()));
            });
        } catch (RuntimeException failure) {
            // Malformed diagnostics may contain request data; do not log or expose them.
            result.put("body", sanitizer.diff(null));
        }
        return result;
    }

    private static Map<String, List<String>> headers(HttpHeaders headers) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (headers != null) for (HttpHeader header : headers.all())
            result.put(header.key(), header.values());
        return result;
    }
}
