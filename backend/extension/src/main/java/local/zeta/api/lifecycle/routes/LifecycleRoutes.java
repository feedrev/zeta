package local.zeta.api.lifecycle.routes;

import local.zeta.runtime.ZetaService;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.http.RequestMethod;

public final class LifecycleRoutes {
    private final ScenarioHttpHandler scenarioHandler;

    public LifecycleRoutes(ZetaService service) {
        this.scenarioHandler = new ScenarioHttpHandler(new ScenarioController(service));
    }

    public void register(Router router) {
        router.add(RequestMethod.GET, "/zeta/api/scenarios", scenarioHandler::list);
        router.add(RequestMethod.POST, "/zeta/api/scenarios/activate", scenarioHandler::activate);
        router.add(RequestMethod.POST, "/zeta/api/scenarios/stop", scenarioHandler::stop);
    }
}
