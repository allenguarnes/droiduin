// XmlPull API (public domain), from the AOSP API file; TYPES filled in.
package org.xmlpull.v1;

/** The XmlPull parser API: Android's text parser is {@link TextXmlPullParser}. */
public interface XmlPullParser {
    public static final int CDSECT = 5;
    public static final int COMMENT = 9;
    public static final int DOCDECL = 10;
    public static final int END_DOCUMENT = 1;
    public static final int END_TAG = 3;
    public static final int ENTITY_REF = 6;
    public static final String FEATURE_PROCESS_DOCDECL = "http://xmlpull.org/v1/doc/features.html#process-docdecl";
    public static final String FEATURE_PROCESS_NAMESPACES = "http://xmlpull.org/v1/doc/features.html#process-namespaces";
    public static final String FEATURE_REPORT_NAMESPACE_ATTRIBUTES = "http://xmlpull.org/v1/doc/features.html#report-namespace-prefixes";
    public static final String FEATURE_VALIDATION = "http://xmlpull.org/v1/doc/features.html#validation";
    public static final int IGNORABLE_WHITESPACE = 7;
    public static final String NO_NAMESPACE = "";
    public static final int PROCESSING_INSTRUCTION = 8;
    public static final int START_DOCUMENT = 0;
    public static final int START_TAG = 2;
    public static final int TEXT = 4;
    /** Event names by type, for debug output. */
    public static final String[] TYPES = {"START_DOCUMENT", "END_DOCUMENT", "START_TAG",
        "END_TAG", "TEXT", "CDSECT", "ENTITY_REF", "IGNORABLE_WHITESPACE",
        "PROCESSING_INSTRUCTION", "COMMENT", "DOCDECL"};
    public void defineEntityReplacementText(String p0, String p1) throws org.xmlpull.v1.XmlPullParserException;
    public int getAttributeCount();
    public String getAttributeName(int p0);
    public String getAttributeNamespace(int p0);
    public String getAttributePrefix(int p0);
    public String getAttributeType(int p0);
    public String getAttributeValue(int p0);
    public String getAttributeValue(String p0, String p1);
    public int getColumnNumber();
    public int getDepth();
    public int getEventType() throws org.xmlpull.v1.XmlPullParserException;
    public boolean getFeature(String p0);
    public String getInputEncoding();
    public int getLineNumber();
    public String getName();
    public String getNamespace(String p0);
    public String getNamespace();
    public int getNamespaceCount(int p0) throws org.xmlpull.v1.XmlPullParserException;
    public String getNamespacePrefix(int p0) throws org.xmlpull.v1.XmlPullParserException;
    public String getNamespaceUri(int p0) throws org.xmlpull.v1.XmlPullParserException;
    public String getPositionDescription();
    public String getPrefix();
    public Object getProperty(String p0);
    public String getText();
    public char[] getTextCharacters(int[] p0);
    public boolean isAttributeDefault(int p0);
    public boolean isEmptyElementTag() throws org.xmlpull.v1.XmlPullParserException;
    public boolean isWhitespace() throws org.xmlpull.v1.XmlPullParserException;
    public int next() throws java.io.IOException, org.xmlpull.v1.XmlPullParserException;
    public int nextTag() throws java.io.IOException, org.xmlpull.v1.XmlPullParserException;
    public String nextText() throws java.io.IOException, org.xmlpull.v1.XmlPullParserException;
    public int nextToken() throws java.io.IOException, org.xmlpull.v1.XmlPullParserException;
    public void require(int p0, String p1, String p2) throws java.io.IOException, org.xmlpull.v1.XmlPullParserException;
    public void setFeature(String p0, boolean p1) throws org.xmlpull.v1.XmlPullParserException;
    public void setInput(java.io.Reader p0) throws org.xmlpull.v1.XmlPullParserException;
    public void setInput(java.io.InputStream p0, String p1) throws org.xmlpull.v1.XmlPullParserException;
    public void setProperty(String p0, Object p1) throws org.xmlpull.v1.XmlPullParserException;
}
