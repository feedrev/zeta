package local.zeta.api.journal.response;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class ListJournalRequestsResponse {
    private final List<JournalRequestSummaryResponse> requests;
    private final boolean hasMore;
    private final int total;
    private final int limit;
    private final int offset;
    private final List<String> scenarios;

    private ListJournalRequestsResponse(List<JournalRequestSummaryResponse> requests, boolean hasMore,
                                        int total, int limit, int offset, List<String> scenarios) {
        this.requests = List.copyOf(requests);
        this.hasMore = hasMore;
        this.total = total;
        this.limit = limit;
        this.offset = offset;
        this.scenarios = List.copyOf(scenarios);
    }

    public static ListJournalRequestsResponse from(Map<String, Object> result) {
        List<JournalRequestSummaryResponse> requests = new ArrayList<>();
        for (Object row : (List<?>) result.get("requests")) {
            requests.add(JournalRequestSummaryResponse.from((Map<?, ?>) row));
        }
        List<String> scenarios = new ArrayList<>();
        for (Object scenario : (List<?>) result.get("scenarios")) {
            scenarios.add((String) scenario);
        }
        return new ListJournalRequestsResponse(requests, (Boolean) result.get("hasMore"),
                (Integer) result.get("total"), (Integer) result.get("limit"), (Integer) result.get("offset"), scenarios);
    }

    public List<JournalRequestSummaryResponse> getRequests() {
        return requests;
    }

    public boolean getHasMore() {
        return hasMore;
    }

    public int getTotal() {
        return total;
    }

    public int getLimit() {
        return limit;
    }

    public int getOffset() {
        return offset;
    }

    public List<String> getScenarios() {
        return scenarios;
    }
}
