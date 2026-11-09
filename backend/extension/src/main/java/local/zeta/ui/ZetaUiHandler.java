package local.zeta.ui;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URL;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class ZetaUiHandler {
    private static final String URL_PREFIX = "/zeta/";
    private static final String RESOURCE_ROOT = "zeta/ui/";
    private static final Map<String, String> CONTENT_TYPES = Map.ofEntries(
            Map.entry("html", "text/html; charset=utf-8"),
            Map.entry("js", "text/javascript; charset=utf-8"),
            Map.entry("mjs", "text/javascript; charset=utf-8"),
            Map.entry("css", "text/css; charset=utf-8"),
            Map.entry("json", "application/json"),
            Map.entry("map", "application/json"),
            Map.entry("txt", "text/plain; charset=utf-8"),
            Map.entry("xml", "application/xml; charset=utf-8"),
            Map.entry("svg", "image/svg+xml"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"),
            Map.entry("avif", "image/avif"),
            Map.entry("ico", "image/vnd.microsoft.icon"),
            Map.entry("woff", "font/woff"),
            Map.entry("woff2", "font/woff2"),
            Map.entry("ttf", "font/ttf"),
            Map.entry("otf", "font/otf"),
            Map.entry("eot", "application/vnd.ms-fontobject"),
            Map.entry("wasm", "application/wasm"));

    private final ClassLoader resources;

    public ZetaUiHandler() {
        this(ZetaUiHandler.class.getClassLoader());
    }

    ZetaUiHandler(ClassLoader resources) {
        this.resources = Objects.requireNonNull(resources);
    }

    public ResponseDefinition handle(String url) {
        int query = url.indexOf('?');
        String path = query < 0 ? url : url.substring(0, query);
        // The servlet adapter strips its /__admin context; direct callers may retain it.
        if (path.startsWith("/__admin/")) path = path.substring("/__admin".length());
        if (!path.startsWith(URL_PREFIX)) return response(404);
        String resource = path.substring(URL_PREFIX.length());
        if (resource.equals("api") || resource.startsWith("api/")) {
            // Preserve WireMock's missing-admin-route response, without UI headers or HTML.
            return ResponseDefinition.notConfigured();
        }
        if (resource.isEmpty()) resource = "index.html";
        if (!isSafePath(resource)) return response(404);

        String name = RESOURCE_ROOT + resource;
        URL location = resources.getResource(name);
        if (location == null) return response(404);
        try {
            if (isDirectory(location)) return response(404);
            try (InputStream stream = resources.getResourceAsStream(name)) {
                // ClassLoader may return null when a known resource cannot be opened.
                if (stream == null) return response(500);
                return new ResponseDefinitionBuilder()
                        .withStatus(200)
                        .withHeader("Content-Type", contentType(resource))
                        .withHeader("X-Content-Type-Options", "nosniff")
                        .withHeader("Cache-Control", "no-cache")
                        .withBody(stream.readAllBytes())
                        .build();
            }
        } catch (IOException | URISyntaxException failure) {
            return response(500);
        }
    }

    private static boolean isDirectory(URL resource) throws IOException, URISyntaxException {
        if ("jar".equals(resource.getProtocol())) {
            JarURLConnection connection = (JarURLConnection) resource.openConnection();
            return connection.getJarEntry().isDirectory();
        }
        // Exploded application/test classpaths: inspect only the ClassLoader-provided URL.
        // Request paths are never resolved against a filesystem directory.
        return "file".equals(resource.getProtocol()) && Files.isDirectory(Path.of(resource.toURI()));
    }

    private static boolean isSafePath(String path) {
        // Packaged assets use literal ASCII paths. Never decode or normalize request paths.
        if (!path.matches("[A-Za-z0-9._/-]+")) return false;
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) return false;
        }
        return true;
    }

    private static String contentType(String path) {
        int dot = path.lastIndexOf('.');
        String extension = dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.ROOT);
        return CONTENT_TYPES.getOrDefault(extension, "application/octet-stream");
    }

    private static ResponseDefinition response(int status) {
        return new ResponseDefinitionBuilder()
                .withStatus(status)
                .withHeader("Content-Type", "text/plain; charset=utf-8")
                .withHeader("X-Content-Type-Options", "nosniff")
                .withHeader("Cache-Control", "no-cache")
                .build();
    }
}
