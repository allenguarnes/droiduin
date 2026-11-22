package org.xmlpull.v1;

import java.io.InputStream;
import java.io.Reader;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * The text {@link XmlPullParser} {@link XmlPullParserFactory} hands out (Android ships kXML
 * here): XmlPull semantics on top of the host JDK's StAX parser. {@code next()} merges
 * text, CDATA and entity text across comments and processing instructions, drops whitespace
 * outside the root element and keeps one event of lookahead for that; {@code nextToken()}
 * reports each token. Namespace processing is the XmlPull feature (off by default) and must
 * be set before {@code setInput}. DOCTYPE internal subsets are honored; external entities
 * and external DTDs are never fetched.
 */
final class StaxXmlPullParser implements XmlPullParser {
    private static final String[] TYPE_NAMES = {"START_DOCUMENT", "END_DOCUMENT", "START_TAG",
        "END_TAG", "TEXT", "CDSECT", "ENTITY_REF", "IGNORABLE_WHITESPACE",
        "PROCESSING_INSTRUCTION", "COMMENT", "DOCDECL"};
    private static final String XML_NS = "http://www.w3.org/XML/1998/namespace";
    private static final String XMLNS_NS = "http://www.w3.org/2000/xmlns/";

    private boolean mProcessNamespaces;
    private XMLStreamReader mReader;
    /** The reader sits on an event not yet reported (the one that ended a merged text). */
    private boolean mPeeked;
    private int mType = START_DOCUMENT;
    private String mText;
    private int mDepth;
    /** Namespace stack: {@code mNsCounts[d]} declarations are in scope at depth d. */
    private int[] mNsCounts = new int[8];
    private String[] mNsPrefixes = new String[8];
    private String[] mNsUris = new String[8];

    @Override
    public void setFeature(String name, boolean state) throws XmlPullParserException {
        if (FEATURE_PROCESS_NAMESPACES.equals(name)) {
            if (mReader != null) {
                throw new XmlPullParserException("namespace processing set after setInput");
            }
            mProcessNamespaces = state;
        } else if (FEATURE_PROCESS_DOCDECL.equals(name)) {
            // The internal subset is always processed.
        } else if (state) {
            throw new XmlPullParserException("unsupported feature: " + name);
        }
    }

    @Override
    public boolean getFeature(String name) {
        return FEATURE_PROCESS_NAMESPACES.equals(name) ? mProcessNamespaces
                : FEATURE_PROCESS_DOCDECL.equals(name);
    }

    @Override
    public void setProperty(String name, Object value) throws XmlPullParserException {
        throw new XmlPullParserException("unsupported property: " + name);
    }

    @Override
    public Object getProperty(String name) {
        return null;
    }

    @Override
    public void setInput(Reader in) throws XmlPullParserException {
        try {
            reset(factory().createXMLStreamReader(in));
        } catch (XMLStreamException e) {
            throw new XmlPullParserException(e.getMessage(), this, e);
        }
    }

    @Override
    public void setInput(InputStream in, String encoding) throws XmlPullParserException {
        if (in == null) {
            throw new IllegalArgumentException("input stream is null");
        }
        try {
            reset(encoding == null ? factory().createXMLStreamReader(in)
                    : factory().createXMLStreamReader(in, encoding));
        } catch (XMLStreamException e) {
            throw new XmlPullParserException(e.getMessage(), this, e);
        }
    }

