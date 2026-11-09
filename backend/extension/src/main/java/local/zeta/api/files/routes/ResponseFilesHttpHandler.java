package local.zeta.api.files.routes;

import local.zeta.api.files.request.CreateResponseObjectRequest;
import local.zeta.api.files.request.DeleteFileObjectRequest;
import local.zeta.api.files.request.GetFileContentRequest;
import local.zeta.api.files.request.RenameFileObjectRequest;
import local.zeta.api.files.request.SaveFileRequest;
import com.github.tomakehurst.wiremock.common.url.PathParams;
import com.github.tomakehurst.wiremock.core.Admin;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;

import java.net.HttpURLConnection;

final class ResponseFilesHttpHandler {
    private final ResponseFilesController responseFilesController;

    ResponseFilesHttpHandler(ResponseFilesController responseFilesController) {
        this.responseFilesController = responseFilesController;
    }

    public ResponseDefinition tree(Admin admin, ServeEvent event, PathParams params) {
        return FileHttpResponses.handleFile(() -> {
            FileRequestValidation.validateTree(event.getRequest());

            return responseFilesController.tree();
        });
    }

    public ResponseDefinition content(Admin admin, ServeEvent event, PathParams params) {
        return FileHttpResponses.handleFile(() ->
                responseFilesController.content(GetFileContentRequest.from(event.getRequest()))
        );
    }

    public ResponseDefinition save(Admin admin, ServeEvent event, PathParams params) {
        return FileHttpResponses.handleFile(() ->
                responseFilesController.save(SaveFileRequest.from(event.getRequest()))
        );
    }

    public ResponseDefinition create(Admin admin, ServeEvent event, PathParams params) {
        return FileHttpResponses.handleFile(() ->
                responseFilesController.create(CreateResponseObjectRequest.from(event.getRequest())),
                HttpURLConnection.HTTP_CREATED
        );
    }

    public ResponseDefinition rename(Admin admin, ServeEvent event, PathParams params) {
        return FileHttpResponses.handleFile(() ->
                responseFilesController.rename(RenameFileObjectRequest.from(event.getRequest()))
        );
    }

    public ResponseDefinition delete(Admin admin, ServeEvent event, PathParams params) {
        return FileHttpResponses.handleFile(() -> {
            responseFilesController.delete(
                    DeleteFileObjectRequest.from(event.getRequest())
            );
            return null;
        }, HttpURLConnection.HTTP_NO_CONTENT);
    }
}
