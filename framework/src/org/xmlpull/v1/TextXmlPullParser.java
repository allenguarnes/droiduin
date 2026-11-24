package org.xmlpull.v1;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.HashMap;

/**
 * The text {@link XmlPullParser} {@link XmlPullParserFactory} hands out, in place of Android's
 * kXML: a streaming parser over a {@link Reader} with its own buffer, no JDK XML classes.
 *
 * <ul>
 * <li>{@code next()} merges text, CDATA and entity references across comments, processing
 *     instructions and DOCTYPEs, and drops whitespace outside the root element;
 *     {@code nextToken()} reports each token (the XML declaration excepted).
 * <li>Namespace processing is the XmlPull feature (off by default), changeable until parsing
 *     starts; {@code xmlns} attributes are then not reported.
 * <li>Entities: the five predefined, character references, general entities of the DOCTYPE
 *     internal subset and {@link #defineEntityReplacementText}. Parameter and external
 *     entities are never expanded and external DTDs never fetched.
 * <li>Line ends are normalized to {@code \n}, and become spaces in attribute values.
 * <li>{@code setInput(InputStream, null)} detects the encoding from a byte order mark or the
 *     XML declaration (UTF-8 otherwise).
 * <li>Relaxed mode ({@code Xml.FEATURE_RELAXED}) keeps unresolved entities as text, allows
 *     text outside the root element, unquoted and valueless attributes, and mismatched end
 *     tags.
 * </ul>
 */
final class TextXmlPullParser implements XmlPullParser {
    static final String FEATURE_RELAXED = "http://xmlpull.org/v1/doc/features.html#relaxed";
    private static final String PROPERTY_XMLDECL_VERSION =
            "http://xmlpull.org/v1/doc/properties.html#xmldecl-version";
    private static final String PROPERTY_XMLDECL_STANDALONE =
            "http://xmlpull.org/v1/doc/properties.html#xmldecl-standalone";
    private static final String XML_NS = "http://www.w3.org/XML/1998/namespace";
    private static final String XMLNS_NS = "http://www.w3.org/2000/xmlns/";
    /** The XML declaration, skipped by both {@code next} and {@code nextToken}. */
    private static final int XML_DECL = 100;

    private boolean mProcessNamespaces;
    private boolean mProcessDocdecl;
    private boolean mRelaxed;

    private Reader mReader;
    private String mEncoding;
    private final char[] mBuf = new char[8192];
    private int mPos;
    private int mLimit;
    /** 1-based position after the last character read, as kXML. */
    private int mLine;
    private int mColumn;
    /** Whether the first token was read (features are fixed from then on). */
    private boolean mStarted;

    private int mType;
    /** Text of the current token, built in {@link #mTxt}. */
    private char[] mTxt = new char[128];
    private int mTxtLen;
    private String mText;
    /** Entity name on ENTITY_REF. */
    private String mEntityName;
    private boolean mEmpty;
    /** An empty-element tag's END_TAG is next. */
    private boolean mPendingEnd;
    private String mVersion;
    private Boolean mStandalone;
    private HashMap<String, String> mEntities;

    private int mDepth;
    /** Per depth (1-based): namespace, prefix, name, raw name. */
    private String[] mElements = new String[32];
    /** Attributes of the current START_TAG: namespace, prefix, name, value. */
    private String[] mAttrs = new String[32];
    private int mAttrCount = -1;
    /** Namespace stack: {@code mNsCounts[d]} declarations are in scope at depth d. */
    private int[] mNsCounts = new int[8];
    private String[] mNs = new String[16];

    @Override
    public void setFeature(String name, boolean state) throws XmlPullParserException {
        if (mStarted) {
            throw new XmlPullParserException("features must be set before parsing", this, null);
        }
        if (FEATURE_PROCESS_NAMESPACES.equals(name)) {
            mProcessNamespaces = state;
        } else if (FEATURE_PROCESS_DOCDECL.equals(name)) {
            mProcessDocdecl = state;
        } else if (FEATURE_RELAXED.equals(name)) {
            mRelaxed = state;
        } else if (state) {
            throw new XmlPullParserException("unsupported feature: " + name, this, null);
        }
    }

