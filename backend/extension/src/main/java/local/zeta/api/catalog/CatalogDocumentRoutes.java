package local.zeta.api.catalog;

import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import local.zeta.api.ApiRequestBody;
import local.zeta.api.ApiTasks;
import local.zeta.api.CatalogAddresses;
import local.zeta.runtime.ZetaService;

public final class CatalogDocumentRoutes {
    private final ZetaService service;
    private final int maxFileBytes;

    public CatalogDocumentRoutes(ZetaService service, int maxFileBytes) {
        this.service = service;
        this.maxFileBytes = maxFileBytes;
    }

    public void register(Router router) {
        router.add(RequestMethod.PUT, "/zeta/api/stubs/mapping", ApiTasks.operation(200, request ->
                service.saveCatalogMapping(CatalogAddresses.stubQuery(request),
                        ApiRequestBody.mapping(request, maxFileBytes)))::execute);
        router.add(RequestMethod.PUT, "/zeta/api/stubs/body", ApiTasks.operation(200, request ->
                service.saveCatalogBody(CatalogAddresses.stubQuery(request),
                        ApiRequestBody.binary(request, maxFileBytes)))::execute);
    }
}
