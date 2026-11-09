package local.zeta.api.lifecycle.routes;

import local.zeta.api.lifecycle.request.ActivateScenarioRequest;
import local.zeta.api.lifecycle.response.ScenarioLifecycleResponse;
import local.zeta.runtime.ZetaService;

final class ScenarioController {
    private final ZetaService service;

    ScenarioController(ZetaService service) {
        this.service = service;
    }

    public ScenarioLifecycleResponse list() {
        return ScenarioLifecycleResponse.from(service.scenarios());
    }

    public ScenarioLifecycleResponse activate(ActivateScenarioRequest request) {
        return ScenarioLifecycleResponse.from(service.activate(request.getPath()));
    }

    public ScenarioLifecycleResponse stop() {
        return ScenarioLifecycleResponse.from(service.stop());
    }

}