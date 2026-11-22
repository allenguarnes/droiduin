package droiduin.text;

import org.xml.sax.ContentHandler;
import org.xml.sax.DTDHandler;
import org.xml.sax.EntityResolver;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXNotRecognizedException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.AttributesImpl;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;

/**
 * A lenient HTML tokenizer behind a SAX {@link XMLReader}, for {@code android.text.Html} (AOSP
 * uses TagSoup there). It never fails on bad markup and reports a well-formed element stream
 * the way TagSoup does for the markup apps put in strings:
 * <ul>
 * <li>the document is wrapped in {@code html} and {@code body};
 * <li>element and attribute names are lower-cased; attribute values may be unquoted, and a
 *     bare attribute's value is its name;
 * <li>void elements ({@code br}, {@code img}, ...) end right after they start;
 * <li>an end tag closes every element opened after its match and is dropped without one;
 *     everything still open ends at the end of input;
 * <li>a block element closes an open {@code p}, and {@code li} closes the previous item of
 *     its list;
 * <li>{@code script} and {@code style} content is raw text; comments, doctypes, processing
 *     instructions and CDATA markers are skipped;
 * <li>character references and the HTML 4 named entities are decoded; an unknown entity or a
 *     {@code <} that starts no tag stays literal text.
 * </ul>
 * Inline elements cut by a block are not restarted inside it (TagSoup restarts some).
 */
public final class HtmlReader implements XMLReader {
    private static final String[] VOID = {"area", "base", "basefont", "br", "col", "embed",
        "frame", "hr", "img", "input", "isindex", "link", "meta", "param", "source", "track",
        "wbr"};
    private static final String[] BLOCK = {"address", "blockquote", "center", "dd", "dir",
        "div", "dl", "dt", "fieldset", "form", "h1", "h2", "h3", "h4", "h5", "h6", "hr", "li",
        "menu", "ol", "p", "pre", "table", "ul"};
    private static final AttributesImpl NO_ATTRIBUTES = new AttributesImpl();

    private ContentHandler mContentHandler;
    private EntityResolver mEntityResolver;
    private DTDHandler mDtdHandler;
    private ErrorHandler mErrorHandler;

    // Per parse.
    private String mText;
    private int mPos;
    private final ArrayList<String> mOpen = new ArrayList<>();
    private final StringBuilder mChars = new StringBuilder();

    @Override
    public boolean getFeature(String name) throws SAXNotRecognizedException {
        throw new SAXNotRecognizedException(name);
    }

    @Override
    public void setFeature(String name, boolean value) throws SAXNotRecognizedException {
        throw new SAXNotRecognizedException(name);
    }

    @Override
    public Object getProperty(String name) throws SAXNotRecognizedException {
        throw new SAXNotRecognizedException(name);
    }

    @Override
    public void setProperty(String name, Object value) throws SAXNotRecognizedException {
        throw new SAXNotRecognizedException(name);
    }

    @Override
    public void setEntityResolver(EntityResolver resolver) {
        mEntityResolver = resolver;
    }

    @Override
    public EntityResolver getEntityResolver() {
        return mEntityResolver;
    }

    @Override
    public void setDTDHandler(DTDHandler handler) {
        mDtdHandler = handler;
    }

    @Override
    public DTDHandler getDTDHandler() {
        return mDtdHandler;
    }

    @Override
    public void setContentHandler(ContentHandler handler) {
        mContentHandler = handler;
    }

    @Override
    public ContentHandler getContentHandler() {
        return mContentHandler;
    }

    @Override
    public void setErrorHandler(ErrorHandler handler) {
        mErrorHandler = handler;
    }

    @Override
    public ErrorHandler getErrorHandler() {
        return mErrorHandler;
    }

    @Override
    public void parse(String systemId) throws SAXException {
        throw new SAXException("HtmlReader reads character streams only");
    }

