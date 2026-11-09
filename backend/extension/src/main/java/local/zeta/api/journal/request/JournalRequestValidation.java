package local.zeta.api.journal.request;

import local.zeta.runtime.InvalidJournalInputException;
import com.github.tomakehurst.wiremock.http.QueryParameter;
import com.github.tomakehurst.wiremock.http.Request;

import java.util.Arrays;
import java.util.Set;

final class JournalRequestValidation {
    private JournalRequestValidation() {}

    static void validate(Request request, Set<String> allowed) {
        if (request.getBody() != null && request.getBody().length > 0)
            throw new InvalidJournalInputException("Journal requests do not accept a body");
        for (String name : com.github.tomakehurst.wiremock.common.Urls.splitQueryFromUrl(request.getUrl()).keySet())
            if (!allowed.contains(name)) throw new InvalidJournalInputException("Unknown parameter: " + name);
    }

    static String parameter(Request request, String name) {
        QueryParameter value = request.queryParameter(name);
        if (!value.isPresent()) return null;
        if (!value.isSingleValued() || value.firstValue().isEmpty())
            throw new InvalidJournalInputException(name + " must occur once and must not be empty");
        return value.firstValue();
    }

    static Boolean bool(Request request, String name) {
        String value = parameter(request, name);
        if (value == null) return null;
        if (!value.equals("true") && !value.equals("false"))
            throw new InvalidJournalInputException(name + " must be true or false");
        return Boolean.valueOf(value);
    }

    static String filter(Request request) {
        String path = parameter(request, "scenario");
        Boolean none = bool(request, "noScenario");
        if (none != null && !none) throw new InvalidJournalInputException("Use noScenario=true or omit it");
        if (path != null && none != null) throw new InvalidJournalInputException("Choose scenario or noScenario");
        if (path != null && (path.length() > 4096 || path.contains("\\") || path.indexOf('\0') >= 0
                || Arrays.stream(path.split("/", -1)).anyMatch(p -> p.isEmpty() || p.equals(".") || p.equals(".."))))
            throw new InvalidJournalInputException("scenario must be a canonical relative path");
        return none != null ? "" : path;
    }
}
