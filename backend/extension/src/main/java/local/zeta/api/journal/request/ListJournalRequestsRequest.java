package local.zeta.api.journal.request;

import local.zeta.runtime.InvalidJournalInputException;
import com.github.tomakehurst.wiremock.http.Request;

import java.util.Set;

public final class ListJournalRequestsRequest {
    // null selects all scenarios; an empty string selects events without a scenario.
    private final String scenarioFilter;
    private final Boolean unmatched;
    private final int limit;
    private final int offset;

    ListJournalRequestsRequest(String scenarioFilter, Boolean unmatched, int limit, int offset) {
        this.scenarioFilter = scenarioFilter;
        this.unmatched = unmatched;
        this.limit = limit;
        this.offset = offset;
    }

    public static ListJournalRequestsRequest from(Request request) {
        JournalRequestValidation.validate(request, Set.of("scenario", "noScenario", "unmatched", "limit", "offset"));
        String filter = JournalRequestValidation.filter(request);
        Boolean unmatched = JournalRequestValidation.bool(request, "unmatched");
        int limit = integer(request, "limit", 50, 1, 100);
        int offset = integer(request, "offset", 0, 0, 1000000);
        return new ListJournalRequestsRequest(filter, unmatched, limit, offset);
    }

    public String getScenarioFilter() {
        return scenarioFilter;
    }

    public Boolean getUnmatched() {
        return unmatched;
    }

    public int getLimit() {
        return limit;
    }

    public int getOffset() {
        return offset;
    }

    private static int integer(Request request, String name, int fallback, int min, int max) {
        String value = JournalRequestValidation.parameter(request, name);
        if (value == null) return fallback;
        try {
            if (!value.matches("[0-9]+")) throw new NumberFormatException();
            int parsed = Integer.parseInt(value);
            if (parsed < min || parsed > max) throw new NumberFormatException();
            return parsed;
        } catch (NumberFormatException error) {
            throw new InvalidJournalInputException(name + " must be between " + min + " and " + max);
        }
    }
}
