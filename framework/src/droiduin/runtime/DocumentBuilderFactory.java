package droiduin.runtime;

/**
 * {@code DocumentBuilderFactory.newInstance()} as on Android (libcore's factory over KXml):
 * the document type's external subset is never read, so a document naming a DTD by URL
 * (an EPUB's NCX table of contents, XHTML) parses offline, where the JDK's default factory
 * would download it (and fail on whatever the server sends). Entities declared inside the
 * document still expand. Parsing itself is the JDK's.
 */
public final class DocumentBuilderFactory extends javax.xml.parsers.DocumentBuilderFactory {
    static final String LOAD_EXTERNAL_DTD =
            "http://apache.org/xml/features/nonvalidating/load-external-dtd";

    private final javax.xml.parsers.DocumentBuilderFactory mJdk =
            javax.xml.parsers.DocumentBuilderFactory.newDefaultInstance();

    public DocumentBuilderFactory() {
        try {
            mJdk.setFeature(LOAD_EXTERNAL_DTD, false);
        } catch (javax.xml.parsers.ParserConfigurationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public javax.xml.parsers.DocumentBuilder newDocumentBuilder()
            throws javax.xml.parsers.ParserConfigurationException {
        mJdk.setNamespaceAware(isNamespaceAware());
        mJdk.setValidating(isValidating());
        mJdk.setIgnoringElementContentWhitespace(isIgnoringElementContentWhitespace());
        mJdk.setExpandEntityReferences(isExpandEntityReferences());
        mJdk.setIgnoringComments(isIgnoringComments());
        mJdk.setCoalescing(isCoalescing());
        return mJdk.newDocumentBuilder();
    }

    @Override
    public void setAttribute(String name, Object value) {
        mJdk.setAttribute(name, value);
    }

    @Override
    public Object getAttribute(String name) {
        return mJdk.getAttribute(name);
    }

    @Override
    public void setFeature(String name, boolean value)
            throws javax.xml.parsers.ParserConfigurationException {
        mJdk.setFeature(name, value);
    }

    @Override
    public boolean getFeature(String name) throws javax.xml.parsers.ParserConfigurationException {
        return mJdk.getFeature(name);
    }

    @Override
    public void setSchema(javax.xml.validation.Schema schema) {
        mJdk.setSchema(schema);
    }

    @Override
    public javax.xml.validation.Schema getSchema() {
        return mJdk.getSchema();
    }

    @Override
    public void setXIncludeAware(boolean state) {
        mJdk.setXIncludeAware(state);
    }

    @Override
    public boolean isXIncludeAware() {
        return mJdk.isXIncludeAware();
    }
}
