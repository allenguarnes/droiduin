/* -*-             c-basic-offset: 4; indent-tabs-mode: nil; -*-  //------100-columns-wide------>|*/
// for license please see accompanying LICENSE.txt file (available also at http://www.xmlpull.org/)
// Derived from AOSP libcore/xml/src/main/java/org/xmlpull/v1/XmlPullParserFactory.java @ android-15.0.0_r36
// (XmlPull API, public domain). Parsers are TextXmlPullParser and serializers
// WriterXmlSerializer instead of kXML.

package org.xmlpull.v1;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * Creates XmlPull parsers. Features set here are applied to each new parser (only those set
 * to true, as on Android). Serializers are WriterXmlSerializer.
 */
public class XmlPullParserFactory {
    public static final String PROPERTY_NAME = "org.xmlpull.v1.XmlPullParserFactory";
    protected String classNamesLocation;
    protected HashMap<String, Boolean> features = new HashMap<>();
    protected ArrayList parserClasses = new ArrayList<>();
    protected ArrayList serializerClasses = new ArrayList<>();

    protected XmlPullParserFactory() {
    }

    public void setFeature(String name, boolean state) throws XmlPullParserException {
        features.put(name, state);
    }

    public boolean getFeature(String name) {
        Boolean value = features.get(name);
        return value != null && value;
    }

    public void setNamespaceAware(boolean awareness) {
        features.put(XmlPullParser.FEATURE_PROCESS_NAMESPACES, awareness);
    }

    public boolean isNamespaceAware() {
        return getFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES);
    }

    public void setValidating(boolean validating) {
        features.put(XmlPullParser.FEATURE_VALIDATION, validating);
    }

    public boolean isValidating() {
        return getFeature(XmlPullParser.FEATURE_VALIDATION);
    }

    public XmlPullParser newPullParser() throws XmlPullParserException {
        final XmlPullParser pp = new TextXmlPullParser();
        for (Map.Entry<String, Boolean> entry : features.entrySet()) {
            // Only features set to true reach the parser (Android's compatibility rule).
            if (entry.getValue()) {
                pp.setFeature(entry.getKey(), true);
            }
        }
        return pp;
    }

    public XmlSerializer newSerializer() throws XmlPullParserException {
        return new WriterXmlSerializer();
    }

    public static XmlPullParserFactory newInstance() throws XmlPullParserException {
        return new XmlPullParserFactory();
    }

    public static XmlPullParserFactory newInstance(String unused, Class unused2)
            throws XmlPullParserException {
        return newInstance();
    }
}
