package local.zeta.api.guard;

import com.github.tomakehurst.wiremock.common.Urls;
import com.github.tomakehurst.wiremock.extension.requestfilter.AdminRequestFilterV2;
import com.github.tomakehurst.wiremock.extension.requestfilter.RequestFilterAction;
import com.github.tomakehurst.wiremock.http.Request;
import com.github.tomakehurst.wiremock.http.RequestMethod;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import local.zeta.api.ApiResponses;

import java.util.List;
import java.util.Locale;

/** Rejects unwanted browser requests before admin routing and DTO parsing. */
public final class ZetaRequestGuard implements AdminRequestFilterV2 {
    private final AllowedOrigins allowedOrigins;

    public ZetaRequestGuard(String configuredOrigins) {
        this.allowedOrigins = new AllowedOrigins(configuredOrigins);
    }

    @Override public String getName() { return "zeta-request-guard"; }

    @Override
    public RequestFilterAction filter(Request request, ServeEvent event) {
        // Match the effective routing key of WireMock 3.13.2, including its admin-root removal.
        String path = Urls.getPath(request.getUrl().replace("/__admin", ""));
        boolean read = request.getMethod().equals(RequestMethod.GET) || request.getMethod().equals(RequestMethod.HEAD);
        if (!within(path, "/zeta") || request.getMethod().equals(RequestMethod.OPTIONS)
                || (read && !within(path, "/zeta/api"))) {
            return RequestFilterAction.continueWith(request);
        }
        try {
            if (!hasMethodOverride(request) && permitted(request, read)) {
                return RequestFilterAction.continueWith(request);
            }
        } catch (IllegalArgumentException failure) {
            // Missing, malformed and ambiguous browser metadata must never select the client fallback.
        }
        return RequestFilterAction.stopWith(ApiResponses.requestOriginDenied());
    }

    private boolean permitted(Request request, boolean read) {
        String origin = singleHeader(request, "Origin");
        String site = singleHeader(request, "Sec-Fetch-Site");
        String marker = singleHeader(request, "X-Zeta-Request");
        if (marker != null && !marker.equals("1")) return false;
        if (site != null && !site.equals("same-origin")) return false;
        if (origin != null) return allowedOrigins.contains(origin);
        boolean fetchMetadata = request.getAllHeaderKeys().stream()
                .anyMatch(key -> key.toLowerCase(Locale.ROOT).startsWith("sec-fetch-"));
        if (read) return site != null || !fetchMetadata;
        return !fetchMetadata && "1".equals(marker);
    }

    private static String singleHeader(Request request, String name) {
        if (!hasHeader(request, name)) return null;
        List<String> values = request.header(name).getValues();
        if (values.size() != 1 || values.get(0) == null) throw new IllegalArgumentException();
        String value = values.get(0);
        int start = 0, end = value.length();
        while (start < end && ows(value.charAt(start))) start++;
        while (end > start && ows(value.charAt(end - 1))) end--;
        value = value.substring(start, end);
        if (value.isEmpty() || value.chars().anyMatch(c -> c < 32 || c >= 127)) {
            throw new IllegalArgumentException();
        }
        return value;
    }

    private static boolean ows(char c) { return c == ' ' || c == '\t'; }

    private static boolean hasHeader(Request request, String name) {
        return request.getAllHeaderKeys().stream().anyMatch(name::equalsIgnoreCase);
    }

    private static boolean hasMethodOverride(Request request) {
        return hasHeader(request, "X-HTTP-Method") || hasHeader(request, "X-HTTP-Method-Override")
                || hasHeader(request, "X-Method-Override") || request.queryParameter("_method").isPresent();
    }

    private static boolean within(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }
}
