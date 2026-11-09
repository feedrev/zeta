package local.zeta.api.lifecycle.routes;

import local.zeta.api.lifecycle.request.ActivateScenarioRequest;
import local.zeta.api.lifecycle.response.ScenarioLifecycleResponse;
import local.zeta.api.common.ApiResponses;
import local.zeta.api.common.InvalidRequestException;
import local.zeta.wiremock.mapping.MappingException;

import local.zeta.runtime.ScenarioException;
import local.zeta.workspace.WorkspaceException;
import com.github.tomakehurst.wiremock.common.url.PathParams;
import com.github.tomakehurst.wiremock.core.Admin;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

final class ScenarioHttpHandler {
    private final ScenarioController scenarioController;

    ScenarioHttpHandler(ScenarioController scenarioController) {
        this.scenarioController = scenarioController;
    }

    public ResponseDefinition list(Admin admin, ServeEvent event, PathParams params) {
        return handleLifecycle(() -> {
            Request request = event.getRequest();

            if (request.queryParameter("path").isPresent() || request.queryParameter("scope").isPresent()
                    || (request.getBody() != null && request.getBody().length != 0)) {
                throw new InvalidRequestException("GET scenarios accepts no path, scope or request body");
            }
            return scenarioController.list();
        });
    }

    public ResponseDefinition activate(Admin admin, ServeEvent event, PathParams params) {
        return handleLifecycle(() ->
                scenarioController.activate(ActivateScenarioRequest.from(event.getRequest()))
        );
    }

    public ResponseDefinition stop(Admin admin, ServeEvent event, PathParams params) {
        return handleLifecycle(() -> {
            Request request = event.getRequest();

            if (request.queryParameter("path").isPresent() || request.queryParameter("scope").isPresent()) {
                throw new InvalidRequestException("Scenario lifecycle endpoints do not accept path or scope query parameters");
            }

            if (request.getBody() != null && request.getBody().length != 0) {
                throw new InvalidRequestException("Stop accepts no request body");
            }

            return scenarioController.stop();
        });
    }

    private static ResponseDefinition handleLifecycle(Supplier<ScenarioLifecycleResponse> operation) {
        try {
            return lifecycleResponse(operation.get());
        } catch (InvalidRequestException failure) {
            return ApiResponses.invalidRequest(failure.getMessage());
        } catch (MappingException failure) {
            return ApiResponses.mappingFailure(failure);
        } catch (ScenarioException failure) {
            return ApiResponses.scenarioFailure(failure);
        } catch (WorkspaceException failure) {
            return ApiResponses.workspaceFailure(failure);
        } catch (RuntimeException failure) {
            return ApiResponses.internalFailure(failure);
        }
    }

    private static ResponseDefinition lifecycleResponse(ScenarioLifecycleResponse response) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("activeScenario", response.getActiveScenario());
        state.put("installedMappings", response.getInstalledMappings());
        state.put("cleanupRequired", response.isCleanupRequired());
        if (response.getScenarios() != null) {
            state.put("scenarios", response.getScenarios());
        }
        return ApiResponses.lifecycleResponse(state);
    }
}
