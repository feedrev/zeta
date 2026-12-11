package local.zeta.wiremock;

import local.zeta.api.ZetaApi;
import local.zeta.catalog.Catalog;
import local.zeta.catalog.ScenarioAddress;
import local.zeta.catalog.StubAddress;
import local.zeta.ui.ZetaUiRoutes;
import local.zeta.runtime.CatalogStructure;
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

import java.util.Map;
import java.util.Objects;

/** WireMock entry point and minimal component initialization. */
public final class ZetaExtension implements AdminApiExtension, ServeEventListener {
    private final ZetaService service;
    private final ZetaApi api;
    private final ZetaJournal journal;
    private final ZetaUiRoutes uiRoutes = new ZetaUiRoutes();

    public ZetaExtension(Admin admin) { this(WorkspaceService.fromEnvironment(System.getenv()), admin); }

    ZetaExtension(WorkspaceService workspace, Admin admin) {
        this(workspace, null, admin);
    }

    /** Assembles a Catalog coordinator for a dedicated WireMock with disposable native mappings. */
    static ZetaExtension forCatalog(Catalog catalog, Admin admin) {
        return new ZetaExtension(null, Objects.requireNonNull(catalog, "catalog"), admin);
    }

    private ZetaExtension(WorkspaceService workspace, Catalog catalog, Admin admin) {
        WireMockMappingAdapter adapter = new WireMockMappingAdapter(admin);
        this.journal = new ZetaJournal();
        if (catalog == null) {
            this.service = new ZetaService(workspace, adapter, journal);
            this.api = new ZetaApi(workspace, service, journal);
        } else {
            this.service = ZetaService.forCatalog(catalog, adapter, journal);
            this.api = null;
        }
    }

    public CatalogStructure catalogStructure() {
        return service.catalogStructure();
    }

    public Map<String, Object> activateCatalogScenario(ScenarioAddress scenario) {
        return service.activateCatalogScenario(scenario);
    }

    public Map<String, Object> saveCatalogMapping(StubAddress address, String content) {
        return service.saveCatalogMapping(address, content);
    }

    public Map<String, Object> saveCatalogBody(StubAddress address, byte[] bytes) {
        return service.saveCatalogBody(address, bytes);
    }

    public Map<String, Object> stopScenario() {
        return service.stop();
    }

    public Map<String, Object> scenarioState() {
        return service.state();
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
        if (api != null) {
            api.contributeAdminApiRoutes(router);
            uiRoutes.register(router);
        }
    }
}
