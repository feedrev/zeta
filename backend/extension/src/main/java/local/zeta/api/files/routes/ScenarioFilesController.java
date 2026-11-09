package local.zeta.api.files.routes;

import local.zeta.api.files.request.CreateScenarioObjectRequest;
import local.zeta.api.files.request.DeleteFileObjectRequest;
import local.zeta.api.files.request.GetFileContentRequest;
import local.zeta.api.files.request.RenameFileObjectRequest;
import local.zeta.api.files.request.SaveFileRequest;
import local.zeta.api.files.response.CreateScenarioObjectResponse;
import local.zeta.api.files.response.GetFileContentResponse;
import local.zeta.api.files.response.GetFilesTreeResponse;
import local.zeta.api.files.response.RenameFileObjectResponse;
import local.zeta.api.files.response.SaveFileResponse;
import local.zeta.runtime.ZetaService;
import local.zeta.workspace.WorkspaceService;
import java.util.Map;

final class ScenarioFilesController {
    private final ZetaService service;
    private final WorkspaceService workspace;

    ScenarioFilesController(ZetaService service, WorkspaceService workspace) {
        this.service = service;
        this.workspace = workspace;
    }

    public GetFilesTreeResponse tree() {
        return new GetFilesTreeResponse(workspace.readScenarioTree());
    }

    public GetFileContentResponse content(GetFileContentRequest request) {
        return new GetFileContentResponse(workspace.readScenarioFile(request.getPath()));
    }

    public SaveFileResponse save(SaveFileRequest request) {
        Map<String, Object> result = service.saveScenarioFile(request.getPath(), request.getContent());
        return new SaveFileResponse((Boolean) result.get("saved"), (Boolean) result.get("mappingUpdated"));
    }

    public CreateScenarioObjectResponse create(CreateScenarioObjectRequest request) {
        service.createScenarioObject(request.getPath(), request.getType());
        return new CreateScenarioObjectResponse(request.getPath(), request.getType());
    }

    public RenameFileObjectResponse rename(RenameFileObjectRequest request) {
        Map<String, Object> result = service.renameScenarioObject(request.getPath(), request.getNewName());
        return new RenameFileObjectResponse((String) result.get("path"));
    }

    public void delete(DeleteFileObjectRequest request) {
        service.deleteScenarioObject(request.getPath());
    }
}
