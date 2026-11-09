package local.zeta.api.common;

import java.net.URI;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Explicit trust configuration, independent of request Host and proxy headers. */
final class AllowedOrigins {
    private final Set<String> origins;

    AllowedOrigins(String configuration) {
        if (configuration == null || configuration.isBlank()) throw invalidConfiguration();
        Set<String> parsed = new HashSet<>();
        try {
            for (String value : configuration.split(",", -1)) parsed.add(normalize(value.trim()));
        } catch (IllegalArgumentException failure) {
            throw invalidConfiguration();
        }
        this.origins = Set.copyOf(parsed);
    }

    boolean contains(String value) {
        try {
            return origins.contains(normalize(value));
        } catch (IllegalArgumentException failure) {
            return false;
        }
    }

    private static String normalize(String value) {
        if (value.isEmpty() || value.chars().anyMatch(c -> c <= 32 || c >= 127)) {
            throw new IllegalArgumentException();
        }
        URI uri = URI.create(value);
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                || host == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || (uri.getRawPath() != null && !uri.getRawPath().isEmpty())
                || uri.getRawAuthority().contains("%") || uri.getRawAuthority().endsWith(":")) {
            throw new IllegalArgumentException();
        }
        int port = uri.getPort();
        if (port != -1 && (port < 1 || port > 65535)) throw new IllegalArgumentException();
        scheme = scheme.toLowerCase(Locale.ROOT);
        if (port == -1) port = scheme.equals("https") ? 443 : 80;
        return scheme + "://" + host.toLowerCase(Locale.ROOT) + ":" + port;
    }

    private static IllegalArgumentException invalidConfiguration() {
        return new IllegalArgumentException("ZETA_ALLOWED_ORIGINS must be an explicit comma-separated list of HTTP(S) origins");
    }
}
