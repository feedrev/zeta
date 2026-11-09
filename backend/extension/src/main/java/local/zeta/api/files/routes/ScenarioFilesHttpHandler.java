package local.zeta.api.files.routes;

import local.zeta.api.files.request.CreateScenarioObjectRequest;
import local.zeta.api.files.request.DeleteFileObjectRequest;
import local.zeta.api.files.request.GetFileContentRequest;
import local.zeta.api.files.request.RenameFileObjectRequest;
import local.zeta.api.files.request.SaveFileRequest;
import local.zeta.api.common.ApiResponses;
import local.zeta.api.common.InvalidRequestException;

import local.zeta.runtime.ScenarioException;
import local.zeta.wiremock.mapping.MappingException;
import local.zeta.workspace.WorkspaceException;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.common.url.PathParams;
import com.github.tomakehurst.wiremock.core.Admin;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;

import java.net.HttpURLConnection;
import java.util.function.Supplier;

final class ScenarioFilesHttpHandler {
    private final ScenarioFilesController scenarioFilesController;

    ScenarioFilesHttpHandler(ScenarioFilesController scenarioFilesController) {
        this.scenarioFilesController = scenarioFilesController;
    }

    public ResponseDefinition tree(Admin admin, ServeEvent event, PathParams params) {
        return FileHttpResponses.handleFile(() -> {
            FileRequestValidation.validateTree(event.getRequest());

            return scenarioFilesController.tree();
        });
    }

    public ResponseDefinition content(Admin admin, ServeEvent event, PathParams params) {
        return FileHttpResponses.handleFile(() ->
                scenarioFilesController.content(GetFileContentRequest.from(event.getRequest()))
        );
    }

    public ResponseDefinition save(Admin admin, ServeEvent event, PathParams params) {
        return handleScenarioFile(() ->
                scenarioFilesController.save(SaveFileRequest.from(event.getRequest())),
                HttpURLConnection.HTTP_OK
        );
    }

    public ResponseDefinition create(Admin admin, ServeEvent event, PathParams params) {
        return handleScenarioFile(() ->
                scenarioFilesController.create(CreateScenarioObjectRequest.from(event.getRequest())),
                HttpURLConnection.HTTP_CREATED
        );
    }

    public ResponseDefinition rename(Admin admin, ServeEvent event, PathParams params) {
        return handleScenarioFile(() ->
                scenarioFilesController.rename(RenameFileObjectRequest.from(event.getRequest())),
                HttpURLConnection.HTTP_OK
        );
    }

    public ResponseDefinition delete(Admin admin, ServeEvent event, PathParams params) {
        return handleScenarioFile(() -> {
            scenarioFilesController.delete(DeleteFileObjectRequest.from(event.getRequest()));
            return null;
        }, HttpURLConnection.HTTP_NO_CONTENT);
    }

    private static ResponseDefinition handleScenarioFile(Supplier<?> operation, int status) {
        try {
            Object result = operation.get();

            switch (status) {
                case HttpURLConnection.HTTP_NO_CONTENT:
                    return new ResponseDefinitionBuilder().withStatus(status).build();
                default:
                    return ResponseDefinitionBuilder.jsonResponse(result, status);
            }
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
}