    @Override
    public void parse(InputSource input) throws IOException, SAXException {
        Reader reader = input.getCharacterStream();
        if (reader == null) {
            throw new SAXException("HtmlReader reads character streams only");
        }
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[4096];
        for (int n; (n = reader.read(buf)) > 0; ) {
            sb.append(buf, 0, n);
        }
        mText = sb.toString();
        mPos = 0;
        mOpen.clear();
        mChars.setLength(0);
        ContentHandler h = mContentHandler;
        h.startDocument();
        open("html", NO_ATTRIBUTES);
        open("body", NO_ATTRIBUTES);
        while (mPos < mText.length()) {
            char c = mText.charAt(mPos);
            if (c == '<' && markup()) {
                continue;
            }
            if (c == '&') {
                entity(mChars);
            } else {
                mChars.append(c);
                mPos++;
            }
        }
        flush();
        closeTo(0);
        h.endDocument();
        mText = null;
    }

    /** Handles the markup at {@code <}; false if it starts none (then it is text). */
    private boolean markup() throws SAXException {
        String t = mText;
        int n = t.length();
        if (mPos + 1 >= n) {
            return false;
        }
        char c = t.charAt(mPos + 1);
        if (c == '!' || c == '?') {
            flush();
            if (t.startsWith("<!--", mPos)) {
                int end = t.indexOf("-->", mPos + 4);
                mPos = end < 0 ? n : end + 3;
            } else {
                int end = t.indexOf('>', mPos);
                mPos = end < 0 ? n : end + 1;
            }
            return true;
        }
        boolean endTag = c == '/';
        int nameStart = mPos + (endTag ? 2 : 1);
        if (nameStart >= n || !isNameStart(t.charAt(nameStart))) {
            if (endTag && nameStart < n && t.charAt(nameStart) == '>') {
                mPos = nameStart + 1; // "</>": dropped
                return true;
            }
            return false;
        }
        int i = nameStart;
        while (i < n && isNameChar(t.charAt(i))) {
            i++;
        }
        String name = t.substring(nameStart, i).toLowerCase(Locale.ROOT);
        flush();
        AttributesImpl attrs = endTag ? NO_ATTRIBUTES : new AttributesImpl();
        mPos = i;
        boolean selfClosing = attributes(attrs);
        if (endTag) {
            endTag(name);
        } else {
            startTag(name, attrs, selfClosing);
        }
        return true;
    }

    /** Reads attributes up to and past {@code >}; true if the tag ended with {@code />}. */
    private boolean attributes(AttributesImpl attrs) {
        String t = mText;
        int n = t.length();
        boolean selfClosing = false;
        while (mPos < n) {
            char c = t.charAt(mPos);
            if (c == '>') {
                mPos++;
                return selfClosing;
            }
            if (c == '/' || Character.isWhitespace(c) || c == '"' || c == '\'' || c == '=') {
                selfClosing = c == '/';
                mPos++;
                continue;
            }
            selfClosing = false;
            int s = mPos;
            while (mPos < n && !Character.isWhitespace(t.charAt(mPos))
                    && "=>/\"'".indexOf(t.charAt(mPos)) < 0) {
                mPos++;
            }
            String name = t.substring(s, mPos).toLowerCase(Locale.ROOT);
            int k = mPos;
            while (k < n && Character.isWhitespace(t.charAt(k))) {
                k++;
            }
            String value = name;
            if (k < n && t.charAt(k) == '=') {
                k++;
                while (k < n && Character.isWhitespace(t.charAt(k))) {
                    k++;
                }
                StringBuilder v = new StringBuilder();
                char q = k < n ? t.charAt(k) : 0;
                mPos = k;
                if (q == '"' || q == '\'') {
                    mPos++;
                    while (mPos < n && t.charAt(mPos) != q) {
                        valueChar(v);
                    }
                    mPos = Math.min(n, mPos + 1);
                } else {
                    while (mPos < n && !Character.isWhitespace(t.charAt(mPos))
                            && t.charAt(mPos) != '>') {
                        valueChar(v);
                    }
                }
                value = v.toString();
            }
            if (attrs.getIndex(name) < 0) {
                attrs.addAttribute("", name, name, "CDATA", value);
            }
        }
        return selfClosing;
    }

    private void valueChar(StringBuilder v) {
        if (mText.charAt(mPos) == '&') {
            entity(v);
        } else {
            v.append(mText.charAt(mPos++));
        }
    }

