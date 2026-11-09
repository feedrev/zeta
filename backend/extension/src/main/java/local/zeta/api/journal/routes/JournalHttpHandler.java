package local.zeta.api.journal.routes;

import local.zeta.api.journal.request.ClearJournalRequestsRequest;
import local.zeta.api.journal.request.GetJournalRequestRequest;
import local.zeta.api.journal.request.ListJournalRequestsRequest;
import local.zeta.api.common.ApiResponses;

import local.zeta.runtime.InvalidJournalInputException;
import local.zeta.runtime.JournalEntryNotFoundException;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.common.url.PathParams;
import com.github.tomakehurst.wiremock.core.Admin;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;

import java.net.HttpURLConnection;
import java.util.function.Supplier;

final class JournalHttpHandler {
    private final JournalController journalController;

    JournalHttpHandler(JournalController journalController) {
        this.journalController = journalController;
    }

    public ResponseDefinition list(Admin admin, ServeEvent event, PathParams params) {
        return guard(() -> ResponseDefinitionBuilder.jsonResponse(
                journalController.list(admin, ListJournalRequestsRequest.from(event.getRequest()))));
    }

    public ResponseDefinition detail(Admin admin, ServeEvent event, PathParams params) {
        return guard(() -> ResponseDefinitionBuilder.jsonResponse(
                journalController.detail(admin, GetJournalRequestRequest.from(event.getRequest(), params))));
    }

    public ResponseDefinition clear(Admin admin, ServeEvent event, PathParams params) {
        return guard(() -> {
            journalController.clear(admin, ClearJournalRequestsRequest.from(event.getRequest()));
            return new ResponseDefinitionBuilder().withStatus(HttpURLConnection.HTTP_NO_CONTENT).build();
        });
    }

    private static ResponseDefinition guard(Supplier<ResponseDefinition> operation) {
        try {
            return operation.get();
        } catch (InvalidJournalInputException failure) {
            return ApiResponses.invalidRequest(failure.getMessage());
        } catch (JournalEntryNotFoundException failure) {
            return ApiResponses.notFound(failure.getMessage());
        } catch (RuntimeException failure) {
            return ApiResponses.internalFailure(failure);
        }
    }
}
