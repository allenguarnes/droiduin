package org.xmlpull.v1;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Locale;

/**
 * XmlSerializer writing to a Writer, byte for byte in the format of Android's serializer:
 * {@code <?xml version='1.0' encoding='utf-8' standalone='yes' ?>}, {@code " />"} for empty
 * elements, attribute values in double quotes (single when the value holds one), {@code &amp;
 * &lt; &gt;} and the quote escaped, tab/CR/LF escaped as {@code &#N;} only inside attributes,
 * non-ASCII as {@code &#N;} unless the output encoding is UTF-*, auto prefixes n0, n1, ...,
 * and "\r\n" plus two spaces per level when indent-output is on (never inside text).
 */
final class WriterXmlSerializer implements XmlSerializer {
    private static final String INDENT = "http://xmlpull.org/v1/doc/features.html#indent-output";

    private Writer mWriter;
    private String mEncoding;
    private boolean mUnicode;
    /** A start tag is open: attributes may follow, '>' not yet written. */
    private boolean mPending;
    private int mDepth;
    private int mAutoPrefix;
    /** Per element: namespace, prefix, name. */
    private final ArrayList<String> mElements = new ArrayList<>();
    /** Prefix/namespace pairs in scope. */
    private final ArrayList<String> mNamespaces = new ArrayList<>();
    /** mNsCounts[d] = pairs declared up to depth d; [depth + 1] includes the next element's. */
    private int[] mNsCounts = new int[8];
    private boolean[] mIndent = new boolean[8];

    @Override
    public void setOutput(OutputStream os, String encoding) throws IOException {
        if (os == null) {
            throw new IllegalArgumentException("os == null");
        }
        setOutput(encoding == null ? new OutputStreamWriter(os) : writer(os, encoding));
        setEncoding(encoding);
    }

    /**
     * A writer in {@code encoding}. Android's charsets (ICU) also know {@code UTF_8}-style names,
     * which androidx uses; the JDK's know them with a hyphen.
     */
    private static Writer writer(OutputStream os, String encoding)
            throws java.io.UnsupportedEncodingException {
        try {
            return new OutputStreamWriter(os, encoding);
        } catch (java.io.UnsupportedEncodingException e) {
            if (encoding.indexOf('_') < 0) {
                throw e;
            }
            return new OutputStreamWriter(os, encoding.replace('_', '-'));
        }
    }

    @Override
    public void setOutput(Writer writer) {
        mWriter = writer instanceof BufferedWriter ? writer : new BufferedWriter(writer, 512);
        mEncoding = null;
        mUnicode = false;
        mPending = false;
        mDepth = 0;
        mAutoPrefix = 0;
        mElements.clear();
        mNamespaces.clear();
        mNamespaces.add("");
        mNamespaces.add("");
        mNamespaces.add("xml");
        mNamespaces.add("http://www.w3.org/XML/1998/namespace");
        mNsCounts[0] = 2;
        mNsCounts[1] = 2;
        mIndent[0] = false;
    }

    private void setEncoding(String encoding) {
        if (encoding != null) {
            mEncoding = encoding;
            mUnicode = encoding.toLowerCase(Locale.US).startsWith("utf");
        }
    }

    @Override
    public void startDocument(String encoding, Boolean standalone) throws IOException {
        mWriter.write("<?xml version='1.0' ");
        setEncoding(encoding);
        if (mEncoding != null) {
            mWriter.write("encoding='" + mEncoding + "' ");
        }
        if (standalone != null) {
            mWriter.write(standalone ? "standalone='yes' " : "standalone='no' ");
        }
        mWriter.write("?>");
    }

    @Override
    public void endDocument() throws IOException {
        while (mDepth > 0 || mPending) {
            int d = getDepth();
            endTag(mElements.get(d * 3 - 3), mElements.get(d * 3 - 1));
        }
        flush();
    }

    @Override
    public void setFeature(String name, boolean state) {
        if (!INDENT.equals(name)) {
            throw new RuntimeException("Unsupported Feature");
        }
        mIndent[mDepth] = state;
    }

    @Override
    public boolean getFeature(String name) {
        return INDENT.equals(name) && mIndent[mDepth];
    }

    @Override
    public void setProperty(String name, Object value) {
        throw new RuntimeException("Unsupported Property:" + value);
    }

    @Override
    public Object getProperty(String name) {
        throw new RuntimeException("Unsupported property");
    }

    @Override
    public void setPrefix(String prefix, String namespace) throws IOException {
        closeStartTag(false);
        declare(prefix == null ? "" : prefix, namespace == null ? "" : namespace);
    }

    private void declare(String prefix, String namespace) {
        if (prefix.equals(findPrefix(namespace, true))) {
            return;
        }
        mNamespaces.add(prefix);
        mNamespaces.add(namespace);
        mNsCounts[mDepth + 1]++;
    }

