package local.zeta.journal.sanitization;

import java.util.Locale;
import java.util.Set;

final class JournalSanitizationRules {
    static final String REDACTED = "[REDACTED]";
    private static final Set<String> SENSITIVE_NAMES = Set.of(
            "authorization", "proxyauthorization",
            "apikey", "xapikey", "xapitoken", "xauthtoken", "accesskey", "xaccesskey",
            "password", "passwd", "pwd",
            "token", "accesstoken", "refreshtoken", "idtoken", "authtoken",
            "clientsecret", "privatekey", "secret", "secretkey",
            "sessiontoken", "sessionid", "sid", "jsessionid", "phpsessid",
            "xsessiontoken", "xsessionid", "cookie", "cookies");

    private JournalSanitizationRules() {}

    static boolean isSensitive(String name) {
        return SENSITIVE_NAMES.contains(normalize(name));
    }

    static String normalize(String name) {
        return name.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
    }
}