    @Override
    public boolean getFeature(String name) {
        return FEATURE_PROCESS_NAMESPACES.equals(name) ? mProcessNamespaces
                : FEATURE_PROCESS_DOCDECL.equals(name) ? mProcessDocdecl
                : FEATURE_RELAXED.equals(name) && mRelaxed;
    }

    @Override
    public void setProperty(String name, Object value) throws XmlPullParserException {
        throw new XmlPullParserException("unsupported property: " + name);
    }

    @Override
    public Object getProperty(String name) {
        return PROPERTY_XMLDECL_VERSION.equals(name) ? mVersion
                : PROPERTY_XMLDECL_STANDALONE.equals(name) ? mStandalone : null;
    }

    @Override
    public void setInput(Reader in) throws XmlPullParserException {
        reset(in, null);
    }

    /**
     * The charset named {@code name}, also when it is spelled with underscores: apps pass
     * {@code android.util.Xml.Encoding.UTF_8.name()} ("UTF_8"), which Android's ICU charsets
     * accept and the JDK's do not.
     */
    private static Charset charset(String name) {
        try {
            return Charset.forName(name);
        } catch (IllegalArgumentException e) {
            return Charset.forName(name.replace('_', '-'));
        }
    }

    @Override
    public void setInput(InputStream in, String encoding) throws XmlPullParserException {
        if (in == null) {
            throw new IllegalArgumentException("input stream is null");
        }
        try {
            if (encoding == null) {
                if (!in.markSupported()) {
                    in = new BufferedInputStream(in);
                }
                encoding = detectEncoding(in);
            }
            reset(new InputStreamReader(in, charset(encoding)), encoding);
        } catch (IOException | IllegalArgumentException e) {
            throw new XmlPullParserException("cannot read with encoding " + encoding + ": " + e,
                    this, e);
        }
    }

    /**
     * The encoding of {@code in} (marked and reset), from its byte order mark or its XML
     * declaration. Reads no more than the declaration, so a stream that blocks after it does
     * not block here.
     */
    private static String detectEncoding(InputStream in) throws IOException {
        in.mark(1024);
        int b0 = in.read(), b1 = in.read();
        try {
            if (b0 == 0xFE && b1 == 0xFF || b0 == 0 && b1 == '<') {
                return "UTF-16BE";
            }
            if (b0 == 0xFF && b1 == 0xFE || b0 == '<' && b1 == 0) {
                return "UTF-16LE";
            }
            if (b0 == 0xEF && b1 == 0xBB) {
                return "UTF-8";
            }
            if (b0 != '<' || b1 != '?') {
                return "UTF-8";
            }
            // Bytes of "<?xml ... ?>" through "?>": ASCII in every encoding that gets here.
            StringBuilder decl = new StringBuilder("<?");
            for (int c; decl.length() < 1024 && (c = in.read()) >= 0; ) {
                decl.append((char) c);
                if (c == '>' && decl.charAt(decl.length() - 2) == '?') {
                    break;
                }
            }
            String encoding = pseudoAttribute(decl.toString(), "encoding");
            return encoding != null ? encoding : "UTF-8";
        } finally {
            in.reset();
        }
    }

    /** {@code name="value"} of an XML declaration, or null. */
    private static String pseudoAttribute(String decl, String name) {
        int i = decl.indexOf(name);
        while (i > 0) {
            int j = i + name.length();
            while (j < decl.length() && decl.charAt(j) <= ' ') {
                j++;
            }
            if (j < decl.length() && decl.charAt(j) == '=' && decl.charAt(i - 1) <= ' ') {
                j++;
                while (j < decl.length() && decl.charAt(j) <= ' ') {
                    j++;
                }
                if (j < decl.length()) {
                    char quote = decl.charAt(j);
                    int end = decl.indexOf(quote, j + 1);
                    if ((quote == '"' || quote == '\'') && end > 0) {
                        return decl.substring(j + 1, end);
                    }
                }
            }
            i = decl.indexOf(name, i + 1);
        }
        return null;
    }

