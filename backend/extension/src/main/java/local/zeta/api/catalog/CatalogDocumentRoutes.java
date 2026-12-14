package local.zeta.api.catalog;

import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import local.zeta.api.common.CatalogAddresses;
import local.zeta.api.common.CatalogRequestBody;
import local.zeta.runtime.ZetaService;

public final class CatalogDocumentRoutes {
    private final ZetaService service;
    private final int maxFileBytes;

    public CatalogDocumentRoutes(ZetaService service, int maxFileBytes) {
        this.service = service;
        this.maxFileBytes = maxFileBytes;
    }

    public void register(Router router) {
        router.add(RequestMethod.PUT, "/zeta/api/stubs/mapping", CatalogFileRoutes.operation(200, request ->
                service.saveCatalogMapping(CatalogAddresses.stubQuery(request),
                        CatalogRequestBody.mapping(request, maxFileBytes)))::execute);
        router.add(RequestMethod.PUT, "/zeta/api/stubs/body", CatalogFileRoutes.operation(200, request ->
                service.saveCatalogBody(CatalogAddresses.stubQuery(request),
                        CatalogRequestBody.binary(request, maxFileBytes)))::execute);
    }
}
