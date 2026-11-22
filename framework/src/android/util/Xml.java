package android.util;

/**
 * XML helpers: pull parsers, serializers, SAX parsing, and attribute sets over pull parsers.
 */
public class Xml {
    public static String FEATURE_RELAXED = "http://xmlpull.org/v1/doc/features.html#relaxed";
    Xml() {
    }
    public static android.util.AttributeSet asAttributeSet(org.xmlpull.v1.XmlPullParser p0) {
        // Parsers from resources (XmlBlock) are their own attribute sets.
        return p0 instanceof AttributeSet a ? a : new XmlPullAttributes(p0);
    }
    public static android.util.Xml.Encoding findEncodingByName(String p0) throws java.io.UnsupportedEncodingException {
        if (p0 == null) {
            return Encoding.UTF_8;
        }
        for (Encoding e : Encoding.values()) {
            if (e.expatName.equalsIgnoreCase(p0)) {
                return e;
            }
        }
        throw new java.io.UnsupportedEncodingException(p0);
    }
    public static org.xmlpull.v1.XmlPullParser newPullParser() {
        try {
            org.xmlpull.v1.XmlPullParserFactory factory =
                    org.xmlpull.v1.XmlPullParserFactory.newInstance();
            factory.setNamespaceAware(true);
            return factory.newPullParser();
        } catch (org.xmlpull.v1.XmlPullParserException e) {
            throw new AssertionError(e);
        }
    }
    public static org.xmlpull.v1.XmlSerializer newSerializer() {
        try {
            return org.xmlpull.v1.XmlPullParserFactory.newInstance().newSerializer();
        } catch (org.xmlpull.v1.XmlPullParserException e) {
            throw new AssertionError(e);
        }
    }
    public static void parse(String p0, org.xml.sax.ContentHandler p1) throws org.xml.sax.SAXException {
        try {
            parse(new java.io.StringReader(p0), p1);
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }
    public static void parse(java.io.Reader p0, org.xml.sax.ContentHandler p1) throws java.io.IOException, org.xml.sax.SAXException {
        parse(new org.xml.sax.InputSource(p0), p1);
    }
    public static void parse(java.io.InputStream p0, android.util.Xml.Encoding p1, org.xml.sax.ContentHandler p2) throws java.io.IOException, org.xml.sax.SAXException {
        org.xml.sax.InputSource source = new org.xml.sax.InputSource(p0);
        source.setEncoding(p1.expatName);
        parse(source, p2);
    }
    /** SAX over a namespace-aware pull parser (AOSP uses Expat). */
    private static void parse(org.xml.sax.InputSource source, org.xml.sax.ContentHandler handler)
            throws java.io.IOException, org.xml.sax.SAXException {
        try {
            org.xmlpull.v1.sax2.Driver driver = new org.xmlpull.v1.sax2.Driver(newPullParser());
            driver.setContentHandler(handler);
            driver.parse(source);
        } catch (org.xmlpull.v1.XmlPullParserException e) {
            throw new AssertionError(e);
        }
    }
    public enum Encoding {
        ISO_8859_1("ISO-8859-1"), US_ASCII("US-ASCII"), UTF_16("UTF-16"), UTF_8("UTF-8");

        final String expatName;

        Encoding(String expatName) {
            this.expatName = expatName;
        }
    }
}
