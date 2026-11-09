package local.zeta.api.files.routes;

import local.zeta.runtime.ZetaService;
import local.zeta.workspace.WorkspaceService;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.http.RequestMethod;

public final class FilesRoutes {
    private final ScenarioFilesHttpHandler scenarioFilesHandler;
    private final ResponseFilesHttpHandler responseFilesHandler;

    public FilesRoutes(WorkspaceService workspace, ZetaService service) {
        ScenarioFilesController scenarioFilesController = new ScenarioFilesController(service, workspace);
        this.scenarioFilesHandler = new ScenarioFilesHttpHandler(scenarioFilesController);
        this.responseFilesHandler = new ResponseFilesHttpHandler(new ResponseFilesController(workspace));
    }

    public void register(Router router) {
        router.add(RequestMethod.GET, "/zeta/api/files/scenarios", scenarioFilesHandler::tree);
        router.add(RequestMethod.GET, "/zeta/api/files/scenarios/content", scenarioFilesHandler::content);
        router.add(RequestMethod.PUT, "/zeta/api/files/scenarios/content", scenarioFilesHandler::save);
        router.add(RequestMethod.POST, "/zeta/api/files/scenarios", scenarioFilesHandler::create);
        router.add(RequestMethod.PATCH, "/zeta/api/files/scenarios", scenarioFilesHandler::rename);
        router.add(RequestMethod.DELETE, "/zeta/api/files/scenarios", scenarioFilesHandler::delete);

        router.add(RequestMethod.GET, "/zeta/api/files/responses", responseFilesHandler::tree);
        router.add(RequestMethod.GET, "/zeta/api/files/responses/content", responseFilesHandler::content);
        router.add(RequestMethod.PUT, "/zeta/api/files/responses/content", responseFilesHandler::save);
        router.add(RequestMethod.POST, "/zeta/api/files/responses", responseFilesHandler::create);
        router.add(RequestMethod.PATCH, "/zeta/api/files/responses", responseFilesHandler::rename);
        router.add(RequestMethod.DELETE, "/zeta/api/files/responses", responseFilesHandler::delete);
    }
}
