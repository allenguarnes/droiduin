package droiduin.runtime;

/**
 * {@code SAXParserFactory.newInstance()} as on Android (libcore's factory over Expat):
 * namespace-aware unless the app turns it off, so handlers get each element's
 * {@code localName}, which the JDK's default factory leaves empty (Telegram's SVG reader
 * switches on it). Parsing itself is the JDK's.
 */
public final class SaxParserFactory extends javax.xml.parsers.SAXParserFactory {
    private static final String NAMESPACES = "http://xml.org/sax/features/namespaces";

    private final javax.xml.parsers.SAXParserFactory mJdk =
            javax.xml.parsers.SAXParserFactory.newDefaultInstance();

    public SaxParserFactory() {
        setNamespaceAware(true);
    }

    @Override
    public javax.xml.parsers.SAXParser newSAXParser()
            throws javax.xml.parsers.ParserConfigurationException, org.xml.sax.SAXException {
        mJdk.setNamespaceAware(isNamespaceAware());
        mJdk.setValidating(isValidating());
        return mJdk.newSAXParser();
    }

    @Override
    public void setFeature(String name, boolean value)
            throws javax.xml.parsers.ParserConfigurationException,
            org.xml.sax.SAXNotRecognizedException, org.xml.sax.SAXNotSupportedException {
        if (NAMESPACES.equals(name)) {
            setNamespaceAware(value);
        }
        mJdk.setFeature(name, value);
    }

    @Override
    public boolean getFeature(String name)
            throws javax.xml.parsers.ParserConfigurationException,
            org.xml.sax.SAXNotRecognizedException, org.xml.sax.SAXNotSupportedException {
        return NAMESPACES.equals(name) ? isNamespaceAware() : mJdk.getFeature(name);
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