    private void reset(Reader in, String encoding) {
        mReader = in;
        mEncoding = encoding;
        mPos = mLimit = 0;
        mLine = 1;
        mColumn = 1;
        mStarted = false;
        mType = START_DOCUMENT;
        mText = null;
        mEntityName = null;
        mPendingEnd = false;
        mVersion = null;
        mStandalone = null;
        mEntities = null;
        mDepth = 0;
        mAttrCount = -1;
        mNsCounts[0] = 0;
    }

    @Override
    public String getInputEncoding() {
        return mEncoding;
    }

    @Override
    public void defineEntityReplacementText(String entityName, String replacementText)
            throws XmlPullParserException {
        if (mEntities == null) {
            mEntities = new HashMap<>();
        }
        mEntities.put(entityName, replacementText);
    }

    // --- Input ---

    /** The character {@code ahead} positions on, or -1 past the end. */
    private int peek(int ahead) throws IOException {
        if (mPos + ahead >= mLimit) {
            fill(ahead + 1);
            if (mPos + ahead >= mLimit) {
                return -1;
            }
        }
        return mBuf[mPos + ahead];
    }

    /** Makes {@code n} characters available unless the input ends first. */
    private void fill(int n) throws IOException {
        if (mPos > 0) {
            System.arraycopy(mBuf, mPos, mBuf, 0, mLimit - mPos);
            mLimit -= mPos;
            mPos = 0;
        }
        while (mLimit < n) {
            int read = mReader.read(mBuf, mLimit, mBuf.length - mLimit);
            if (read < 0) {
                return;
            }
            if (!mStarted && mLimit == 0 && read > 0 && mBuf[0] == '﻿') {
                // Byte order mark.
                System.arraycopy(mBuf, 1, mBuf, 0, --read);
            }
            mLimit += read;
        }
    }

    /** Consumes one character, {@code \r\n} and {@code \r} as {@code \n}; -1 at the end. */
    private int read() throws IOException {
        int c = mPos < mLimit ? mBuf[mPos] : peek(0);
        if (c < 0) {
            return -1;
        }
        mPos++;
        if (c == '\r') {
            if (peek(0) == '\n') {
                mPos++;
            }
            c = '\n';
        }
        if (c == '\n') {
            mLine++;
            mColumn = 1;
        } else {
            mColumn++;
        }
        return c;
    }

    private int readOrFail() throws IOException, XmlPullParserException {
        int c = read();
        if (c < 0) {
            throw error("unexpected end of document");
        }
        return c;
    }

    private void expect(char c) throws IOException, XmlPullParserException {
        int got = read();
        if (got != c) {
            throw error("expected '" + c + "' but was "
                    + (got < 0 ? "end of document" : "'" + (char) got + "'"));
        }
    }

    private void expect(String s) throws IOException, XmlPullParserException {
        for (int i = 0; i < s.length(); i++) {
            expect(s.charAt(i));
        }
    }

