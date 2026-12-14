package local.zeta.api.common;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;

public final class ApiResponses {
    private ApiResponses() {}

    static ResponseDefinitionBuilder jsonResponseBuilder(String json, int status) {
        return new ResponseDefinitionBuilder()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody(json);
    }

    public static ResponseDefinition requestOriginDenied() {
        return CatalogResponses.error(new CatalogError(403, "REQUEST_ORIGIN_DENIED", "Request origin is not permitted"));
    }
}
