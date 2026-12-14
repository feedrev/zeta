package local.zeta.wiremock;

import local.zeta.api.catalog.CatalogDocumentRoutes;
import local.zeta.api.catalog.CatalogJournalRoutes;
import local.zeta.api.catalog.CatalogReadRoutes;
import local.zeta.api.catalog.CatalogRuntimeRoutes;
import local.zeta.api.catalog.CatalogStructureRoutes;
import local.zeta.catalog.Catalog;
import local.zeta.catalog.ScenarioAddress;
import local.zeta.catalog.StubAddress;
import local.zeta.ui.ZetaUiRoutes;
import local.zeta.runtime.CatalogStructure;
import local.zeta.runtime.JournalMatch;
import local.zeta.runtime.ZetaJournal;
import local.zeta.runtime.ZetaService;
import local.zeta.wiremock.mapping.WireMockMappingAdapter;
import local.zeta.workspace.WorkspaceException;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.core.Admin;
import com.github.tomakehurst.wiremock.extension.AdminApiExtension;
import com.github.tomakehurst.wiremock.extension.ServeEventListener;
import com.github.tomakehurst.wiremock.extension.Parameters;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** WireMock entry point and minimal component initialization. */
public final class ZetaExtension implements AdminApiExtension, ServeEventListener {
    private final Catalog catalog;
    private final Admin admin;
    private final ZetaService service;
    private final ZetaJournal journal;
    private final ZetaUiRoutes uiRoutes = new ZetaUiRoutes();

    ZetaExtension(Catalog catalog, Admin admin) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.admin = admin;
        this.journal = new ZetaJournal();
        this.service = ZetaService.forCatalog(catalog, new WireMockMappingAdapter(admin), journal);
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

    public Map<String, Object> listJournal(boolean unmatchedOnly, int limit, int offset) {
        return listJournal(JournalMatch.fromUnmatchedOnly(unmatchedOnly), limit, offset);
    }

    /** Each summary includes the historical StubAddress in source when it could be established. */
    public Map<String, Object> listJournal(JournalMatch match, int limit, int offset) {
        return journal.listCatalog(admin, match, limit, offset);
    }

    /** Includes the historical source and whether that address is currently accessible. */
    public Map<String, Object> journalDetail(UUID id) {
        Map<String, Object> detail = journal.catalogDetail(admin, id);
        StubAddress source = (StubAddress) detail.get("source");
        detail.put("sourceAvailable", source != null && isJournalSourceAvailable(source));
        return detail;
    }

    public boolean isJournalSourceAvailable(StubAddress source) {
        Objects.requireNonNull(source, "source");
        try {
            catalog.readMapping(source);
            return true;
        } catch (WorkspaceException | SecurityException unavailable) {
            return false;
        }
    }

    public void clearJournal() {
        service.clearCatalogJournal();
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
        new CatalogStructureRoutes(catalogStructure()).register(router);
        new CatalogDocumentRoutes(catalog, this).register(router);
        new CatalogRuntimeRoutes(this).register(router);
        new CatalogJournalRoutes(this).register(router);
        uiRoutes.register(router);
    }
}
