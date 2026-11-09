package local.zeta.wiremock;

import local.zeta.api.ZetaApi;
import local.zeta.ui.ZetaUiRoutes;
import local.zeta.runtime.ZetaJournal;
import local.zeta.runtime.ZetaService;
import local.zeta.wiremock.mapping.WireMockMappingAdapter;
import local.zeta.workspace.WorkspaceService;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.core.Admin;
import com.github.tomakehurst.wiremock.extension.AdminApiExtension;
import com.github.tomakehurst.wiremock.extension.ServeEventListener;
import com.github.tomakehurst.wiremock.extension.Parameters;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;

/** WireMock entry point and minimal component initialization. */
public final class ZetaExtension implements AdminApiExtension, ServeEventListener {
    private final ZetaService service;
    private final ZetaApi api;
    private final ZetaJournal journal;
    private final ZetaUiRoutes uiRoutes = new ZetaUiRoutes();

    public ZetaExtension(Admin admin) { this(WorkspaceService.fromEnvironment(System.getenv()), admin); }

    ZetaExtension(WorkspaceService workspace, Admin admin) {
        WireMockMappingAdapter adapter = new WireMockMappingAdapter(admin);
        this.journal = new ZetaJournal();
        this.service = new ZetaService(workspace, adapter, journal);
        this.api = new ZetaApi(workspace, service, journal);
    }

    @Override public void beforeMatch(ServeEvent event, Parameters parameters) { journal.beforeMatch(event); }
    @Override public void afterMatch(ServeEvent event, Parameters parameters) { journal.afterMatch(event); }

    @Override
    public String getName() {
        return "zeta-extension";
    }

    @Override
    public void start() {
        System.out.println("[zeta-extension] registered class=" + getClass().getName());
    }

    @Override
    public void contributeAdminApiRoutes(Router router) {
        api.contributeAdminApiRoutes(router);
        uiRoutes.register(router);
    }
}
