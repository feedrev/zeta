package local.zeta.api.journal;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.admin.AdminTask;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.common.url.PathParams;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import local.zeta.api.ApiRequestBody;
import local.zeta.api.ApiRequests;
import local.zeta.api.ApiResponses;
import local.zeta.api.InvalidRequestException;
import local.zeta.journal.InvalidJournalInputException;
import local.zeta.journal.JournalEntryNotFoundException;
import local.zeta.journal.JournalMatch;
import local.zeta.journal.ZetaJournal;

import java.util.UUID;
import java.util.function.BiFunction;

public final class JournalRoutes {
    private final ZetaJournal journal;
    private final Runnable clearJournal;

    public JournalRoutes(ZetaJournal journal, Runnable clearJournal) {
        this.journal = journal;
        this.clearJournal = clearJournal;
    }

    public void register(Router router) {
        router.add(RequestMethod.GET, "/zeta/api/requests", task((request, params) -> list(request))::execute);
        router.add(RequestMethod.GET, "/zeta/api/requests/{id}", task(this::detail)::execute);
        router.add(RequestMethod.DELETE, "/zeta/api/requests", task((request, params) -> clear(request))::execute);
    }

    private static AdminTask task(BiFunction<Request, PathParams, ResponseDefinition> handler) {
        return (admin, event, params) -> {
            try {
                Request request = event.getRequest();
                ApiRequestBody.requireEmpty(request);
                return handler.apply(request, params);
            } catch (InvalidRequestException failure) {
                return ApiResponses.requestFailure(failure);
            } catch (InvalidJournalInputException failure) {
                return ApiResponses.error(400, "INVALID_REQUEST", failure.getMessage());
            } catch (JournalEntryNotFoundException failure) {
                return ApiResponses.error(404, "NOT_FOUND", "Request no longer exists in the journal.");
            } catch (RuntimeException failure) {
                return ApiResponses.internalFailure(failure);
            }
        };
    }

    private ResponseDefinition list(Request request) {
        ObjectNode query = ApiRequests.query(request, "match", "limit", "offset");
        JournalMatch match = match(query.path("match").asText("all"));
        int limit = integer(query, "limit", 50);
        int offset = integer(query, "offset", 0);
        return ApiResponses.json(JournalJson.page(journal.listCatalog(match, limit, offset)), 200);
    }

    private ResponseDefinition detail(Request request, PathParams params) {
        ApiRequests.query(request);
        UUID id = parseId(params.get("id"));
        return ApiResponses.json(JournalJson.detail(journal.catalogDetail(id)), 200);
    }

    private ResponseDefinition clear(Request request) {
        ApiRequests.query(request);
        try {
            clearJournal.run();
        } catch (RuntimeException failure) {
            return ApiResponses.internalFailure(failure, "JOURNAL_CLEAR_FAILED",
                    "Unable to clear the request journal.", "journal");
        }
        return new ResponseDefinitionBuilder().withStatus(204).withHeader("Cache-Control", "no-store").build();
    }

    private static UUID parseId(String id) {
        try {
            UUID uuid = UUID.fromString(id);
            if (!uuid.toString().equalsIgnoreCase(id)) throw new IllegalArgumentException();
            return uuid;
        } catch (RuntimeException error) {
            throw new InvalidJournalInputException("Invalid request UUID");
        }
    }

    private static JournalMatch match(String value) {
        switch (value) {
            case "all": return JournalMatch.ALL;
            case "matched": return JournalMatch.MATCHED;
            case "unmatched": return JournalMatch.UNMATCHED;
            default: throw new InvalidRequestException("match must be all, matched or unmatched");
        }
    }

    private static int integer(ObjectNode query, String name, int fallback) {
        if (!query.has(name)) return fallback;
        String value = query.get(name).textValue();
        try {
            if (!value.matches("[0-9]+")) throw new NumberFormatException();
            return Integer.parseInt(value);
        } catch (NumberFormatException failure) {
            throw new InvalidRequestException(name + " must be a non-negative integer");
        }
    }
}
