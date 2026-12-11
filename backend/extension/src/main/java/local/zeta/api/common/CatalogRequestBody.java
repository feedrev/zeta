package local.zeta.api.common;

import com.github.tomakehurst.wiremock.http.Request;
import local.zeta.catalog.Catalog;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Checks the size of the body already buffered by WireMock, before decoding it. */
public final class CatalogRequestBody {
    private static final int MAX_COMMAND_BYTES = 64 * 1024;
    private static final byte[] EMPTY = new byte[0];

    private CatalogRequestBody() {}

    static String json(Request request) {
        return utf8(read(request, "application/json", true, MAX_COMMAND_BYTES), "JSON body must be valid UTF-8");
    }

    public static String mapping(Request request, Catalog catalog) {
        return utf8(read(request, "text/plain", true, catalog.maxFileBytes()), "Mapping must be valid UTF-8");
    }

    public static byte[] binary(Request request, Catalog catalog) {
        return read(request, "application/octet-stream", false, catalog.maxFileBytes());
    }

    public static void requireEmpty(Request request) {
        byte[] body = request.getBody();
        if (body != null && body.length != 0) {
            throw new InvalidRequestException("This operation does not accept a request body");
        }
    }

    private static byte[] read(Request request, String mediaType, boolean utf8, int maxBytes) {
        String encoding = header(request, "Content-Encoding", "UNSUPPORTED_CONTENT_ENCODING");
        if (encoding != null && !encoding.equalsIgnoreCase("identity")) {
            throw new InvalidRequestException(415, "UNSUPPORTED_CONTENT_ENCODING", "Only identity content encoding is supported");
        }
        String type = header(request, "Content-Type", "UNSUPPORTED_MEDIA_TYPE");
        if (type == null || !matchesMediaType(type, mediaType, utf8)) {
            throw new InvalidRequestException(415, "UNSUPPORTED_MEDIA_TYPE", "Expected Content-Type " + mediaType
                    + (utf8 ? " with UTF-8 encoding" : ""));
        }

        byte[] body = request.getBody();
        if (body == null) return EMPTY;
        if (body.length > maxBytes) {
            throw new InvalidRequestException(413, "REQUEST_TOO_LARGE", "Request body exceeds " + maxBytes + " bytes");
        }
        return body;
    }

    private static String header(Request request, String name, String code) {
        List<String> values = request.header(name).getValues();
        if (values.isEmpty()) return null;
        if (values.size() != 1) {
            throw new InvalidRequestException(415, code, name + " must occur only once");
        }
        return values.get(0).trim();
    }

    private static boolean matchesMediaType(String type, String expected, boolean utf8) {
        String[] parts = type.split(";", -1);
        if (!parts[0].trim().equalsIgnoreCase(expected)) return false;
        if (parts.length == 1) return true;
        if (!utf8 || parts.length != 2) return false;
        String[] charset = parts[1].split("=", 2);
        if (charset.length != 2 || !charset[0].trim().equalsIgnoreCase("charset")) return false;
        String value = charset[1].trim();
        return value.equalsIgnoreCase("utf-8") || value.equalsIgnoreCase("\"utf-8\"");
    }

    static String utf8(byte[] bytes, String message) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException failure) {
            throw new InvalidRequestException(message);
        }
    }
}
