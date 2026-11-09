package local.zeta.runtime.sanitization;

import static org.junit.Assert.*;

import com.github.tomakehurst.wiremock.http.HttpHeader;
import com.github.tomakehurst.wiremock.http.HttpHeaders;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Permission;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.w3c.dom.Document;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

public class JournalXmlSanitizationTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private final JournalDataSanitizer sanitizer = new JournalDataSanitizer();

    private HttpHeaders headers(String contentType) {
        return new HttpHeaders(new HttpHeader("Content-Type", contentType));
    }

    private String body(String source) {
        return sanitizer.body(source.getBytes(StandardCharsets.UTF_8), headers("application/xml"));
    }

    private DocumentBuilder parser() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultInstance();
        factory.setNamespaceAware(true);
        factory.setCoalescing(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory.newDocumentBuilder();
    }

    private Document parse(String xml) throws Exception {
        Document document = parser().parse(new InputSource(new StringReader(xml)));
        document.normalizeDocument();
        return document;
    }

    private String expandedName(Node node) {
        return "{" + (node.getNamespaceURI() == null ? "" : node.getNamespaceURI()) + "}"
                + (node.getLocalName() == null ? node.getNodeName() : node.getLocalName());
    }

    private Object semanticXml(Node node) {
        if (node.getNodeType() != Node.ELEMENT_NODE) {
            return List.of(node.getNodeType(), node.getNodeName(), node.getNodeValue());
        }
        Map<String, String> attributes = new LinkedHashMap<>();
        NamedNodeMap sourceAttributes = node.getAttributes();
        for (int i = 0; i < sourceAttributes.getLength(); i++) {
            Node attribute = sourceAttributes.item(i);
            if (!XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(attribute.getNamespaceURI())) {
                attributes.put(expandedName(attribute), attribute.getNodeValue());
            }
        }
        List<Object> children = new ArrayList<>();
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getNodeType() == Node.TEXT_NODE && child.getNodeValue().trim().isEmpty()) continue;
            children.add(semanticXml(child));
        }
        return List.of(expandedName(node), attributes, children);
    }

    private void assertXmlEquals(String expected, String actual) throws Exception {
        assertNotEquals("Unexpected whole-body fallback", "[REDACTED]", actual);
        assertEquals(semanticXml(parse(expected).getDocumentElement()), semanticXml(parse(actual).getDocumentElement()));
    }

    private String attributes(int count) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < count; i++) result.append(" a").append(i).append("='v'");
        return result.toString();
    }

    private String nestedElements(int count) {
        return "<n>".repeat(count) + "value" + "</n>".repeat(count);
    }

    @Test public void ordinaryXmlPreservesStructureTextAttributesAndNamespaceMeaning() throws Exception {
        String source = "<r:root xmlns:r='urn:root' xmlns='urn:default' plain='keep' r:code='7'>"
                + "<item id='42'> leading &amp; <![CDATA[<tag>]]> trailing </item><r:empty/></r:root>";
        String expected = "<p:root xmlns:p='urn:root' xmlns:d='urn:default' plain='keep' p:code='7'>"
                + "<d:item id='42'> leading &amp; &lt;tag&gt; trailing </d:item><p:empty/></p:root>";
        assertXmlEquals(expected, body(source));
    }

    @Test public void sensitiveElementsHideTheirWholeSubtreeAndEveryAttribute() throws Exception {
        String source = "<r><password id='private'><safe>hidden</safe><token>nested</token></password>"
                + "<API_KEY data='private'/><Client-Secret>private</Client-Secret><password_hint>keep</password_hint></r>";
        assertXmlEquals("<r><password>[REDACTED]</password><API_KEY>[REDACTED]</API_KEY>"
                + "<Client-Secret>[REDACTED]</Client-Secret><password_hint>keep</password_hint></r>", body(source));
    }

    @Test public void namespaceLocalNamesDetermineElementAndAttributeMasking() throws Exception {
        for (String prefix : List.of("a", "credentials", "other")) {
            String source = "<r xmlns:" + prefix + "='urn:auth' xmlns='urn:ordinary' "
                    + prefix + ":token='private' id='keep'><" + prefix + ":password "
                    + prefix + ":flag='private'><visible>hidden</visible></" + prefix + ":password>"
                    + "<visible " + prefix + ":api_key='private'>keep</visible></r>";
            String expected = "<d:r xmlns:d='urn:ordinary' xmlns:s='urn:auth' s:token='[REDACTED]' id='keep'>"
                    + "<s:password>[REDACTED]</s:password><d:visible s:api_key='[REDACTED]'>keep</d:visible></d:r>";
            assertXmlEquals(expected, body(source));
        }
    }

    @Test public void necessaryNamespaceBindingsSurviveSensitiveElementAttributeRemoval() throws Exception {
        assertXmlEquals("<s:password xmlns:s='urn:auth'>[REDACTED]</s:password>",
                body("<p:password xmlns:p='urn:auth' xmlns:q='urn:hidden' id='private'><q:value>hidden</q:value></p:password>"));
        assertXmlEquals("<s:token xmlns:s='urn:auth'>[REDACTED]</s:token>",
                body("<token xmlns='urn:auth' id='private'><value>hidden</value></token>"));
    }

    @Test public void soapEnvelopeHeaderAndBodyKeepNonSensitiveContent() throws Exception {
        String[][] versions = {
                {"http://schemas.xmlsoap.org/soap/envelope/", "text/xml"},
                {"http://www.w3.org/2003/05/soap-envelope", "application/soap+xml"}
        };
        for (String[] version : versions) {
            String source = "<env:Envelope xmlns:env='" + version[0] + "' xmlns:a='urn:auth' xmlns:m='urn:math'>"
                    + "<env:Header><a:Token env:mustUnderstand='1'><a:value>private</a:value></a:Token>"
                    + "<m:Tracking env:mustUnderstand='1'>trace-42</m:Tracking></env:Header>"
                    + "<env:Body><m:Calculate a:password='private'><m:x>2</m:x><m:y>3</m:y></m:Calculate></env:Body></env:Envelope>";
            String expected = "<s:Envelope xmlns:s='" + version[0] + "' xmlns:c='urn:auth' xmlns:v='urn:math'>"
                    + "<s:Header><c:Token>[REDACTED]</c:Token><v:Tracking s:mustUnderstand='1'>trace-42</v:Tracking></s:Header>"
                    + "<s:Body><v:Calculate c:password='[REDACTED]'><v:x>2</v:x><v:y>3</v:y></v:Calculate></s:Body></s:Envelope>";
            assertXmlEquals(expected, sanitizer.body(source.getBytes(StandardCharsets.UTF_8), headers(version[1])));
        }
    }

    @Test public void xmlMediaTypesAndCaseAreAccepted() throws Exception {
        byte[] source = "<r token='private'><value>keep</value></r>".getBytes(StandardCharsets.UTF_8);
        for (String contentType : List.of("text/xml", "application/xml", "application/soap+xml",
                "application/vnd.zeta+xml", "APPLICATION/SOAP+XML", " text/xml ; charset=\"UTF-8\" ")) {
            assertXmlEquals("<r token='[REDACTED]'><value>keep</value></r>", sanitizer.body(source, headers(contentType)));
        }
    }

    @Test public void byteStreamsHonorDeclarationsBomAndXmlEncodings() throws Exception {
        for (String encoding : List.of("UTF-8", "UTF-16", "UTF-16LE", "UTF-16BE", "ISO-8859-1")) {
            String source = "<?xml version='1.0' encoding='" + encoding + "'?><r><value>café</value><token>private</token></r>";
            String output = sanitizer.body(source.getBytes(Charset.forName(encoding)), headers("application/xml"));
            assertXmlEquals("<r><value>café</value><token>[REDACTED]</token></r>", output);
            Document utf8View = parser().parse(new ByteArrayInputStream(output.getBytes(StandardCharsets.UTF_8)));
            assertEquals("café", utf8View.getElementsByTagName("value").item(0).getTextContent());
            assertTrue(utf8View.getXmlEncoding() == null || "UTF-8".equalsIgnoreCase(utf8View.getXmlEncoding()));
        }
        assertXmlEquals("<r>Привет</r>", sanitizer.body("\uFEFF<r>Привет</r>".getBytes(StandardCharsets.UTF_8), headers("text/xml")));
        assertXmlEquals("<r>Привет</r>", sanitizer.body("<r>Привет</r>".getBytes(StandardCharsets.UTF_16), headers("text/xml")));
    }

    @Test public void explicitHttpCharsetsDecodeBeforeParsingXml() throws Exception {
        for (String encoding : List.of("UTF-8", "UTF-16", "UTF-16LE", "UTF-16BE", "ISO-8859-1")) {
            String source = "<r><value>café</value><password>private</password></r>";
            assertXmlEquals("<r><value>café</value><password>[REDACTED]</password></r>",
                    sanitizer.body(source.getBytes(Charset.forName(encoding)), headers("application/xml; charset=" + encoding)));
        }
        String source = "<?xml version='1.0' encoding='ISO-8859-1'?><r>Привет</r>";
        assertXmlEquals("<r>Привет</r>", sanitizer.body(source.getBytes(StandardCharsets.UTF_8), headers("text/xml; charset=UTF-8")));
    }

    @Test public void invalidEncodingsAndMalformedBytesUseSafeFallback() {
        assertEquals("[REDACTED]", body("<?xml version='1.0' encoding='NO-SUCH-ENCODING'?><r/>"));
        assertEquals("[REDACTED]", sanitizer.body("<r/>".getBytes(StandardCharsets.UTF_8), headers("application/xml; charset=NO-SUCH-ENCODING")));
        assertEquals("[REDACTED]", sanitizer.body(new byte[]{'<', 'r', '>', (byte) 0xc3, 0x28, '<', '/', 'r', '>'}, headers("application/xml")));
        assertEquals("[REDACTED]", sanitizer.body(new byte[]{0x3c}, headers("application/xml; charset=UTF-16LE")));
        assertEquals("[REDACTED]", body("<?xml version='1.0' encoding='UTF-16'?><r/>"));
        assertEquals("[REDACTED]", sanitizer.body("<r/>".getBytes(StandardCharsets.UTF_8),
                headers("text/xml; charset=UTF-8; charset=UTF-16")));
    }

    @Test public void malformedXmlCannotReturnRawContent() {
        for (String source : List.of("<r>", "<r><x></r>", "<r/><second/>", "<r a='1' a='2'/>", "<p:r/>",
                "<r>&undeclared;</r>", "<r>\u0000</r>", "not XML", " ", "<!-- no root -->")) {
            assertEquals(source, "[REDACTED]", body(source));
        }
    }

    @Test public void doctypeAndEntityExpansionAreRejectedEvenWithoutExternalResources() {
        for (String source : List.of("<!DOCTYPE r><r/>", "<!DOCTYPE r [<!ENTITY x 'private'>]><r>&x;</r>",
                "<!DOCTYPE r [<!ENTITY a 'private'><!ENTITY b '&a;&a;'><!ENTITY c '&b;&b;'>]><r>&c;</r>")) {
            assertEquals(source, "[REDACTED]", body(source));
        }
    }

    @Test public void commentsAndProcessingInstructionsAreRemovedWhileTextAndCdataSurvive() throws Exception {
        String source = "<?before private?><r><!--private-comment--><value>keep<![CDATA[ & text]]></value>"
                + "<?inside private?><password><![CDATA[private]]></password></r><?after private?>";
        String output = body(source);
        assertXmlEquals("<r><value>keep &amp; text</value><password>[REDACTED]</password></r>", output);
        assertFalse(output.contains("private"));
        assertEquals(1, parse(output).getChildNodes().getLength());
    }

    @Test public void externalEntitiesDtdsAndXIncludesNeverReadFilesOrAccessTheNetwork() throws Exception {
        Path secret = temporary.newFile("secret.txt").toPath().toAbsolutePath();
        Path dtd = temporary.newFile("external.dtd").toPath().toAbsolutePath();
        Files.writeString(secret, "local-private-marker");
        Files.writeString(dtd, "<!ENTITY leak 'local-private-marker'>");
        // Path.toUri() checks file metadata, so prepare URIs before observing sanitizer I/O.
        String secretUri = secret.toUri().toString();
        String dtdUri = dtd.toUri().toString();
        Set<String> watchedFiles = Set.of(secret.toString(), dtd.toString());
        AtomicInteger reads = new AtomicInteger(), connections = new AtomicInteger(), requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            String response = exchange.getRequestURI().getPath().endsWith(".dtd")
                    ? "<!ENTITY leak 'network-private-marker'>" : "<external>network-private-marker</external>";
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
            finally { exchange.close(); }
        });
        server.start();
        int port = server.getAddress().getPort();
        String base = "http://127.0.0.1:" + port;
        SecurityManager previous = System.getSecurityManager();
        SecurityManager observer = new SecurityManager() {
            @Override public void checkPermission(Permission permission) {
                if (previous != null) previous.checkPermission(permission);
            }
            @Override public void checkPermission(Permission permission, Object context) {
                if (previous != null) previous.checkPermission(permission, context);
            }
            @Override public void checkRead(String file) {
                if (file != null && watchedFiles.contains(file)) reads.incrementAndGet();
                if (previous != null) previous.checkRead(file);
            }
            @Override public void checkRead(String file, Object context) {
                if (file != null && watchedFiles.contains(file)) reads.incrementAndGet();
                if (previous != null) previous.checkRead(file, context);
            }
            @Override public void checkConnect(String host, int targetPort) {
                if (targetPort == port) connections.incrementAndGet();
                if (previous != null) previous.checkConnect(host, targetPort);
            }
            @Override public void checkConnect(String host, int targetPort, Object context) {
                if (targetPort == port) connections.incrementAndGet();
                if (previous != null) previous.checkConnect(host, targetPort, context);
            }
        };
        try {
            System.setSecurityManager(observer);
            // Positive controls prove the observer allows and detects real file/network I/O.
            assertEquals("local-private-marker", Files.readString(secret));
            assertTrue(Files.readString(dtd).contains("local-private-marker"));
            assertTrue(reads.get() >= 2);
            HttpURLConnection control = (HttpURLConnection) new URL(base + "/control").openConnection();
            control.setConnectTimeout(2000);
            control.setReadTimeout(2000);
            try (var input = control.getInputStream()) {
                assertEquals("<external>network-private-marker</external>", new String(input.readAllBytes(), StandardCharsets.UTF_8));
            } finally { control.disconnect(); }
            assertTrue(connections.get() > 0);
            assertEquals(1, requests.get());
            reads.set(0); connections.set(0); requests.set(0);
            for (String source : List.of(
                    "<!DOCTYPE r [<!ENTITY leak SYSTEM '" + secretUri + "'>]><r>&leak;</r>",
                    "<!DOCTYPE r [<!ENTITY leak SYSTEM '" + base + "/entity'>]><r>&leak;</r>",
                    "<!DOCTYPE r SYSTEM '" + dtdUri + "'><r>&leak;</r>",
                    "<!DOCTYPE r SYSTEM '" + base + "/external.dtd'><r>&leak;</r>",
                    "<!DOCTYPE r [<!ENTITY % remote SYSTEM '" + dtdUri + "'>%remote;]><r/>",
                    "<!DOCTYPE r [<!ENTITY % remote SYSTEM '" + base + "/external.dtd'>%remote;]><r/>")) {
                assertEquals("[REDACTED]", body(source));
                assertEquals("Local resource was accessed", 0, reads.get());
                assertEquals("A network connection was attempted", 0, connections.get());
                assertEquals("HTTP server was contacted", 0, requests.get());
            }
            for (String source : List.of(
                    "<r xmlns:xi='http://www.w3.org/2001/XInclude'><xi:include href='" + secretUri + "' parse='text'/></r>",
                    "<r xmlns:x='http://www.w3.org/2001/XInclude'><x:include href='" + base + "/document.xml'/></r>",
                    "<r><include xmlns='http://www.w3.org/2001/XInclude' href='" + secretUri + "'/></r>",
                    "<r xmlns:x='http://www.w3.org/2001/XInclude'><x:include href='" + base + "/text' parse='text'>"
                            + "<x:fallback><value>fallback</value></x:fallback></x:include></r>")) {
                String output = body(source);
                assertEquals(0, reads.get()); assertEquals(0, connections.get()); assertEquals(0, requests.get());
                assertFalse(output.contains("local-private-marker"));
                assertFalse(output.contains("network-private-marker"));
                if (!"[REDACTED]".equals(output)) assertXmlEquals(source, output);
            }
            String stylesheet = "<?xml-stylesheet type='text/xsl' href='" + base + "/style.xsl'?><r>keep</r>";
            assertXmlEquals("<r>keep</r>", body(stylesheet));
            assertEquals(0, reads.get()); assertEquals(0, connections.get()); assertEquals(0, requests.get());
        } finally {
            try { System.setSecurityManager(previous); }
            finally { server.stop(0); }
        }
    }

    @Test public void depthLimitIncludesElementsInsideSensitiveSubtrees() throws Exception {
        String boundary = nestedElements(64);
        assertXmlEquals(boundary, body(boundary));
        assertEquals("[REDACTED]", body(nestedElements(65)));
        assertXmlEquals("<r><password>[REDACTED]</password></r>", body("<r><password>" + nestedElements(62) + "</password></r>"));
        assertEquals("[REDACTED]", body("<r><password>" + nestedElements(63) + "</password></r>"));
    }

    @Test public void nodeLimitCountsTheDocumentElementsAndTextNodes() throws Exception {
        // Document + root + 9998 empty children are exactly 10000 nodes.
        String elements = "<r>" + "<i/>".repeat(9998) + "</r>";
        assertXmlEquals(elements, body(elements));
        assertEquals("[REDACTED]", body("<r>" + "<i/>".repeat(9999) + "</r>"));
        // Each non-empty child contributes one element and one text node.
        String text = "<r>" + "<i>x</i>".repeat(4999) + "</r>";
        assertXmlEquals(text, body(text));
        assertEquals("[REDACTED]", body("<r>" + "<i>x</i>".repeat(5000) + "</r>"));
    }

    @Test public void attributeAndAggregateNodeLimitsAreEnforced() throws Exception {
        String allowed = "<r" + attributes(1000) + "/>";
        assertXmlEquals(allowed, body(allowed));
        assertEquals("[REDACTED]", body("<r" + attributes(1001) + "/>"));
        String boundary = "<r" + attributes(1000) + ">" + "<i/>".repeat(8998) + "</r>";
        assertXmlEquals(boundary, body(boundary));
        assertEquals("[REDACTED]", body("<r" + attributes(1000) + ">" + "<i/>".repeat(8999) + "</r>"));
    }

    @Test public void complexityChecksApplyBeforeSensitiveContentIsDiscarded() throws Exception {
        String boundary = "<r><password>" + "<i/>".repeat(9997) + "</password></r>";
        assertXmlEquals("<r><password>[REDACTED]</password></r>", body(boundary));
        assertEquals("[REDACTED]", body("<r><password>" + "<i/>".repeat(9998) + "</password></r>"));
    }

    @Test public void inputLimitCountsBytesBeforeParsingOrDiscardingWhitespace() throws Exception {
        String boundary = "<r/>" + " ".repeat(1024 * 1024 - 4);
        assertEquals(1024 * 1024, boundary.getBytes(StandardCharsets.UTF_8).length);
        assertXmlEquals("<r/>", body(boundary));
        assertEquals("[REDACTED]", body(boundary + " "));
    }

    @Test public void utf8OutputLimitAppliesAfterDecodingAnAllowedInput() throws Exception {
        HttpHeaders headers = headers("application/xml; charset=ISO-8859-1");
        String allowed = "<r>" + "é".repeat(500000) + "</r>";
        assertXmlEquals(allowed, sanitizer.body(allowed.getBytes(StandardCharsets.ISO_8859_1), headers));
        byte[] source = ("<r>" + "é".repeat(600000) + "</r>").getBytes(StandardCharsets.ISO_8859_1);
        assertTrue(source.length < 1024 * 1024);
        assertEquals("[REDACTED]", sanitizer.body(source, headers));
    }

    @Test public void inputBytesAndHeadersStayUnchangedOnSuccessAndFailure() throws Exception {
        HttpHeaders headers = new HttpHeaders(new HttpHeader("Content-Type", "application/xml; charset=UTF-8"),
                new HttpHeader("Authorization", "private"));
        List<HttpHeader> snapshot = new ArrayList<>(headers.all());
        byte[] valid = "\uFEFF<r token='private'>keep</r>".getBytes(StandardCharsets.UTF_8);
        byte[] invalid = "<r>".getBytes(StandardCharsets.UTF_8);
        for (byte[] source : List.of(valid, invalid)) {
            byte[] before = source.clone();
            String first = sanitizer.body(source, headers);
            if (source == valid) assertXmlEquals("<r token='[REDACTED]'>keep</r>", first);
            else assertEquals("[REDACTED]", first);
            assertEquals(first, sanitizer.body(source, headers));
            assertArrayEquals(before, source);
            assertEquals(snapshot, new ArrayList<>(headers.all()));
        }
    }
}