    private boolean startsWith(String s) throws IOException {
        for (int i = 0; i < s.length(); i++) {
            if (peek(i) != s.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private void skipWhitespace() throws IOException {
        for (int c; (c = peek(0)) >= 0 && c <= ' '; ) {
            read();
        }
    }

    private void append(int c) {
        if (mTxtLen == mTxt.length) {
            mTxt = Arrays.copyOf(mTxt, mTxtLen * 2);
        }
        mTxt[mTxtLen++] = (char) c;
    }

    private void append(String s) {
        for (int i = 0; i < s.length(); i++) {
            append(s.charAt(i));
        }
    }

    private String txt(int from) {
        return new String(mTxt, from, mTxtLen - from);
    }

    private XmlPullParserException error(String message) {
        return new XmlPullParserException(message, this, null);
    }

    // --- Tokens ---

    /** The kind of token at the input position, without consuming it. */
    private int peekType() throws IOException {
        int c = peek(0);
        if (c < 0) {
            return END_DOCUMENT;
        }
        if (c == '&') {
            return ENTITY_REF;
        }
        if (c != '<') {
            return TEXT;
        }
        switch (peek(1)) {
            case '/':
                return END_TAG;
            case '?':
                return startsWith("<?xml") && peek(5) >= 0 && peek(5) <= ' ' && !mStarted
                        ? XML_DECL : PROCESSING_INSTRUCTION;
            case '!':
                if (peek(2) == '-') {
                    return COMMENT;
                }
                return peek(2) == '[' ? CDSECT : DOCDECL;
            default:
                return START_TAG;
        }
    }

    @Override
    public int next() throws XmlPullParserException, IOException {
        return advance(false);
    }

    @Override
    public int nextToken() throws XmlPullParserException, IOException {
        return advance(true);
    }

    private int advance(boolean tokens) throws XmlPullParserException, IOException {
        if (mReader == null) {
            throw new XmlPullParserException("setInput() was not called");
        }
        if (mType == END_TAG) {
            mDepth--;
        } else if (mType == END_DOCUMENT) {
            return END_DOCUMENT;
        }
        mText = null;
        mEntityName = null;
        if (mPendingEnd) {
            // kXML keeps the attribute count on an empty element's END_TAG.
            mPendingEnd = false;
            return mType = END_TAG;
        }
        mAttrCount = -1;
        mTxtLen = 0;
        while (true) {
            int type = peekType();
            mStarted = true;
            switch (type) {
                case TEXT, ENTITY_REF -> {
                    if (tokens) {
                        if (type == ENTITY_REF) {
                            read();
                            mText = readEntity(false);
                            return mType = ENTITY_REF;
                        }
                        readText(false);
                        if (mDepth == 0 && !mRelaxed && !isWhitespace(mTxt, mTxtLen)) {
                            throw error("text outside the root element");
                        }
                        mText = txt(0);
                        return mType = mDepth == 0 ? IGNORABLE_WHITESPACE : TEXT;
                    }
                    readText(true);
                }
                case CDSECT -> {
                    expect("<![CDATA[");
                    while (!startsWith("]]>")) {
                        append(readOrFail());
                    }
                    expect("]]>");
                    if (tokens) {
                        mText = txt(0);
                        return mType = CDSECT;
                    }
                }
                case COMMENT, PROCESSING_INSTRUCTION, DOCDECL -> {
                    int from = mTxtLen;
                    if (type == COMMENT) {
                        readComment();
                    } else if (type == PROCESSING_INSTRUCTION) {
                        expect("<?");
                        readUntil("?>");
                    } else {
                        readDocdecl();
                    }
                    if (tokens) {
                        mText = txt(from);
                        return mType = type;
                    }
                    mTxtLen = from;
                }
                case XML_DECL -> readXmlDecl();
                default -> {
                    // As kXML, empty text (an empty CDATA section) is no TEXT event.
                    if (mTxtLen > 0) {
                        if (mDepth > 0) {
                            mText = txt(0);
                            return mType = TEXT;
                        }
                        if (!mRelaxed && !isWhitespace(mTxt, mTxtLen)) {
                            throw error("text outside the root element");
                        }
                        mTxtLen = 0;
                    }
                    if (type == START_TAG) {
                        readStartTag();
                    } else if (type == END_TAG) {
                        readEndTag();
                    } else if (mDepth > 0 && !mRelaxed) {
                        throw error("unexpected end of document: </"
                                + mElements[mDepth * 4 - 1] + "> missing");
                    }
                    return mType = type;
                }
            }
        }
    }

    /** Text through the next markup; with {@code entities}, also through entity references. */
    private void readText(boolean entities) throws IOException, XmlPullParserException {
        for (int c; (c = peek(0)) >= 0 && c != '<'; ) {
            if (c != '&') {
                append(read());
            } else if (entities) {
                read();
                String value = readEntity(true);
                if (value != null) {
                    append(value);
                }
            } else {
                return;
            }
        }
    }

    /**
     * After '&': reads the reference through ';' and returns its replacement text. An
     * unresolved entity throws, unless relaxed (then {@code inText} appends it literally and
     * null returns) or reported as a token (null, as kXML).
     */
    private String readEntity(boolean inText) throws IOException, XmlPullParserException {
        int start = mTxtLen;
        for (int c; (c = readOrFail()) != ';'; ) {
            if (c <= ' ' || c == '<' || c == '&' || mTxtLen - start > 64) {
                if (mRelaxed && inText) {
                    String raw = txt(start);
                    mTxtLen = start;
                    append('&');
                    append(raw);
                    append(c);
                    return null;
                }
                throw error("unterminated entity reference");
            }
            append(c);
        }
        String name = txt(start);
        mTxtLen = start;
        mEntityName = name;
        String value = resolve(name);
        if (value == null) {
            if (mRelaxed && inText) {
                append('&');
                append(name);
                append(';');
                return null;
            }
            if (!inText) {
                return null;
            }
            throw error("unresolved: &" + name + ";");
        }
        return value;
    }

    private String resolve(String name) throws XmlPullParserException {
        switch (name) {
            case "amp": return "&";
            case "lt": return "<";
            case "gt": return ">";
            case "quot": return "\"";
            case "apos": return "'";
            default:
                break;
        }
        if (name.startsWith("#")) {
            try {
                int cp = name.startsWith("#x") ? Integer.parseInt(name, 2, name.length(), 16)
                        : Integer.parseInt(name, 1, name.length(), 10);
                return Character.toString(cp);
            } catch (IllegalArgumentException e) {
                throw error("bad character reference &" + name + ";");
            }
        }
        return mEntities != null ? mEntities.get(name) : null;
    }

    private void readComment() throws IOException, XmlPullParserException {
        expect("<!--");
        readUntil("-->");
    }

    /** Appends characters up to {@code end}, which it consumes. */
    private void readUntil(String end) throws IOException, XmlPullParserException {
        while (!startsWith(end)) {
            append(readOrFail());
        }
        expect(end);
    }

    /**
     * {@code <!DOCTYPE ...>}: appends its content after "DOCTYPE" (kXML's DOCDECL text) and
     * defines the general entities of its internal subset.
     */
    private void readDocdecl() throws IOException, XmlPullParserException {
        expect("<!DOCTYPE");
        int from = mTxtLen;
        int brackets = 0;
        char quote = 0;
        while (true) {
            int c = readOrFail();
            if (quote != 0) {
                quote = c == quote ? 0 : quote;
            } else if (c == '"' || c == '\'') {
                quote = (char) c;
            } else if (c == '[') {
                brackets++;
            } else if (c == ']') {
                brackets--;
            } else if (c == '<' && brackets > 0 && startsWith("!--")) {
                append(c);
                expect("!--");
                append("!--");
                readUntil("-->");
                append("-->");
                continue;
            } else if (c == '>' && brackets <= 0) {
                break;
            }
            append(c);
        }
        defineEntities(txt(from));
    }

    /** Defines the internal subset's {@code <!ENTITY name "value">} declarations. */
    private void defineEntities(String decl) throws XmlPullParserException {
        for (int i = decl.indexOf("<!ENTITY"); i >= 0; i = decl.indexOf("<!ENTITY", i + 1)) {
            int j = i + 8;
            while (j < decl.length() && decl.charAt(j) <= ' ') {
                j++;
            }
            if (j >= decl.length() || decl.charAt(j) == '%') {
                continue; // parameter entity
            }
            int nameStart = j;
            while (j < decl.length() && decl.charAt(j) > ' ') {
                j++;
            }
            String name = decl.substring(nameStart, j);
            while (j < decl.length() && decl.charAt(j) <= ' ') {
                j++;
            }
            if (j >= decl.length() || decl.charAt(j) != '"' && decl.charAt(j) != '\'') {
                continue; // external entity
            }
            int end = decl.indexOf(decl.charAt(j), j + 1);
            if (end < 0) {
                continue;
            }
            if (mEntities == null) {
                mEntities = new HashMap<>();
            }
            // The first declaration binds (XML 1.0 section 4.2).
            String value = decl.substring(j + 1, end);
            mEntities.putIfAbsent(name, value.indexOf('&') < 0 ? value : expand(value));
        }
    }

    /** Character and already defined entity references in an entity value. */
    private String expand(String value) throws XmlPullParserException {
        StringBuilder b = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            int semi = c == '&' ? value.indexOf(';', i) : -1;
            String replacement = semi > 0 ? resolve(value.substring(i + 1, semi)) : null;
            if (replacement == null) {
                b.append(c);
            } else {
                b.append(replacement);
                i = semi;
            }
        }
        return b.toString();
    }

    private void readXmlDecl() throws IOException, XmlPullParserException {
        expect("<?xml");
        int from = mTxtLen;
        readUntil("?>");
        String decl = " " + txt(from);
        mTxtLen = from;
        mVersion = pseudoAttribute(decl, "version");
        String standalone = pseudoAttribute(decl, "standalone");
        mStandalone = standalone == null ? null : "yes".equals(standalone);
    }

    private String readName() throws IOException, XmlPullParserException {
        int from = mTxtLen;
        for (int c; (c = peek(0)) > ' ' && c != '>' && c != '/' && c != '=' && c != '<'; ) {
            append(read());
        }
        if (mTxtLen == from) {
            int c = peek(0);
            throw error("expected a name but was "
                    + (c < 0 ? "end of document" : "'" + (char) c + "'"));
        }
        String name = txt(from);
        mTxtLen = from;
        return name;
    }

    private void readStartTag() throws IOException, XmlPullParserException {
        read();
        String raw = readName();
        int count = 0;
        while (true) {
            skipWhitespace();
            int c = peek(0);
            if (c == '/') {
                read();
                expect('>');
                mEmpty = true;
                break;
            }
            if (c == '>') {
                read();
                mEmpty = false;
                break;
            }
            if (c < 0) {
                throw error("unexpected end of document in <" + raw + ">");
            }
            String name = readName();
            skipWhitespace();
            if (peek(0) != '=') {
                if (!mRelaxed) {
                    throw error("attribute " + name + " has no value");
                }
                addAttribute(count++, name, name);
                continue;
            }
            read();
            skipWhitespace();
            int quote = peek(0);
            if (quote == '"' || quote == '\'') {
                read();
            } else if (mRelaxed) {
                quote = ' '; // unquoted, through whitespace or '>'
            } else {
                throw error("attribute value of " + name + " must be quoted");
            }
            int from = mTxtLen;
            for (int v; quote != ' ' ? (v = readOrFail()) != quote
                    : (v = peek(0)) > ' ' && v != '>' && read() >= 0; ) {
                if (v == '&') {
                    String value = readEntity(true);
                    if (value != null) {
                        append(value);
                    }
                } else if (v == '<' && !mRelaxed) {
                    throw error("'<' in the value of attribute " + name);
                } else {
                    // Line ends become spaces; kXML keeps tabs.
                    append(v == '\n' ? ' ' : v);
                }
            }
            String value = txt(from);
            mTxtLen = from;
            // Duplicate attributes are kept, as kXML does.
            addAttribute(count++, name, value);
        }
        mAttrCount = count;
        mPendingEnd = mEmpty;

        int depth = ++mDepth;
        if (depth * 4 + 4 > mElements.length) {
            mElements = Arrays.copyOf(mElements, mElements.length * 2);
        }
        if (depth + 1 >= mNsCounts.length) {
            mNsCounts = Arrays.copyOf(mNsCounts, mNsCounts.length * 2);
        }
        mNsCounts[depth] = mNsCounts[depth - 1];
        int e = depth * 4;
        mElements[e + 3] = raw;
        if (!mProcessNamespaces) {
            mElements[e] = NO_NAMESPACE;
            mElements[e + 1] = null;
            mElements[e + 2] = raw;
            return;
        }
        declareNamespaces();
        int colon = raw.indexOf(':');
        String prefix = colon > 0 ? raw.substring(0, colon) : null;
        String uri = getNamespace(prefix);
        if (uri == null) {
            if (prefix != null && !mRelaxed) {
                throw error("undefined prefix: " + prefix);
            }
            uri = NO_NAMESPACE;
        }
        mElements[e] = uri;
        mElements[e + 1] = prefix;
        mElements[e + 2] = colon > 0 ? raw.substring(colon + 1) : raw;
        for (int i = 0; i < mAttrCount; i++) {
            String name = mAttrs[i * 4 + 2];
            colon = name.indexOf(':');
            if (colon <= 0) {
                continue; // unprefixed attributes have no namespace
            }
            prefix = name.substring(0, colon);
            uri = getNamespace(prefix);
            if (uri == null) {
                if (!mRelaxed) {
                    throw error("undefined prefix: " + prefix);
                }
                continue;
            }
            mAttrs[i * 4] = uri;
            mAttrs[i * 4 + 1] = prefix;
            mAttrs[i * 4 + 2] = name.substring(colon + 1);
        }
    }

    private void addAttribute(int i, String name, String value) {
        if (i * 4 + 4 > mAttrs.length) {
            mAttrs = Arrays.copyOf(mAttrs, mAttrs.length * 2);
        }
        mAttrs[i * 4] = NO_NAMESPACE;
        mAttrs[i * 4 + 1] = null;
        mAttrs[i * 4 + 2] = name;
        mAttrs[i * 4 + 3] = value;
    }

    /** Moves the current tag's {@code xmlns} attributes onto the namespace stack. */
    private void declareNamespaces() {
        int kept = 0;
        for (int i = 0; i < mAttrCount; i++) {
            String name = mAttrs[i * 4 + 2];
            boolean isDefault = name.equals("xmlns");
            if (!isDefault && !name.startsWith("xmlns:")) {
                if (kept != i) {
                    System.arraycopy(mAttrs, i * 4, mAttrs, kept * 4, 4);
                }
                kept++;
                continue;
            }
            int n = mNsCounts[mDepth]++;
            if (n * 2 + 2 > mNs.length) {
                mNs = Arrays.copyOf(mNs, mNs.length * 2);
            }
            mNs[n * 2] = isDefault ? null : name.substring(6);
            mNs[n * 2 + 1] = mAttrs[i * 4 + 3];
        }
        mAttrCount = kept;
    }

    private void readEndTag() throws IOException, XmlPullParserException {
        expect("</");
        String raw = readName();
        skipWhitespace();
        expect('>');
        if (mDepth == 0) {
            if (mRelaxed) {
                // Report it, but at depth 0 stay there.
                mDepth = 1;
                mElements[7] = raw;
                mElements[4] = NO_NAMESPACE;
                mElements[5] = null;
                mElements[6] = raw;
                mNsCounts[1] = mNsCounts[0];
                return;
            }
            throw error("unexpected </" + raw + ">");
        }
        String open = mElements[mDepth * 4 + 3];
        if (!raw.equals(open)) {
            if (!mRelaxed) {
                throw error("expected </" + open + "> but was </" + raw + ">");
            }
            // Relaxed: the END_TAG reports the name written.
            mElements[mDepth * 4 + 2] = mElements[mDepth * 4 + 3] = raw;
        }
    }

    private static boolean isWhitespace(char[] text, int length) {
        for (int i = 0; i < length; i++) {
            if (text[i] > ' ') {
                return false;
            }
        }
        return true;
    }

    // --- State ---

    private boolean onTag() {
        return mType == START_TAG || mType == END_TAG;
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
        return mNs[pos * 2];
    }

    @Override
    public String getNamespaceUri(int pos) throws XmlPullParserException {
        if (pos < 0 || pos >= mNsCounts[mDepth]) {
            throw new IndexOutOfBoundsException("namespace " + pos);
        }
        return mNs[pos * 2 + 1];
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
            if (prefix == null ? mNs[i * 2] == null : prefix.equals(mNs[i * 2])) {
                return mNs[i * 2 + 1];
            }
        }
        return null;
    }

    @Override
    public String getNamespace() {
        return onTag() ? mElements[mDepth * 4] : null;
    }

    @Override
    public String getName() {
        if (mType == ENTITY_REF) {
            return mEntityName;
        }
        return onTag() ? mElements[mDepth * 4 + 2] : null;
    }

    @Override
    public String getPrefix() {
        return onTag() ? mElements[mDepth * 4 + 1] : null;
    }

    @Override
    public boolean isEmptyElementTag() throws XmlPullParserException {
        if (mType != START_TAG) {
            throw error("not on START_TAG");
        }
        return mEmpty;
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
            throw error("not on text");
        }
        for (int i = 0; i < mText.length(); i++) {
            if (mText.charAt(i) > ' ') {
                return false;
            }
        }
        return true;
    }

