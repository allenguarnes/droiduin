package org.xmlpull.v1;

/**
 * An XML pull-parsing error, with the parser position where it happened. Follows the
 * XmlPull API (xmlpull.org, public domain) as shipped in Android's libcore.
 */
public class XmlPullParserException extends java.lang.Exception {
    protected int column = -1;
    protected Throwable detail;
    protected int row = -1;

    public XmlPullParserException(String s) {
        super(s);
    }

    public XmlPullParserException(String msg, org.xmlpull.v1.XmlPullParser parser,
            Throwable chain) {
        super((msg == null ? "" : msg + " ")
                + (parser == null ? "" : "(position:" + parser.getPositionDescription() + ") ")
                + (chain == null ? "" : "caused by: " + chain));
        if (parser != null) {
            this.row = parser.getLineNumber();
            this.column = parser.getColumnNumber();
        }
        this.detail = chain;
        if (chain != null) {
            initCause(chain);
        }
    }

    public int getColumnNumber() {
        return column;
    }

    public Throwable getDetail() {
        return detail;
    }

    public int getLineNumber() {
        return row;
    }
}