    /** The innermost prefix bound to the namespace and not shadowed later, or null. */
    private String findPrefix(String namespace, boolean includeDefault) {
        int end = mNsCounts[mDepth + 1] * 2;
        for (int i = end - 2; i >= 0; i -= 2) {
            String prefix = mNamespaces.get(i);
            if (!mNamespaces.get(i + 1).equals(namespace)
                    || (!includeDefault && prefix.isEmpty())) {
                continue;
            }
            boolean shadowed = false;
            for (int j = i + 2; j < end && !shadowed; j += 2) {
                shadowed = mNamespaces.get(j).equals(prefix);
            }
            if (!shadowed) {
                return prefix;
            }
        }
        return null;
    }

    private String prefixFor(String namespace, boolean includeDefault) {
        String prefix = findPrefix(namespace, includeDefault);
        if (prefix != null) {
            return prefix;
        }
        if (namespace.isEmpty()) {
            prefix = "";
        } else {
            do {
                prefix = "n" + mAutoPrefix++;
            } while (mNamespaces.subList(0, mNsCounts[mDepth + 1] * 2).contains(prefix));
        }
        declare(prefix, namespace);
        return prefix;
    }

    @Override
    public String getPrefix(String namespace, boolean generatePrefix) {
        return generatePrefix ? prefixFor(namespace, false) : findPrefix(namespace, false);
    }

    @Override
    public int getDepth() {
        return mPending ? mDepth + 1 : mDepth;
    }

    @Override
    public String getNamespace() {
        int d = getDepth();
        return d == 0 ? null : mElements.get(d * 3 - 3);
    }

    @Override
    public String getName() {
        int d = getDepth();
        return d == 0 ? null : mElements.get(d * 3 - 1);
    }

    @Override
    public XmlSerializer startTag(String namespace, String name) throws IOException {
        closeStartTag(false);
        newLine(mIndent[mDepth]);
        String prefix = namespace == null ? "" : prefixFor(namespace, true);
        if (namespace != null && namespace.isEmpty()) {
            for (int i = mNsCounts[mDepth]; i < mNsCounts[mDepth + 1]; i++) {
                if (mNamespaces.get(i * 2).isEmpty() && !mNamespaces.get(i * 2 + 1).isEmpty()) {
                    throw new IllegalStateException(
                            "Cannot set default namespace for elements in no namespace");
                }
            }
        }
        mElements.subList(mDepth * 3, mElements.size()).clear();
        mElements.add(namespace);
        mElements.add(prefix);
        mElements.add(name);
        mWriter.write('<');
        writeQualified(prefix, name);
        mPending = true;
        return this;
    }

    @Override
    public XmlSerializer attribute(String namespace, String name, String value)
            throws IOException {
        if (!mPending) {
            throw new IllegalStateException("illegal position for attribute");
        }
        if (namespace == null) {
            namespace = "";
        }
        mWriter.write(' ');
        writeQualified(namespace.isEmpty() ? "" : prefixFor(namespace, false), name);
        char quote = value.indexOf('"') == -1 ? '"' : '\'';
        mWriter.write('=');
        mWriter.write(quote);
        writeEscaped(value, quote);
        mWriter.write(quote);
        return this;
    }

    @Override
    public XmlSerializer endTag(String namespace, String name) throws IOException {
        if (!mPending) {
            mDepth--;
        }
        String openNamespace = mElements.get(mDepth * 3);
        if ((namespace == null ? openNamespace != null : !namespace.equals(openNamespace))
                || !mElements.get(mDepth * 3 + 2).equals(name)) {
            throw new IllegalArgumentException(
                    "</{" + namespace + "}" + name + "> does not match start");
        }
        if (mPending) {
            closeStartTag(true);
            mDepth--;
        } else {
            newLine(mIndent[mDepth + 1]);
            mWriter.write("</");
            writeQualified(mElements.get(mDepth * 3 + 1), name);
            mWriter.write('>');
        }
        mNsCounts[mDepth + 1] = mNsCounts[mDepth];
        mNamespaces.subList(mNsCounts[mDepth] * 2, mNamespaces.size()).clear();
        return this;
    }

    @Override
    public XmlSerializer text(String text) throws IOException {
        closeStartTag(false);
        mIndent[mDepth] = false;
        writeEscaped(text, -1);
        return this;
    }

    @Override
    public XmlSerializer text(char[] buf, int start, int len) throws IOException {
        return text(new String(buf, start, len));
    }

