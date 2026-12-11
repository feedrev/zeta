package local.zeta.api.journal.request;

import local.zeta.runtime.InvalidJournalInputException;
import com.github.tomakehurst.wiremock.common.url.PathParams;
import com.github.tomakehurst.wiremock.http.Request;

import java.util.Set;
import java.util.UUID;

public final class GetJournalRequestRequest {
    private final UUID id;

    GetJournalRequestRequest(UUID id) {
        this.id = id;
    }

    public static GetJournalRequestRequest from(Request request, PathParams params) {
        JournalRequestValidation.validate(request, Set.of());
        return new GetJournalRequestRequest(parseId(params.get("id")));
    }

    public static UUID parseId(String id) {
        try {
            UUID uuid = UUID.fromString(id);
            if (!uuid.toString().equalsIgnoreCase(id)) throw new IllegalArgumentException();
            return uuid;
        } catch (RuntimeException error) {
            throw new InvalidJournalInputException("Invalid request UUID");
        }
    }

    public UUID getId() {
        return id;
    }
}
