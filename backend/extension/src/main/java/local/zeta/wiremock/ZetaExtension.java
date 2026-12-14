package local.zeta.wiremock;

import local.zeta.api.catalog.CatalogDocumentRoutes;
import local.zeta.api.catalog.CatalogJournalRoutes;
import local.zeta.api.catalog.CatalogReadRoutes;
import local.zeta.api.catalog.CatalogRuntimeRoutes;
import local.zeta.api.catalog.CatalogStructureRoutes;
import local.zeta.catalog.Catalog;
import local.zeta.journal.ZetaJournal;
import local.zeta.runtime.ZetaService;
import local.zeta.ui.ZetaUiRoutes;
import local.zeta.wiremock.mapping.WireMockMappingAdapter;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.core.Admin;
import com.github.tomakehurst.wiremock.extension.AdminApiExtension;
import com.github.tomakehurst.wiremock.extension.ServeEventListener;
import com.github.tomakehurst.wiremock.extension.Parameters;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;

import java.util.Objects;

/** WireMock entry point and minimal component initialization. */
public final class ZetaExtension implements AdminApiExtension, ServeEventListener {
    private final Catalog catalog;
    private final ZetaService service;
    private final ZetaJournal journal;
    private final ZetaUiRoutes uiRoutes = new ZetaUiRoutes();

    ZetaExtension(Catalog catalog, Admin admin) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.journal = new ZetaJournal(admin, catalog);
        this.service = new ZetaService(catalog, new WireMockMappingAdapter(admin), journal);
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
        // WireMock 3.13.2 looks up the URL template by AdminTask class.
        // Keep a separate ::execute reference at each Catalog router.add call.
        new CatalogReadRoutes(catalog).register(router);
        new CatalogStructureRoutes(service.catalogStructure()).register(router);
        new CatalogDocumentRoutes(service, catalog.maxFileBytes()).register(router);
        new CatalogRuntimeRoutes(service).register(router);
        new CatalogJournalRoutes(journal, service::clearCatalogJournal).register(router);
        uiRoutes.register(router);
    }
}