    private void startTag(String name, AttributesImpl attrs, boolean selfClosing)
            throws SAXException {
        if (name.equals("html") || name.equals("body")) {
            return; // already open
        }
        if (contains(BLOCK, name)) {
            if (name.equals("li")) {
                int li = lastOpen("li");
                if (li > Math.max(lastOpen("ul"), lastOpen("ol"))) {
                    closeTo(li);
                }
            }
            int p = lastOpen("p");
            if (p >= 0) {
                closeTo(p);
            }
        }
        open(name, attrs);
        if (selfClosing || contains(VOID, name)) {
            closeTo(mOpen.size() - 1);
        } else if (name.equals("script") || name.equals("style")) {
            int end = indexOfIgnoreCase("</" + name, mPos);
            int stop = end < 0 ? mText.length() : end;
            mChars.append(mText, mPos, stop);
            mPos = stop;
            flush();
        }
    }

    private void endTag(String name) throws SAXException {
        if (name.equals("html") || name.equals("body")) {
            return; // closed at the end of input
        }
        int i = lastOpen(name);
        if (i >= 2) {
            closeTo(i);
        } else if (name.equals("br")) {
            // "</br>" is a line break in every browser and in TagSoup.
            open("br", NO_ATTRIBUTES);
            closeTo(mOpen.size() - 1);
        }
    }

    private void open(String name, AttributesImpl attrs) throws SAXException {
        mOpen.add(name);
        mContentHandler.startElement("", name, name, attrs);
    }

    /** Ends the open elements from the innermost down to index {@code index}. */
    private void closeTo(int index) throws SAXException {
        for (int i = mOpen.size() - 1; i >= index; i--) {
            String name = mOpen.remove(i);
            mContentHandler.endElement("", name, name);
        }
    }

    private int lastOpen(String name) {
        return mOpen.lastIndexOf(name);
    }

    private void flush() throws SAXException {
        if (mChars.length() > 0) {
            char[] chars = mChars.toString().toCharArray();
            mChars.setLength(0);
            mContentHandler.characters(chars, 0, chars.length);
        }
    }

    /** Decodes the reference at {@code &} into {@code out}; literal if it is none. */
    private void entity(StringBuilder out) {
        String t = mText;
        int n = t.length();
        int i = mPos + 1;
        if (i < n && t.charAt(i) == '#') {
            int radix = 10;
            i++;
            if (i < n && (t.charAt(i) == 'x' || t.charAt(i) == 'X')) {
                radix = 16;
                i++;
            }
            int s = i;
            while (i < n && Character.digit(t.charAt(i), radix) >= 0 && i - s < 8) {
                i++;
            }
            if (i > s) {
                int cp = Integer.parseInt(t.substring(s, i), radix);
                if (cp == 0 || cp > Character.MAX_CODE_POINT
                        || (cp >= 0xD800 && cp <= 0xDFFF)) {
                    cp = 0xFFFD;
                }
                out.appendCodePoint(cp);
                mPos = i < n && t.charAt(i) == ';' ? i + 1 : i;
                return;
            }
        } else {
            int s = i;
            while (i < n && Character.isLetterOrDigit(t.charAt(i)) && i - s < 10) {
                i++;
            }
            Character c = i > s ? Entities.get(t.substring(s, i)) : null;
            if (c != null) {
                out.append(c.charValue());
                mPos = i < n && t.charAt(i) == ';' ? i + 1 : i;
                return;
            }
        }
        out.append('&');
        mPos++;
    }

    private int indexOfIgnoreCase(String what, int from) {
        for (int i = from; i + what.length() <= mText.length(); i++) {
            if (mText.regionMatches(true, i, what, 0, what.length())) {
                return i;
            }
        }
        return -1;
    }

    private static boolean contains(String[] sorted, String name) {
        return java.util.Arrays.binarySearch(sorted, name) >= 0;
    }

    private static boolean isNameStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isNameChar(char c) {
        return isNameStart(c) || (c >= '0' && c <= '9') || c == '-' || c == '_' || c == ':'
                || c == '.';
    }

    /** The HTML 4 named character entities (ISO 8859-1, symbols, special), loaded on use. */
    private static final class Entities {
        private static final HashMap<String, Character> MAP = new HashMap<>(512);

