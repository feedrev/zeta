package local.zeta.api.journal.response;

import java.util.Map;

final class JournalRequestSummaryResponse {
    private final String id;
    private final String timestamp;
    private final String scenario;
    private final boolean noScenario;
    private final String method;
    private final String url;
    private final Integer status;
    private final boolean matched;

    private JournalRequestSummaryResponse(String id, String timestamp, String scenario, boolean noScenario,
                                          String method, String url, Integer status, boolean matched) {
        this.id = id;
        this.timestamp = timestamp;
        this.scenario = scenario;
        this.noScenario = noScenario;
        this.method = method;
        this.url = url;
        this.status = status;
        this.matched = matched;
    }

    static JournalRequestSummaryResponse from(Map<?, ?> row) {
        return new JournalRequestSummaryResponse((String) row.get("id"), (String) row.get("timestamp"),
                (String) row.get("scenario"), (Boolean) row.get("noScenario"), (String) row.get("method"),
                (String) row.get("url"), (Integer) row.get("status"), (Boolean) row.get("matched"));
    }

    public String getId() {
        return id;
    }

    public String getTimestamp() {
        return timestamp;
    }

    public String getScenario() {
        return scenario;
    }

    public boolean isNoScenario() {
        return noScenario;
    }

    public String getMethod() {
        return method;
    }

    public String getUrl() {
        return url;
    }

    public Integer getStatus() {
        return status;
    }

    public boolean isMatched() {
        return matched;
    }
}
