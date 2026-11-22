package android.util;

/** XML helpers. Only resource parsers convert to attribute sets so far. */
public class Xml {
    public static String FEATURE_RELAXED;
    Xml() {
    }
    public static android.util.AttributeSet asAttributeSet(org.xmlpull.v1.XmlPullParser p0) {
        // Parsers from resources (XmlBlock) are their own attribute sets; plain XmlPullParser
        // wrapping (AOSP XmlPullAttributes) is not implemented yet.
        if (p0 instanceof AttributeSet a) {
            return a;
        }
        throw new droiduin.NotImplemented("android.util.Xml#asAttributeSet(org.xmlpull.v1.XmlPullParser)");
    }
    public static android.util.Xml.Encoding findEncodingByName(String p0) throws java.io.UnsupportedEncodingException {
        throw new droiduin.NotImplemented("android.util.Xml#findEncodingByName(java.lang.String)");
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
        throw new droiduin.NotImplemented("android.util.Xml#newSerializer()");
    }
    public static void parse(String p0, org.xml.sax.ContentHandler p1) throws org.xml.sax.SAXException {
        throw new droiduin.NotImplemented("android.util.Xml#parse(java.lang.String,org.xml.sax.ContentHandler)");
    }
    public static void parse(java.io.Reader p0, org.xml.sax.ContentHandler p1) throws java.io.IOException, org.xml.sax.SAXException {
        throw new droiduin.NotImplemented("android.util.Xml#parse(java.io.Reader,org.xml.sax.ContentHandler)");
    }
    public static void parse(java.io.InputStream p0, android.util.Xml.Encoding p1, org.xml.sax.ContentHandler p2) throws java.io.IOException, org.xml.sax.SAXException {
        throw new droiduin.NotImplemented("android.util.Xml#parse(java.io.InputStream,android.util.Xml.Encoding,org.xml.sax.ContentHandler)");
    }
    public enum Encoding {
        ISO_8859_1, US_ASCII, UTF_16, UTF_8;
    }
}
