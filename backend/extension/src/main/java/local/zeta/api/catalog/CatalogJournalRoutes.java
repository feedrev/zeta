package local.zeta.api.catalog;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.tomakehurst.wiremock.admin.AdminTask;
import com.github.tomakehurst.wiremock.admin.Router;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.common.url.PathParams;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import local.zeta.api.common.CatalogRequestBody;
import local.zeta.api.common.CatalogRequests;
import local.zeta.api.common.CatalogResponses;
import local.zeta.api.common.InvalidRequestException;
import local.zeta.journal.InvalidJournalInputException;
import local.zeta.journal.JournalEntryNotFoundException;
import local.zeta.journal.JournalMatch;
import local.zeta.journal.ZetaJournal;

import java.util.UUID;
import java.util.function.BiFunction;

public final class CatalogJournalRoutes {
    private final ZetaJournal journal;
    private final Runnable clearJournal;

    public CatalogJournalRoutes(ZetaJournal journal, Runnable clearJournal) {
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
                CatalogRequestBody.requireEmpty(request);
                return handler.apply(request, params);
            } catch (InvalidRequestException failure) {
                return CatalogResponses.requestFailure(failure);
            } catch (InvalidJournalInputException failure) {
                return CatalogResponses.requestFailure(failure);
            } catch (JournalEntryNotFoundException failure) {
                return CatalogResponses.journalNotFound();
            } catch (RuntimeException failure) {
                return CatalogResponses.internalFailure(failure);
            }
        };
    }

    private ResponseDefinition list(Request request) {
        ObjectNode query = CatalogRequests.query(request, "match", "limit", "offset");
        JournalMatch match = match(query.path("match").asText("all"));
        int limit = integer(query, "limit", 50);
        int offset = integer(query, "offset", 0);
        return CatalogResponses.json(CatalogJournalJson.page(journal.listCatalog(match, limit, offset)), 200);
    }

    private ResponseDefinition detail(Request request, PathParams params) {
        CatalogRequests.query(request);
        UUID id = parseId(params.get("id"));
        return CatalogResponses.json(CatalogJournalJson.detail(journal.catalogDetail(id)), 200);
    }

    private ResponseDefinition clear(Request request) {
        CatalogRequests.query(request);
        try {
            clearJournal.run();
        } catch (RuntimeException failure) {
            return CatalogResponses.journalClearFailure(failure);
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
