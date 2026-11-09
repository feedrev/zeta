package local.zeta.api.journal.request;

import local.zeta.runtime.InvalidJournalInputException;
import com.github.tomakehurst.wiremock.http.Request;

import java.util.Set;

public final class ClearJournalRequestsRequest {
    // An empty string selects events without a scenario; null is rejected by from().
    private final String scenarioFilter;

    ClearJournalRequestsRequest(String scenarioFilter) {
        this.scenarioFilter = scenarioFilter;
    }

    public static ClearJournalRequestsRequest from(Request request) {
        JournalRequestValidation.validate(request, Set.of("scenario", "noScenario"));
        String filter = JournalRequestValidation.filter(request);
        if (filter == null)
            throw new InvalidJournalInputException("scenario or noScenario=true is required for deletion");
        return new ClearJournalRequestsRequest(filter);
    }

    public String getScenarioFilter() {
        return scenarioFilter;
    }
}