    private void checkAttribute(int index) {
        if (mType != START_TAG) {
            throw new IndexOutOfBoundsException("only START_TAG has attributes");
        }
        if (index < 0 || index >= mAttrCount) {
            throw new IndexOutOfBoundsException("attribute " + index);
        }
    }

    @Override
    public int getAttributeCount() {
        return mAttrCount;
    }

    @Override
    public String getAttributeNamespace(int index) {
        checkAttribute(index);
        return mAttrs[index * 4];
    }

    @Override
    public String getAttributeName(int index) {
        checkAttribute(index);
        return mAttrs[index * 4 + 2];
    }

    @Override
    public String getAttributePrefix(int index) {
        checkAttribute(index);
        return mAttrs[index * 4 + 1];
    }

    @Override
    public String getAttributeType(int index) {
        checkAttribute(index);
        return "CDATA";
    }

    @Override
    public boolean isAttributeDefault(int index) {
        checkAttribute(index);
        return false;
    }

    @Override
    public String getAttributeValue(int index) {
        checkAttribute(index);
        return mAttrs[index * 4 + 3];
    }

    @Override
    public String getAttributeValue(String namespace, String name) {
        if (mType != START_TAG) {
            throw new IndexOutOfBoundsException("only START_TAG has attributes");
        }
        for (int i = 0; i < mAttrCount; i++) {
            if (mAttrs[i * 4 + 2].equals(name)
                    && (namespace == null || namespace.equals(mAttrs[i * 4]))) {
                return mAttrs[i * 4 + 3];
            }
        }
        return null;
    }

