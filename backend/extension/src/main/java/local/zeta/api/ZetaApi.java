package local.zeta.api;

import local.zeta.api.files.routes.FilesRoutes;
import local.zeta.api.journal.routes.JournalRoutes;
import local.zeta.api.lifecycle.routes.LifecycleRoutes;

import local.zeta.runtime.ZetaJournal;
import local.zeta.runtime.ZetaService;
import local.zeta.workspace.WorkspaceService;
import com.github.tomakehurst.wiremock.admin.Router;

public final class ZetaApi {
    private final JournalRoutes journalRoutes;
    private final LifecycleRoutes lifecycleRoutes;
    private final FilesRoutes filesRoutes;

    public ZetaApi(WorkspaceService workspace, ZetaService service, ZetaJournal journal) {
        this.journalRoutes = new JournalRoutes(journal, workspace);
        this.lifecycleRoutes = new LifecycleRoutes(service);
        this.filesRoutes = new FilesRoutes(workspace, service);
    }

    public void contributeAdminApiRoutes(Router router) {
        journalRoutes.register(router);

        lifecycleRoutes.register(router);

        filesRoutes.register(router);
    }
}
