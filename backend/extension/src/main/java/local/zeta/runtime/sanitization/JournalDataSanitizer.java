package local.zeta.runtime.sanitization;

import com.github.tomakehurst.wiremock.http.HttpHeader;
import com.github.tomakehurst.wiremock.http.HttpHeaders;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static local.zeta.runtime.sanitization.JournalSanitizationRules.REDACTED;
import static local.zeta.runtime.sanitization.JournalSanitizationRules.isSensitive;
import static local.zeta.runtime.sanitization.JournalSanitizationRules.normalize;

public final class JournalDataSanitizer {
    private static final String ENCODED_REDACTED = "%5BREDACTED%5D";
    private static final int MAX_DIFF_BYTES = 1024 * 1024;
    // Normalized words: api_key and api-key are covered by apikey.
    private static final List<String> DIFF_SENSITIVE_WORDS = List.of(
            "authorization", "bearer", "token", "password", "passwd",
            "secret", "apikey", "cookie", "sessionid");
    private final JournalBodySanitizer bodySanitizer = new JournalBodySanitizer();

    public String body(byte[] source, HttpHeaders headers) {
        return bodySanitizer.body(source, headers);
    }

    /** Heuristic only; reports without suspicious words are returned verbatim. */
    public String diff(String report) {
        if (report == null || report.length() > MAX_DIFF_BYTES) return REDACTED;
        try {
            if (report.getBytes(StandardCharsets.UTF_8).length > MAX_DIFF_BYTES) return REDACTED;
            String normalized = normalize(report);
            for (String word : DIFF_SENSITIVE_WORDS) {
                if (normalized.contains(word)) return REDACTED;
            }
            return report;
        } catch (RuntimeException failure) {
            return REDACTED;
        }
    }

    public String url(String value) {
        if (value == null || value.isEmpty()) return value;
        try {
            URI uri = new URI(value);
            if (uri.isOpaque() || ((uri.isAbsolute() || value.startsWith("//"))
                    && uri.getRawAuthority() == null)) return REDACTED;
            if (uri.getRawAuthority() != null) uri = uri.parseServerAuthority();

            int fragment = value.indexOf('#');
            String withoutFragment = fragment < 0 ? value : value.substring(0, fragment);
            int query = withoutFragment.indexOf('?');
            String prefix = query < 0 ? withoutFragment : withoutFragment.substring(0, query);
            String userInfo = uri.getRawUserInfo();
            if (userInfo != null) {
                int authorityStart = uri.getScheme() == null ? 2 : uri.getScheme().length() + 3;
                prefix = prefix.substring(0, authorityStart) + ENCODED_REDACTED
                        + prefix.substring(authorityStart + userInfo.length());
            }

            StringBuilder result = new StringBuilder(prefix);
            if (query >= 0) result.append('?').append(query(withoutFragment.substring(query + 1)));
            if (fragment >= 0) result.append('#').append(ENCODED_REDACTED);
            return result.toString();
        } catch (URISyntaxException | CharacterCodingException | RuntimeException failure) {
            return REDACTED;
        }
    }

    public Map<String, List<String>> headers(HttpHeaders value) {
        if (value == null) return Map.of();
        try {
            Map<String, List<String>> result = new LinkedHashMap<>();
            for (HttpHeader header : value.all()) {
                String name = header.key();
                if (!isToken(name)) return Map.of();
                String normalized = normalize(name);
                List<String> values = new ArrayList<>();
                for (String item : header.values()) values.add(headerValue(normalized, item));
                result.put(name, List.copyOf(values));
            }
            return Collections.unmodifiableMap(result);
        } catch (RuntimeException failure) {
            return Map.of();
        }
    }

    private static String query(String value) throws CharacterCodingException {
        String[] parameters = value.split("&", -1);
        for (int i = 0; i < parameters.length; i++) {
            String parameter = parameters[i];
            int equals = parameter.indexOf('=');
            String name = equals < 0 ? parameter : parameter.substring(0, equals);
            String decodedName = decode(name);
            if (isSensitive(decodedName)) {
                parameters[i] = name + "=" + ENCODED_REDACTED;
            }
        }
        return String.join("&", parameters);
    }

    private static String decode(String value) throws CharacterCodingException {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < value.length();) {
            char c = value.charAt(i);
            if (c != '%') {
                result.append(c == '+' ? ' ' : c);
                i++;
                continue;
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            while (i < value.length() && value.charAt(i) == '%') {
                if (i + 2 >= value.length()) throw new IllegalArgumentException();
                int high = Character.digit(value.charAt(i + 1), 16);
                int low = Character.digit(value.charAt(i + 2), 16);
                if (high < 0 || low < 0) throw new IllegalArgumentException();
                bytes.write((high << 4) | low);
                i += 3;
            }
            result.append(StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes.toByteArray())));
        }
        return result.toString();
    }

    private String headerValue(String name, String value) {
        if (!isHeaderValue(value)) return REDACTED;
        if ("setcookie".equals(name)) return REDACTED;
        if ("cookie".equals(name)) return cookies(value);
        if (isSensitive(name)) return REDACTED;
        if ("referer".equals(name) || "location".equals(name) || "contentlocation".equals(name)) {
            return url(value);
        }
        return value;
    }

    private static String cookies(String value) {
        if (value.isEmpty()) return value;
        List<String> result = new ArrayList<>();
        for (String item : value.split(";", -1)) {
            String cookie = item.trim();
            int equals = cookie.indexOf('=');
            if (equals < 1) return REDACTED;
            String name = cookie.substring(0, equals);
            if (!isToken(name) || !isCookieValue(cookie.substring(equals + 1))) return REDACTED;
            result.add(name + "=" + REDACTED);
        }
        return String.join("; ", result);
    }

    private static boolean isCookieValue(String value) {
        int start = 0;
        int end = value.length();
        if (value.startsWith("\"")) {
            if (end < 2 || value.charAt(end - 1) != '"') return false;
            start++;
            end--;
        }
        for (int i = start; i < end; i++) {
            char c = value.charAt(i);
            if (!(c == 0x21 || (c >= 0x23 && c <= 0x2b) || (c >= 0x2d && c <= 0x3a)
                    || (c >= 0x3c && c <= 0x5b) || (c >= 0x5d && c <= 0x7e))) return false;
        }
        return true;
    }

    private static boolean isToken(String value) {
        if (value == null || value.isEmpty()) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || "!#$%&'*+-.^_\u0060|~".indexOf(c) >= 0)) return false;
        }
        return true;
    }

    private static boolean isHeaderValue(String value) {
        if (value == null) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if ((c < 0x20 && c != '\t') || c == 0x7f) return false;
        }
        return true;
    }
}