    @Override
    public int getLineNumber() {
        return mLine;
    }

    @Override
    public int getColumnNumber() {
        return mColumn;
    }

    @Override
    public String getPositionDescription() {
        StringBuilder b = new StringBuilder(TYPES[mType]);
        if (onTag()) {
            b.append(mType == START_TAG ? " <" : " </").append(mElements[mDepth * 4 + 3])
                    .append('>');
        } else if (mText != null) {
            String t = mText.length() > 16 ? mText.substring(0, 16) + "..." : mText;
            b.append(" '").append(t).append('\'');
        }
        return b.append(" @").append(mLine).append(':').append(mColumn).toString();
    }

    @Override
    public void require(int type, String namespace, String name)
            throws XmlPullParserException {
        if (type != mType || (namespace != null && !namespace.equals(getNamespace()))
                || (name != null && !name.equals(getName()))) {
            throw error("expected " + TYPES[type] + (name != null ? " " + name : ""));
        }
    }

    @Override
    public String nextText() throws XmlPullParserException, IOException {
        if (mType != START_TAG) {
            throw error("parser must be on START_TAG to read next text");
        }
        int type = next();
        if (type == TEXT) {
            String result = mText;
            if (next() != END_TAG) {
                throw error("event TEXT must be immediately followed by END_TAG");
            }
            return result;
        }
        if (type == END_TAG) {
            return "";
        }
        throw error("parser must be on START_TAG or TEXT to read text");
    }

    @Override
    public int nextTag() throws XmlPullParserException, IOException {
        int type = next();
        if (type == TEXT && isWhitespace()) {
            type = next();
        }
        if (type != START_TAG && type != END_TAG) {
            throw error("expected start or end tag");
        }
        return type;
    }
}
