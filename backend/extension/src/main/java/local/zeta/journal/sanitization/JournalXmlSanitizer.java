package local.zeta.journal.sanitization;

import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.ErrorListener;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.Charset;

final class JournalXmlSanitizer implements ErrorHandler, ErrorListener {
    private static final int MAX_XML_DEPTH = 64;
    private static final int MAX_XML_NODES = 10_000;

    String sanitize(InputSource source)
            throws ParserConfigurationException, SAXException, IOException, TransformerException {
        if (source.getByteStream() == null && source.getCharacterStream() == null) {
            throw new IllegalArgumentException("XML content is required");
        }
        Document document = parser().parse(source);
        if (document.getXmlEncoding() != null) Charset.forName(document.getXmlEncoding());
        sanitize(document, 0);
        return serialize(document);
    }

    private DocumentBuilder parser() throws ParserConfigurationException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultInstance();
        factory.setNamespaceAware(true);
        factory.setValidating(false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setAttribute("http://www.oracle.com/xml/jaxp/properties/maxElementDepth", MAX_XML_DEPTH);
        factory.setAttribute("http://www.oracle.com/xml/jaxp/properties/elementAttributeLimit", 1000);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        factory.setIgnoringComments(true);

        DocumentBuilder builder = factory.newDocumentBuilder();
        builder.setErrorHandler(this);
        builder.setEntityResolver((publicId, systemId) -> {
            throw new SAXException("External XML resources are disabled");
        });
        return builder;
    }

    private static int sanitize(Node node, int depth) {
        if (depth > MAX_XML_DEPTH) throw new IllegalArgumentException("XML depth limit exceeded");
        NamedNodeMap attributes = node.getAttributes();
        int nodes = countNodes(1, attributes == null ? 0 : attributes.getLength());
        for (Node child = node.getFirstChild(); child != null;) {
            Node next = child.getNextSibling();
            int childDepth = child.getNodeType() == Node.ELEMENT_NODE ? depth + 1 : depth;
            nodes = countNodes(nodes, sanitize(child, childDepth));
            if (child.getNodeType() == Node.PROCESSING_INSTRUCTION_NODE) node.removeChild(child);
            child = next;
        }

        if (node instanceof Element) {
            Element element = (Element) node;
            boolean sensitiveElement = JournalSanitizationRules.isSensitive(localName(element));
            for (int i = attributes.getLength() - 1; i >= 0; i--) {
                Attr attribute = (Attr) attributes.item(i);
                if (sensitiveElement) element.removeAttributeNode(attribute);
                else if (!XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(attribute.getNamespaceURI())
                        && JournalSanitizationRules.isSensitive(localName(attribute))) {
                    attribute.setValue(JournalSanitizationRules.REDACTED);
                }
            }
            if (sensitiveElement) element.setTextContent(JournalSanitizationRules.REDACTED);
        }
        return nodes;
    }

    private static String localName(Node node) {
        return node.getLocalName() == null ? node.getNodeName() : node.getLocalName();
    }

    private static int countNodes(int count, int additional) {
        int result = count + additional;
        if (result > MAX_XML_NODES) throw new IllegalArgumentException("XML complexity limit exceeded");
        return result;
    }

    private String serialize(Document document) throws TransformerException {
        TransformerFactory factory = TransformerFactory.newDefaultInstance();
        factory.setErrorListener(this);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        Transformer transformer = factory.newTransformer();
        transformer.setErrorListener(this);
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.setOutputProperty(OutputKeys.VERSION, document.getXmlVersion());
        StringWriter output = new StringWriter();
        // Keep the source declaration out of the UTF-8 view; required namespaces are restored by DOM serialization.
        transformer.transform(new DOMSource(document.getDocumentElement()), new StreamResult(output));
        return output.toString();
    }

    @Override
    public void warning(SAXParseException failure) throws SAXException {
        throw failure;
    }

    @Override
    public void error(SAXParseException failure) throws SAXException {
        throw failure;
    }

    @Override
    public void fatalError(SAXParseException failure) throws SAXException {
        throw failure;
    }

    @Override
    public void warning(TransformerException failure) throws TransformerException {
        throw failure;
    }

    @Override
    public void error(TransformerException failure) throws TransformerException {
        throw failure;
    }

    @Override
    public void fatalError(TransformerException failure) throws TransformerException {
        throw failure;
    }
}
