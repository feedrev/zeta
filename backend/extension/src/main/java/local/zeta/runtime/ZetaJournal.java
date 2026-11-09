package local.zeta.runtime;

import local.zeta.runtime.sanitization.JournalDataSanitizer;
import local.zeta.workspace.WorkspaceException;
import local.zeta.workspace.WorkspaceService;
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
    static final String SCENARIO = "ZETA_SCENARIO";
    static final String SOURCE = "ZETA_SOURCE";
    private final JournalDataSanitizer sanitizer = new JournalDataSanitizer();
    private volatile JournalAttributionSnapshot journalSnapshot = new JournalAttributionSnapshot(null, 0, Map.of());

    // Called only under the coordinator's monitor; callbacks read the volatile snapshot without it.
    void publishWithSources(ScenarioState state) {
        String activeScenario = state.activeScenario();
        Map<UUID, String> sources = new LinkedHashMap<>();
        if (activeScenario != null) state.installedSnapshot().forEach((path, id) -> sources.put(id, path));
        publishSnapshot(activeScenario, sources);
    }

    void publishWithoutSources(ScenarioState state) {
        publishSnapshot(state.activeScenario(), Map.of());
    }

    private void publishSnapshot(String activeScenario, Map<UUID, String> sources) {
        journalSnapshot = new JournalAttributionSnapshot(activeScenario, journalSnapshot.revision + 1, Map.copyOf(sources));
    }

    public void beforeMatch(ServeEvent event) {
        JournalAttributionSnapshot snapshot = journalSnapshot;
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("noScenario", snapshot.scenario == null);
        if (snapshot.scenario != null) data.put("scenario", snapshot.scenario);
        data.put("revision", snapshot.revision);
        event.appendSubEvent(SCENARIO, data);
    }

    public void afterMatch(ServeEvent event) {
        Map<String, Object> attribution = attribution(event);
        JournalAttributionSnapshot snapshot = journalSnapshot;
        if (attribution == null || !event.getWasMatched() || event.getStubMapping() == null
                || !(attribution.get("revision") instanceof Number)
                || ((Number) attribution.get("revision")).longValue() != snapshot.revision) return;
        String path = snapshot.sources.get(event.getStubMapping().getId());
        if (path != null) event.appendSubEvent(SOURCE, Map.of("sourcePath", path));
    }

    private static Map<String, Object> attribution(ServeEvent event) {
        return data(event, SCENARIO);
    }

    private static Map<String, Object> data(ServeEvent event, String type) {
        return event.getSubEvents().stream().filter(item -> type.equals(item.getType()))
                .map(SubEvent::getData).findFirst().orElse(null);
    }

    private static String scenario(ServeEvent event) {
        Object value = attribution(event).get("scenario");
        return value instanceof String ? (String) value : null;
    }

    private static List<ServeEvent> events(Admin admin) {
        return admin.getServeEvents().getServeEvents().stream()
                .filter(event -> attribution(event) != null).collect(Collectors.toList());
    }

    private static boolean accepts(ServeEvent event, String filter) {
        return filter == null || Objects.equals(filter.isEmpty() ? null : filter, scenario(event));
    }

    public Map<String, Object> list(Admin admin, String filter, Boolean unmatched, int limit, int offset) {
        List<ServeEvent> all = events(admin);
        List<String> scenarios = all.stream().map(ZetaJournal::scenario).filter(Objects::nonNull)
                .distinct().sorted().collect(Collectors.toList());
        List<ServeEvent> selected = all.stream().filter(event -> accepts(event, filter))
                .filter(event -> unmatched == null || !unmatched || !event.getWasMatched())
                .collect(Collectors.toList());
        List<Map<String, Object>> page = selected.stream().skip(offset).limit(limit)
                .map(this::summary).collect(Collectors.toList());
        return Map.of("requests", page, "hasMore", (long) offset + page.size() < selected.size(),
                "total", selected.size(), "limit", limit, "offset", offset, "scenarios", scenarios);
    }

    public void clear(Admin admin, String filter) {
        if (filter == null)
            throw new InvalidJournalInputException("scenario or noScenario=true is required for deletion");
        for (ServeEvent event : events(admin))
            if (accepts(event, filter)) admin.removeServeEvent(event.getId());
    }

    public Map<String, Object> detail(Admin admin, UUID id, WorkspaceService workspace) {
        var result = admin.getServedStub(id);
        if (!result.isPresent() || attribution(result.getItem()) == null)
            throw new JournalEntryNotFoundException("Request no longer exists in the journal");
        ServeEvent event = result.getItem();
        Map<String, Object> detail = summary(event);
        HttpHeaders requestHeaders = event.getRequest().getHeaders();
        Map<String, Object> requestData = new LinkedHashMap<>();
        requestData.put("timestamp", detail.get("timestamp"));
        requestData.put("method", event.getRequest().getMethod().getName());
        requestData.put("url", detail.get("url"));
        requestData.put("headers", sanitizer.headers(requestHeaders));
        requestData.put("body", sanitizer.body(event.getRequest().getBody(), requestHeaders));
        detail.put("request", requestData);
        detail.put("response", response(event));
        if (event.getWasMatched() && event.getStubMapping() != null) {
            Map<String, Object> mapping = new LinkedHashMap<>();
            mapping.put("id", event.getStubMapping().getId().toString());
            mapping.put("definition", event.getStubMapping());
            Map<String, Object> source = data(event, SOURCE);
            if (source != null && source.get("sourcePath") instanceof String) {
                String path = (String) source.get("sourcePath");
                boolean available;
                try { workspace.readScenarioFile(path); available = true; }
                catch (WorkspaceException error) { available = false; }
                mapping.put("file", Map.of("path", path, "available", available));
            }
            detail.put("mapping", mapping);
        }
        return detail;
    }

    private Map<String, Object> summary(ServeEvent event) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", event.getId().toString());
        row.put("timestamp", event.getRequest().getLoggedDate().toInstant().toString());
        row.put("scenario", scenario(event));
        row.put("noScenario", scenario(event) == null);
        row.put("method", event.getRequest().getMethod().getName());
        row.put("url", sanitizer.url(event.getRequest().getUrl()));
        row.put("status", event.getResponse() == null ? null : event.getResponse().getStatus());
        row.put("matched", event.getWasMatched());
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