        static {
            String latin1 = "nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo "
                    + "not shy reg macr deg plusmn sup2 sup3 acute micro para middot cedil "
                    + "sup1 ordm raquo frac14 frac12 frac34 iquest Agrave Aacute Acirc Atilde "
                    + "Auml Aring AElig Ccedil Egrave Eacute Ecirc Euml Igrave Iacute Icirc "
                    + "Iuml ETH Ntilde Ograve Oacute Ocirc Otilde Ouml times Oslash Ugrave "
                    + "Uacute Ucirc Uuml Yacute THORN szlig agrave aacute acirc atilde auml "
                    + "aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml "
                    + "eth ntilde ograve oacute ocirc otilde ouml divide oslash ugrave uacute "
                    + "ucirc uuml yacute thorn yuml";
            int cp = 160;
            for (String name : latin1.split(" ")) {
                MAP.put(name, (char) cp++);
            }
            String[] rest = {
                "quot", "\"", "amp", "&", "apos", "'", "lt", "<", "gt", ">",
                "OElig", "Œ", "oelig", "œ", "Scaron", "Š", "scaron", "š",
                "Yuml", "Ÿ", "fnof", "ƒ", "circ", "ˆ", "tilde", "˜",
                "ensp", " ", "emsp", " ", "thinsp", " ", "zwnj", "‌",
                "zwj", "‍", "lrm", "‎", "rlm", "‏", "ndash", "–",
                "mdash", "—", "lsquo", "‘", "rsquo", "’", "sbquo", "‚",
                "ldquo", "“", "rdquo", "”", "bdquo", "„", "dagger", "†",
                "Dagger", "‡", "bull", "•", "hellip", "…", "permil", "‰",
                "prime", "′", "Prime", "″", "lsaquo", "‹", "rsaquo", "›",
                "oline", "‾", "frasl", "⁄", "euro", "€", "image", "ℑ",
                "weierp", "℘", "real", "ℜ", "trade", "™", "alefsym", "ℵ",
                "larr", "←", "uarr", "↑", "rarr", "→", "darr", "↓",
                "harr", "↔", "crarr", "↵", "lArr", "⇐", "uArr", "⇑",
                "rArr", "⇒", "dArr", "⇓", "hArr", "⇔", "forall", "∀",
                "part", "∂", "exist", "∃", "empty", "∅", "nabla", "∇",
                "isin", "∈", "notin", "∉", "ni", "∋", "prod", "∏",
                "sum", "∑", "minus", "−", "lowast", "∗", "radic", "√",
                "prop", "∝", "infin", "∞", "ang", "∠", "and", "∧",
                "or", "∨", "cap", "∩", "cup", "∪", "int", "∫",
                "there4", "∴", "sim", "∼", "cong", "≅", "asymp", "≈",
                "ne", "≠", "equiv", "≡", "le", "≤", "ge", "≥",
                "sub", "⊂", "sup", "⊃", "nsub", "⊄", "sube", "⊆",
                "supe", "⊇", "oplus", "⊕", "otimes", "⊗", "perp", "⊥",
                "sdot", "⋅", "lceil", "⌈", "rceil", "⌉", "lfloor", "⌊",
                "rfloor", "⌋", "lang", "〈", "rang", "〉", "loz", "◊",
                "spades", "♠", "clubs", "♣", "hearts", "♥", "diams", "♦",
            };
            for (int i = 0; i < rest.length; i += 2) {
                MAP.put(rest[i], rest[i + 1].charAt(0));
            }
            String greek = "Alpha Beta Gamma Delta Epsilon Zeta Eta Theta Iota Kappa Lambda Mu "
                    + "Nu Xi Omicron Pi Rho - Sigma Tau Upsilon Phi Chi Psi Omega";
            cp = 0x391;
            for (String name : greek.split(" ")) {
                if (!name.equals("-")) {
                    MAP.put(name, (char) cp);
                    MAP.put(name.toLowerCase(Locale.ROOT), (char) (cp + 0x20));
                }
                cp++;
            }
            MAP.put("sigmaf", 'ς');
            MAP.put("thetasym", 'ϑ');
            MAP.put("upsih", 'ϒ');
            MAP.put("piv", 'ϖ');
        }

        static Character get(String name) {
            return MAP.get(name);
        }
    }
}