    private XMLInputFactory factory() {
        // The JDK's own implementation, never a StAX provider the app bundles.
        XMLInputFactory f = XMLInputFactory.newDefaultFactory();
        f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, mProcessNamespaces);
        f.setProperty(XMLInputFactory.IS_COALESCING, false);
        f.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, true);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty("http://java.sun.com/xml/stream/properties/ignore-external-dtd", true);
        f.setProperty("http://java.sun.com/xml/stream/properties/report-cdata-event", true);
        f.setXMLResolver((publicId, systemId, base, ns) ->
                new java.io.ByteArrayInputStream(new byte[0]));
        return f;
    }

    private void reset(XMLStreamReader reader) {
        mReader = reader;
        mPeeked = false;
        mType = START_DOCUMENT;
        mText = null;
        mDepth = 0;
        mNsCounts[0] = 0;
    }

    @Override
    public String getInputEncoding() {
        if (mReader == null) {
            return null;
        }
        String encoding = mReader.getEncoding();
        return encoding != null ? encoding : mReader.getCharacterEncodingScheme();
    }

    @Override
    public void defineEntityReplacementText(String entityName, String replacementText)
            throws XmlPullParserException {
        throw new XmlPullParserException("entity replacement text is not supported");
    }

    @Override
    public int next() throws XmlPullParserException, java.io.IOException {
        return advance(false);
    }

    @Override
    public int nextToken() throws XmlPullParserException, java.io.IOException {
        return advance(true);
    }

    private int advance(boolean tokens) throws XmlPullParserException {
        if (mReader == null) {
            throw new XmlPullParserException("setInput() was not called");
        }
        if (mType == END_TAG) {
            mDepth--;
        } else if (mType == END_DOCUMENT) {
            return END_DOCUMENT;
        }
        mText = null;
        StringBuilder text = null;
        while (true) {
            final int event;
            try {
                if (mPeeked) {
                    mPeeked = false;
                    event = mReader.getEventType();
                } else {
                    event = mReader.next();
                }
            } catch (XMLStreamException e) {
                throw new XmlPullParserException(e.getMessage(), this, e);
            }
            switch (event) {
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE,
                        XMLStreamConstants.CDATA, XMLStreamConstants.ENTITY_REFERENCE -> {
                    if (tokens) {
                        mText = mReader.getText();
                        return mType = switch (event) {
                            case XMLStreamConstants.CDATA -> CDSECT;
                            case XMLStreamConstants.ENTITY_REFERENCE -> ENTITY_REF;
                            default -> mDepth == 0 ? IGNORABLE_WHITESPACE : TEXT;
                        };
                    }
                    if (text == null) {
                        text = new StringBuilder();
                    }
                    if (event == XMLStreamConstants.ENTITY_REFERENCE) {
                        text.append(mReader.getText());
                    } else {
                        text.append(mReader.getTextCharacters(), mReader.getTextStart(),
                                mReader.getTextLength());
                    }
                }
                case XMLStreamConstants.COMMENT, XMLStreamConstants.PROCESSING_INSTRUCTION,
                        XMLStreamConstants.DTD -> {
                    if (tokens) {
                        if (event == XMLStreamConstants.PROCESSING_INSTRUCTION) {
                            String data = mReader.getPIData();
                            mText = data == null || data.isEmpty() ? mReader.getPITarget()
                                    : mReader.getPITarget() + " " + data;
                            return mType = PROCESSING_INSTRUCTION;
                        }
                        mText = mReader.getText();
                        return mType = event == XMLStreamConstants.COMMENT ? COMMENT : DOCDECL;
                    }
                }
                case XMLStreamConstants.START_DOCUMENT -> {
                }
                default -> {
                    // Whitespace outside the root element is not reported by next().
                    if (text != null && mDepth > 0) {
                        mPeeked = true;
                        mText = text.toString();
                        return mType = TEXT;
                    }
                    text = null;
                    if (event == XMLStreamConstants.START_ELEMENT) {
                        startTag();
                        return mType = START_TAG;
                    }
                    if (event == XMLStreamConstants.END_ELEMENT) {
                        return mType = END_TAG;
                    }
                    return mType = END_DOCUMENT;
                }
            }
        }
    }

    private void startTag() {
        mDepth++;
        if (mDepth + 1 >= mNsCounts.length) {
            mNsCounts = java.util.Arrays.copyOf(mNsCounts, mNsCounts.length * 2);
        }
        int count = mNsCounts[mDepth - 1];
        if (mProcessNamespaces) {
            final int declared = mReader.getNamespaceCount();
            if (count + declared > mNsPrefixes.length) {
                int size = Math.max(mNsPrefixes.length * 2, count + declared);
                mNsPrefixes = java.util.Arrays.copyOf(mNsPrefixes, size);
                mNsUris = java.util.Arrays.copyOf(mNsUris, size);
            }
            for (int i = 0; i < declared; i++) {
                String prefix = mReader.getNamespacePrefix(i);
                mNsPrefixes[count] = prefix == null || prefix.isEmpty() ? null : prefix;
                String uri = mReader.getNamespaceURI(i);
                mNsUris[count++] = uri != null ? uri : "";
            }
        }
        mNsCounts[mDepth] = count;
    }

    private boolean onTag() {
        return mType == START_TAG || mType == END_TAG;
    }

    private void checkStartTag(int index) {
        if (mType != START_TAG) {
            throw new IndexOutOfBoundsException("only START_TAG has attributes");
        }
        if (index < 0 || index >= mReader.getAttributeCount()) {
            throw new IndexOutOfBoundsException("attribute " + index);
        }
    }

    private static String orEmpty(String s) {
        return s != null ? s : "";
    }

    private static String orNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    @Override
    public int getEventType() {
        return mType;
    }

    @Override
    public int getDepth() {
        return mDepth;
    }

    @Override
    public int getNamespaceCount(int depth) throws XmlPullParserException {
        if (depth > mDepth || depth < 0) {
            throw new IndexOutOfBoundsException("depth " + depth);
        }
        return mNsCounts[depth];
    }

    @Override
    public String getNamespacePrefix(int pos) throws XmlPullParserException {
        if (pos < 0 || pos >= mNsCounts[mDepth]) {
            throw new IndexOutOfBoundsException("namespace " + pos);
        }
        return mNsPrefixes[pos];
    }

    @Override
    public String getNamespaceUri(int pos) throws XmlPullParserException {
        if (pos < 0 || pos >= mNsCounts[mDepth]) {
            throw new IndexOutOfBoundsException("namespace " + pos);
        }
        return mNsUris[pos];
    }

    @Override
    public String getNamespace(String prefix) {
        if ("xml".equals(prefix)) {
            return XML_NS;
        }
        if ("xmlns".equals(prefix)) {
            return XMLNS_NS;
        }
        for (int i = mNsCounts[mDepth] - 1; i >= 0; i--) {
            if (java.util.Objects.equals(prefix, mNsPrefixes[i])) {
                return mNsUris[i];
            }
        }
        return null;
    }

    @Override
    public String getNamespace() {
        return onTag() ? (mProcessNamespaces ? orEmpty(mReader.getNamespaceURI()) : NO_NAMESPACE)
                : null;
    }

    @Override
    public String getName() {
        if (mType == ENTITY_REF) {
            return mReader.getLocalName();
        }
        if (!onTag()) {
            return null;
        }
        String prefix = orNull(mReader.getPrefix());
        return mProcessNamespaces || prefix == null ? mReader.getLocalName()
                : prefix + ":" + mReader.getLocalName();
    }

    @Override
    public String getPrefix() {
        return onTag() && mProcessNamespaces ? orNull(mReader.getPrefix()) : null;
    }

    @Override
    public boolean isEmptyElementTag() throws XmlPullParserException {
        if (mType != START_TAG) {
            throw new XmlPullParserException("not on START_TAG", this, null);
        }
        // ponytail: StAX does not tell <a/> from <a></a>; parse the raw input if an app needs it.
        return false;
    }

    @Override
    public String getText() {
        return mType == START_DOCUMENT || mType == END_DOCUMENT || onTag() ? null : mText;
    }

    @Override
    public char[] getTextCharacters(int[] holderForStartAndLength) {
        String text = getText();
        if (text == null) {
            holderForStartAndLength[0] = -1;
            holderForStartAndLength[1] = -1;
            return null;
        }
        holderForStartAndLength[0] = 0;
        holderForStartAndLength[1] = text.length();
        return text.toCharArray();
    }

    @Override
    public boolean isWhitespace() throws XmlPullParserException {
        if (mType != TEXT && mType != IGNORABLE_WHITESPACE && mType != CDSECT) {
            throw new XmlPullParserException("not on text", this, null);
        }
        for (int i = 0; i < mText.length(); i++) {
            if (!Character.isWhitespace(mText.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int getAttributeCount() {
        return mType == START_TAG ? mReader.getAttributeCount() : -1;
    }

    @Override
    public String getAttributeNamespace(int index) {
        checkStartTag(index);
        return mProcessNamespaces ? orEmpty(mReader.getAttributeNamespace(index)) : NO_NAMESPACE;
    }

    @Override
    public String getAttributeName(int index) {
        checkStartTag(index);
        String local = mReader.getAttributeLocalName(index);
        String prefix = orNull(mReader.getAttributePrefix(index));
        return mProcessNamespaces || prefix == null ? local : prefix + ":" + local;
    }

    @Override
    public String getAttributePrefix(int index) {
        checkStartTag(index);
        return mProcessNamespaces ? orNull(mReader.getAttributePrefix(index)) : null;
    }

    @Override
    public String getAttributeType(int index) {
        checkStartTag(index);
        return "CDATA";
    }

    @Override
    public boolean isAttributeDefault(int index) {
        checkStartTag(index);
        return false;
    }

    @Override
    public String getAttributeValue(int index) {
        checkStartTag(index);
        return mReader.getAttributeValue(index);
    }

    @Override
    public String getAttributeValue(String namespace, String name) {
        if (mType != START_TAG) {
            throw new IndexOutOfBoundsException("only START_TAG has attributes");
        }
        for (int i = 0, n = mReader.getAttributeCount(); i < n; i++) {
            if (getAttributeName(i).equals(name)
                    && (namespace == null || namespace.equals(getAttributeNamespace(i)))) {
                return mReader.getAttributeValue(i);
            }
        }
        return null;
    }

    @Override
    public int getLineNumber() {
        return mReader != null ? mReader.getLocation().getLineNumber() : -1;
    }

    @Override
    public int getColumnNumber() {
        return mReader != null ? mReader.getLocation().getColumnNumber() : -1;
    }

    @Override
    public String getPositionDescription() {
        StringBuilder b = new StringBuilder(TYPE_NAMES[mType]);
        if (onTag()) {
            b.append(mType == START_TAG ? " <" : " </").append(getName()).append('>');
        }
        return b.append(" @").append(getLineNumber()).append(':').append(getColumnNumber())
                .toString();
    }

    @Override
    public void require(int type, String namespace, String name)
            throws XmlPullParserException {
        if (type != mType || (namespace != null && !namespace.equals(getNamespace()))
                || (name != null && !name.equals(getName()))) {
            throw new XmlPullParserException("expected " + TYPE_NAMES[type]
                    + (name != null ? " " + name : ""), this, null);
        }
    }

    @Override
    public String nextText() throws XmlPullParserException, java.io.IOException {
        if (mType != START_TAG) {
            throw new XmlPullParserException("parser must be on START_TAG to read next text",
                    this, null);
        }
        int type = next();
        if (type == TEXT) {
            String result = mText;
            if (next() != END_TAG) {
                throw new XmlPullParserException("event TEXT must be immediately followed by "
                        + "END_TAG", this, null);
            }
            return result;
        }
        if (type == END_TAG) {
            return "";
        }
        throw new XmlPullParserException("parser must be on START_TAG or TEXT to read text",
                this, null);
    }

    @Override
    public int nextTag() throws XmlPullParserException, java.io.IOException {
        int type = next();
        if (type == TEXT && isWhitespace()) {
            type = next();
        }
        if (type != START_TAG && type != END_TAG) {
            throw new XmlPullParserException("expected start or end tag", this, null);
        }
        return type;
    }
}
