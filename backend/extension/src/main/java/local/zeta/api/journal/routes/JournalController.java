package local.zeta.api.journal.routes;

import local.zeta.api.journal.request.ClearJournalRequestsRequest;
import local.zeta.api.journal.request.GetJournalRequestRequest;
import local.zeta.api.journal.request.ListJournalRequestsRequest;
import local.zeta.api.journal.response.JournalRequestDetailResponse;
import local.zeta.api.journal.response.ListJournalRequestsResponse;
import local.zeta.runtime.ZetaJournal;
import local.zeta.workspace.WorkspaceService;
import com.github.tomakehurst.wiremock.core.Admin;

final class JournalController {
    private final ZetaJournal journal;
    private final WorkspaceService workspace;

    JournalController(ZetaJournal journal, WorkspaceService workspace) {
        this.journal = journal;
        this.workspace = workspace;
    }

    public ListJournalRequestsResponse list(Admin admin, ListJournalRequestsRequest request) {
        return ListJournalRequestsResponse.from(journal.list(admin, request.getScenarioFilter(),
                request.getUnmatched(), request.getLimit(), request.getOffset()));
    }

    public JournalRequestDetailResponse detail(Admin admin, GetJournalRequestRequest request) {
        return JournalRequestDetailResponse.from(journal.detail(admin, request.getId(), workspace));
    }

    public void clear(Admin admin, ClearJournalRequestsRequest request) {
        journal.clear(admin, request.getScenarioFilter());
    }
}
