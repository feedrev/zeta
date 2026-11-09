package local.zeta.api.journal.routes;

import local.zeta.runtime.ZetaJournal;
import local.zeta.workspace.WorkspaceService;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.http.RequestMethod;

public final class JournalRoutes {
    private final JournalHttpHandler journalHandler;

    public JournalRoutes(ZetaJournal journal, WorkspaceService workspace) {
        this.journalHandler = new JournalHttpHandler(new JournalController(journal, workspace));
    }

    public void register(Router router) {
        router.add(RequestMethod.GET, "/zeta/api/requests", journalHandler::list);
        router.add(RequestMethod.GET, "/zeta/api/requests/{id}", journalHandler::detail);
        router.add(RequestMethod.DELETE, "/zeta/api/requests", journalHandler::clear);
    }
}
