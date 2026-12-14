package local.zeta.journal.sanitization;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;

final class JournalFormSanitizer {
    String sanitize(String value, Charset charset) throws CharacterCodingException {
        if (!charset.newEncoder().canEncode(JournalSanitizationRules.REDACTED)) {
            throw new IllegalArgumentException("Unsupported form encoding");
        }
        String redacted = URLEncoder.encode(JournalSanitizationRules.REDACTED, charset);
        String[] parameters = value.split("&", -1);
        for (int i = 0; i < parameters.length; i++) {
            String parameter = parameters[i];
            int equals = parameter.indexOf('=');
            String name = equals < 0 ? parameter : parameter.substring(0, equals);
            String decodedName = decodeName(name, charset);
            if (equals >= 0) validateValue(parameter.substring(equals + 1));
            if (JournalSanitizationRules.isSensitive(decodedName)) {
                parameters[i] = name + "=" + redacted;
            }
        }
        return String.join("&", parameters);
    }

    private static String decodeName(String value, Charset charset) throws CharacterCodingException {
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
                bytes.write(escapedByte(value, i));
                i += 3;
            }
            result.append(charset.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes.toByteArray())));
        }
        String name = result.toString();
        if (name.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid form name");
        }
        return name;
    }

    private static void validateValue(String value) {
        // Validate escape syntax without decoding or rewriting ordinary values.
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '%') {
                escapedByte(value, i);
                i += 2;
            } else if (Character.isISOControl(c)) {
                throw new IllegalArgumentException("Invalid form value");
            }
        }
    }

    private static int escapedByte(String value, int offset) {
        if (offset + 2 >= value.length()) throw new IllegalArgumentException("Invalid form escape");
        return (hexDigit(value.charAt(offset + 1)) << 4) | hexDigit(value.charAt(offset + 2));
    }

    private static int hexDigit(char value) {
        int digit = Character.digit(value, 16);
        if (value > 0x7f || digit < 0) throw new IllegalArgumentException("Invalid form escape");
        return digit;
    }
}
