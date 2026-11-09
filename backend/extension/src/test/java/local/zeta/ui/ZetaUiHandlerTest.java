package local.zeta.ui;

import static org.junit.Assert.*;

import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class ZetaUiHandlerTest {
    private static final String UI = "/__admin/zeta/";
    private final ZetaUiHandler handler = new ZetaUiHandler();

    @Test public void rootAndIndexServeTheSameUtf8HtmlAndSafeHeaders() {
        byte[] expected = "<html><body>Zeta fixture — Привет</body></html>\n".getBytes(StandardCharsets.UTF_8);
        for (String path : List.of(UI, UI + "index.html", "/zeta/", "/zeta/index.html")) {
            ResponseDefinition response = handler.handle(path);
            assertEquals(200, response.getStatus());
            assertArrayEquals(expected, response.getByteBody());
            assertEquals("text/html; charset=utf-8", response.getHeaders().getHeader("Content-Type").firstValue());
            assertEquals("nosniff", response.getHeaders().getHeader("X-Content-Type-Options").firstValue());
            assertEquals("no-cache", response.getHeaders().getHeader("Cache-Control").firstValue());
        }
    }

    @Test public void binaryAndEmptyResourcesKeepTheirExactBytes() {
        assertArrayEquals(new byte[]{0, 1, 127, (byte)128, (byte)254, (byte)255},
                handler.handle(UI + "assets/data.bin").getByteBody());
        ResponseDefinition empty = handler.handle(UI + "assets/empty.bin");
        assertEquals(200, empty.getStatus());
        assertArrayEquals(new byte[0], empty.getByteBody());
    }

    @Test public void queryParametersAreNotDecodedAsPartOfTheResourcePath() {
        ResponseDefinition response = handler.handle(UI + "assets/app.js?v=%2e%2e%2f&path=/__admin/secrets");
        assertEquals(200, response.getStatus());
        assertArrayEquals("export const message = \"Привет\";\r\n".getBytes(StandardCharsets.UTF_8), response.getByteBody());
    }

    @Test public void missingResourcesAndClientRoutesDoNotFallBackToHtml() {
        for (String path : List.of("absent.js", "assets/missing.css", "client/page", "assets/", "assets")) {
            assertEquals(path, 404, handler.handle(UI + path).getStatus());
        }
    }

    @Test public void unsafePathsAreRejectedBeforeAnyClasspathLookup() {
        ClassLoader rejecting = new ClassLoader(null) {
            @Override public URL getResource(String name) { throw new AssertionError("Unexpected lookup: " + name); }
        };
        ZetaUiHandler guarded = new ZetaUiHandler(rejecting);
        for (String path : List.of("../index.html", "assets/../../META-INF/MANIFEST.MF",
                "assets/./app.js", "./index.html", "assets/../index.html", "assets//app.js",
                "/index.html", "assets\\app.js", "%2e%2e/index.html", "%2E%2E/index.html",
                "assets/%2e%2e/index.html", "assets%2fapp.js", "assets%5capp.js",
                "%252e%252e/index.html", "index%2ehtml", "assets/app.js%00", "assets/app.js;name=x",
                "assets/app.js#fragment", "assets/app.js" + (char)0, "assets/app.js\n", "C:/secret")) {
            assertEquals(path, 404, guarded.handle(UI + path).getStatus());
        }
        assertEquals(404, guarded.handle("/__zeta/index.html").getStatus());
    }

    @Test public void apiNamespaceKeepsTheWireMockNotConfiguredResponse() {
        for (String path : List.of("api", "api/", "api/hidden.html", "api/unknown/path")) {
            ResponseDefinition response = handler.handle(UI + path);
            assertEquals(path, 404, response.getStatus());
            assertNull(response.getHeaders());
            assertNull(response.getByteBody());
        }
    }

    @Test public void missingBundleReturns404() {
        assertEquals(404, new ZetaUiHandler(new ClassLoader(null) {}).handle(UI).getStatus());
    }

    @Test public void readFailuresReturn500AndCloseTheStream() {
        AtomicBoolean closed = new AtomicBoolean();
        ClassLoader broken = new ClassLoader(getClass().getClassLoader()) {
            @Override public InputStream getResourceAsStream(String name) {
                return new InputStream() {
                    @Override public int read() throws IOException { throw new IOException("private read details"); }
                    @Override public void close() { closed.set(true); }
                };
            }
        };
        assertEquals(500, new ZetaUiHandler(broken).handle(UI).getStatus());
        assertTrue(closed.get());
    }

    @Test public void existingResourceThatCannotBeOpenedReturns500() {
        ClassLoader broken = new ClassLoader(getClass().getClassLoader()) {
            @Override public InputStream getResourceAsStream(String name) { return null; }
        };
        assertEquals(500, new ZetaUiHandler(broken).handle(UI).getStatus());
    }

    @Test public void closeFailuresAreNotReportedAsSuccessfulResponses() {
        ClassLoader broken = new ClassLoader(getClass().getClassLoader()) {
            @Override public InputStream getResourceAsStream(String name) {
                return new ByteArrayInputStream(new byte[]{1}) {
                    @Override public void close() throws IOException { throw new IOException("close failed"); }
                };
            }
        };
        assertEquals(500, new ZetaUiHandler(broken).handle(UI).getStatus());
    }
}
