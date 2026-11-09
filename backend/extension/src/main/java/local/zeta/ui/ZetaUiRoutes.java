package local.zeta.ui;

import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.http.RequestMethod;

public final class ZetaUiRoutes {
    private final ZetaUiHandler handler = new ZetaUiHandler();

    public void register(Router router) {
        router.add(RequestMethod.GET, "/zeta/**",
                (admin, event, pathParams) -> handler.handle(event.getRequest().getUrl()));
    }
}
