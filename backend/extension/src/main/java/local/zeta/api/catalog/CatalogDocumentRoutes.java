package local.zeta.api.catalog;

import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import local.zeta.api.common.CatalogAddresses;
import local.zeta.api.common.CatalogRequestBody;
import local.zeta.catalog.Catalog;
import local.zeta.wiremock.ZetaExtension;

public final class CatalogDocumentRoutes {
    private final Catalog catalog;
    private final ZetaExtension extension;

    public CatalogDocumentRoutes(Catalog catalog, ZetaExtension extension) {
        this.catalog = catalog;
        this.extension = extension;
    }

    public void register(Router router) {
        CatalogFileRoutes.add(router, RequestMethod.PUT, "/stubs/mapping", 200, request ->
                extension.saveCatalogMapping(CatalogAddresses.stubQuery(request),
                        CatalogRequestBody.mapping(request, catalog)));
        CatalogFileRoutes.add(router, RequestMethod.PUT, "/stubs/body", 200, request ->
                extension.saveCatalogBody(CatalogAddresses.stubQuery(request),
                        CatalogRequestBody.binary(request, catalog)));
    }
}
