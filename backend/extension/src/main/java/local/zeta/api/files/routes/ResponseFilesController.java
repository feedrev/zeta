package local.zeta.api.files.routes;

import local.zeta.api.files.request.CreateResponseObjectRequest;
import local.zeta.api.files.request.DeleteFileObjectRequest;
import local.zeta.api.files.request.GetFileContentRequest;
import local.zeta.api.files.request.RenameFileObjectRequest;
import local.zeta.api.files.request.SaveFileRequest;
import local.zeta.api.files.response.CreateResponseObjectResponse;
import local.zeta.api.files.response.GetFileContentResponse;
import local.zeta.api.files.response.GetFilesTreeResponse;
import local.zeta.api.files.response.RenameFileObjectResponse;
import local.zeta.api.files.response.SaveFileResponse;
import local.zeta.workspace.WorkspaceService;
final class ResponseFilesController {
    private final WorkspaceService workspace;

    ResponseFilesController(WorkspaceService workspace) {
        this.workspace = workspace;
    }

    public GetFilesTreeResponse tree() {
        return GetFilesTreeResponse.from(workspace.readResponseTree());
    }

    public GetFileContentResponse content(GetFileContentRequest request) {
        return new GetFileContentResponse(workspace.readResponseFile(request.getPath()));
    }

    public SaveFileResponse save(SaveFileRequest request) {
        workspace.writeResponseFile(request.getPath(), request.getContent());
        return new SaveFileResponse(true, false);
    }

    public CreateResponseObjectResponse create(CreateResponseObjectRequest request) {
        workspace.createResponseObject(request.getPath(), request.getType().equals("directory"));
        return new CreateResponseObjectResponse(request.getPath(), request.getType());
    }

    public RenameFileObjectResponse rename(RenameFileObjectRequest request) {
        String path = workspace.renameResponseObject(request.getPath(), request.getNewName());
        return new RenameFileObjectResponse(path);
    }

    public void delete(DeleteFileObjectRequest request) {
        workspace.deleteResponseObject(request.getPath());
    }
}