    @Override
    public void cdsect(String text) throws IOException {
        closeStartTag(false);
        text = text.replace("]]>", "]]]]><![CDATA[>");
        mWriter.write("<![CDATA[");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isXmlChar(c) || c == '\t' || c == '\n' || c == '\r') {
                mWriter.write(c);
            } else if (isPair(text, i)) {
                mWriter.write("]]>");
                writeSurrogate(c, text.charAt(++i));
                mWriter.write("<![CDATA[");
            } else {
                throw invalid(c);
            }
        }
        mWriter.write("]]>");
    }

    @Override
    public void comment(String text) throws IOException {
        closeStartTag(false);
        mWriter.write("<!--" + text + "-->");
    }

    @Override
    public void docdecl(String text) throws IOException {
        mWriter.write("<!DOCTYPE" + text + ">");
    }

    @Override
    public void entityRef(String name) throws IOException {
        closeStartTag(false);
        mWriter.write("&" + name + ";");
    }

    @Override
    public void ignorableWhitespace(String text) throws IOException {
        text(text);
    }

    @Override
    public void processingInstruction(String text) throws IOException {
        closeStartTag(false);
        mWriter.write("<?" + text + "?>");
    }

    @Override
    public void flush() throws IOException {
        closeStartTag(false);
        mWriter.flush();
    }

    /** Writes the open start tag's namespace declarations and '>' (or " />"). */
    private void closeStartTag(boolean empty) throws IOException {
        if (!mPending) {
            return;
        }
        mPending = false;
        mDepth++;
        if (mDepth + 2 > mNsCounts.length) {
            mNsCounts = java.util.Arrays.copyOf(mNsCounts, mNsCounts.length * 2);
            mIndent = java.util.Arrays.copyOf(mIndent, mIndent.length * 2);
        }
        mIndent[mDepth] = mIndent[mDepth - 1];
        for (int i = mNsCounts[mDepth - 1]; i < mNsCounts[mDepth]; i++) {
            String prefix = mNamespaces.get(i * 2);
            mWriter.write(" xmlns");
            if (!prefix.isEmpty()) {
                mWriter.write(':');
                mWriter.write(prefix);
            } else if (getNamespace().isEmpty() && !mNamespaces.get(i * 2 + 1).isEmpty()) {
                throw new IllegalStateException(
                        "Cannot set default namespace for elements in no namespace");
            }
            mWriter.write("=\"");
            writeEscaped(mNamespaces.get(i * 2 + 1), '"');
            mWriter.write('"');
        }
        mNsCounts[mDepth + 1] = mNsCounts[mDepth];
        mWriter.write(empty ? " />" : ">");
    }

    private void newLine(boolean indent) throws IOException {
        if (indent) {
            mWriter.write("\r\n");
            for (int i = 0; i < mDepth; i++) {
                mWriter.write("  ");
            }
        }
    }

    private void writeQualified(String prefix, String name) throws IOException {
        if (!prefix.isEmpty()) {
            mWriter.write(prefix);
            mWriter.write(':');
        }
        mWriter.write(name);
    }

    /** Escapes markup; quote is the attribute's quote character, or -1 for text. */
    private void writeEscaped(String s, int quote) throws IOException {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\n', '\r', '\t' -> {
                    if (quote == -1) {
                        mWriter.write(c);
                    } else {
                        mWriter.write("&#" + (int) c + ";");
                    }
                }
                case '&' -> mWriter.write("&amp;");
                case '>' -> mWriter.write("&gt;");
                case '<' -> mWriter.write("&lt;");
                default -> {
                    if (c == quote) {
                        mWriter.write(c == '"' ? "&quot;" : "&apos;");
                    } else if (isXmlChar(c)) {
                        if (mUnicode || c < 127) {
                            mWriter.write(c);
                        } else {
                            mWriter.write("&#" + (int) c + ";");
                        }
                    } else if (isPair(s, i)) {
                        writeSurrogate(c, s.charAt(++i));
                    } else {
                        throw invalid(c);
                    }
                }
            }
        }
    }

    private void writeSurrogate(char high, char low) throws IOException {
        if (!Character.isLowSurrogate(low)) {
            throw new IllegalArgumentException("Bad surrogate pair (U+"
                    + Integer.toHexString(high) + " U+" + Integer.toHexString(low) + ")");
        }
        if (mUnicode) {
            mWriter.write(high);
            mWriter.write(low);
        } else {
            mWriter.write("&#" + Character.toCodePoint(high, low) + ";");
        }
    }

    private static boolean isXmlChar(char c) {
        return (c >= 0x20 && c <= 0xd7ff) || (c >= 0xe000 && c <= 0xfffd);
    }

    private static boolean isPair(String s, int i) {
        return Character.isHighSurrogate(s.charAt(i)) && i < s.length() - 1;
    }

    private static IllegalArgumentException invalid(char c) {
        return new IllegalArgumentException(
                "Illegal character (U+" + Integer.toHexString(c) + ")");
    }
}
