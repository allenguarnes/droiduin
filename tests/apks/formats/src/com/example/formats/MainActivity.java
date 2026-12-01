package com.example.formats;

import android.app.Activity;
import android.os.Bundle;
import android.text.format.Formatter;
import android.util.Log;
import android.util.Xml;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.io.StringWriter;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONStringer;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import org.xmlpull.v1.XmlPullParserFactory;
import org.xmlpull.v1.XmlSerializer;
import org.xmlpull.v1.sax2.Driver;

/**
 * Data formats, one log line per area: SAX through XmlPull, org.json, XmlSerializer and
 * Xml.parse, Formatter, DateFormat. Then finishes.
 */
public class MainActivity extends Activity {
    static final String TAG = "Formats";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sax();
        pull();
        json();
        xml();
        formatter();
        dateFormat();
        dateUtils();
        urlQuery();
        base64();
        base64Streams();
        jsonStream();
        attributeSet();
        Log.d(TAG, Icu.compact());
        Log.d(TAG, Icu.numbers());
        Log.d(TAG, Icu.locales());
        Log.d(TAG, Icu.dates());
        Log.d(TAG, Icu.calendars());
        Log.d(TAG, Icu.patterns());
        Log.d(TAG, Icu.breaks());
        Log.d(TAG, Icu.numberFormatter());
        Log.d(TAG, Icu.unicodeSets());
        Log.d(TAG, Icu.lists());
        Log.d(TAG, Icu.alphabeticIndex());
        Log.d(TAG, Icu.symbols());
        Log.d(TAG, TextBits.spans());
        Log.d(TAG, TextBits.classifier(this));
        Log.d(TAG, Regexes.log());
        finish();
    }

    // ---- Xml.asAttributeSet ----

    private void attributeSet() {
        StringBuilder sb = new StringBuilder("attrs");
        String ns = "http://schemas.android.com/apk/res/android";
        try {
            org.xmlpull.v1.XmlPullParser p = Xml.newPullParser();
            p.setInput(new StringReader("<v xmlns:a=\"" + ns + "\" a:text=\"@android:string/ok\""
                    + " id=\"@+id/none_such\" style=\"@android:style/Theme\" a:n=\"0x10\""
                    + " a:neg=\"-12\" a:oct=\"017\" a:color=\"#ff0000\" a:big=\"0xffffffff\""
                    + " a:b=\"true\" a:f=\"1.5\" a:mode=\"two\" a:ref=\"@null\""
                    + " a:theme=\"?android:attr/textColor\" a:num=\"@0x7f010001\" class=\"x.Y\"/>"));
            p.nextTag();
            android.util.AttributeSet a = Xml.asAttributeSet(p);
            sb.append(" count=").append(a.getAttributeCount())
                    .append(" first=").append(a.getAttributeNamespace(0)).append('|')
                    .append(a.getAttributeName(0)).append('=').append(a.getAttributeValue(0))
                    .append(" text=").append(Integer.toHexString(a.getAttributeResourceValue(ns, "text", -1)))
                    .append(" id=").append(a.getIdAttributeResourceValue(7))
                    .append(" style=").append(Integer.toHexString(a.getStyleAttribute()))
                    .append(" n=").append(a.getAttributeIntValue(ns, "n", 0))
                    .append(" neg=").append(a.getAttributeIntValue(ns, "neg", 0))
                    .append(" oct=").append(a.getAttributeIntValue(ns, "oct", 0))
                    .append(" color=").append(Integer.toHexString(a.getAttributeIntValue(ns, "color", 0)))
                    .append(" big=").append(a.getAttributeUnsignedIntValue(ns, "big", 0))
                    .append(" b=").append(a.getAttributeBooleanValue(ns, "b", false))
                    .append(" f=").append(a.getAttributeFloatValue(ns, "f", 0))
                    .append(" mode=").append(a.getAttributeListValue(ns, "mode", new String[] {"one", "two"}, -1))
                    .append(" ref=").append(a.getAttributeResourceValue(ns, "ref", 5))
                    .append(" theme=").append(a.getAttributeResourceValue(ns, "theme", 9))
                    .append(" num=").append(Integer.toHexString(a.getAttributeResourceValue(ns, "num", 0)))
                    .append(" missing=").append(a.getAttributeIntValue(ns, "missing", 42))
                    .append(" class=").append(a.getClassAttribute())
                    .append(" idAttr=").append(a.getIdAttribute())
                    .append(" nameRes=").append(a.getAttributeNameResource(0))
                    .append(" byIndex=").append(a.getAttributeIntValue(3, 0));
            android.content.res.XmlResourceParser res =
                    getResources().getLayout(android.R.layout.simple_list_item_1);
            sb.append(" resSame=").append(Xml.asAttributeSet(res) == res)
                    .append(" enc=").append(Xml.findEncodingByName("utf-8"));
        } catch (Exception e) {
            sb.append(" error=").append(e);
        }
        Log.d(TAG, sb.toString());
    }

    // ---- Base64 ----

    private void base64() {
        byte[] data = {(byte) 0xfb, (byte) 0xff, 0x3e, 0x41};
        StringBuilder sb = new StringBuilder("base64");
        sb.append(" default=").append(android.util.Base64.encodeToString(data, android.util.Base64.DEFAULT).replace("\n", "|"));
        sb.append(" url=").append(android.util.Base64.encodeToString(data,
                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING));
        sb.append(" crlf=").append(android.util.Base64.encodeToString(new byte[60], android.util.Base64.CRLF).length());
        byte[] back = android.util.Base64.decode(" +/8+\nQQ== ", android.util.Base64.DEFAULT);
        sb.append(" skip=").append(android.util.Base64.decode("QQ*=*=", android.util.Base64.DEFAULT).length);
        sb.append(" decode=").append(java.util.Arrays.equals(back, data));
        sb.append(" unpadded=").append(android.util.Base64.decode("-_8-QQ", android.util.Base64.URL_SAFE).length);
        try {
            android.util.Base64.decode("a=bc", android.util.Base64.DEFAULT);
        } catch (IllegalArgumentException e) {
            sb.append(" bad=").append(e.getMessage());
        }
        Log.d(TAG, sb.toString());
    }

    // ---- Base64InputStream/Base64OutputStream ----

    private void base64Streams() {
        StringBuilder sb = new StringBuilder("base64Streams");
        try {
            byte[] data = new byte[100];
            for (int i = 0; i < data.length; i++) data[i] = (byte) (i * 7);
            for (int flags : new int[] {android.util.Base64.DEFAULT,
                    android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING,
                    android.util.Base64.CRLF}) {
                ByteArrayOutputStream enc = new ByteArrayOutputStream();
                android.util.Base64OutputStream out = new android.util.Base64OutputStream(enc, flags);
                out.write(data, 0, 40);
                out.write(data[40]);
                out.write(data, 41, 59);
                out.close();
                String text = enc.toString("US-ASCII");
                android.util.Base64InputStream in = new android.util.Base64InputStream(
                        new ByteArrayInputStream(enc.toByteArray()), flags);
                ByteArrayOutputStream dec = new ByteArrayOutputStream();
                int b = in.read();
                dec.write(b);
                byte[] buf = new byte[13];
                for (int n; (n = in.read(buf)) > 0; ) dec.write(buf, 0, n);
                sb.append(' ').append(text.length()).append('=')
                        .append(text.equals(android.util.Base64.encodeToString(data, flags)))
                        .append(java.util.Arrays.equals(dec.toByteArray(), data));
            }
            // NO_CLOSE leaves the target open.
            final boolean[] closed = {false};
            ByteArrayOutputStream target = new ByteArrayOutputStream() {
                @Override public void close() { closed[0] = true; }
            };
            android.util.Base64OutputStream noClose = new android.util.Base64OutputStream(target,
                    android.util.Base64.NO_CLOSE | android.util.Base64.NO_WRAP);
            noClose.write(new byte[] {1, 2});
            noClose.close();
            sb.append(" noClose=").append(target).append(',').append(closed[0])
                    .append(" mark=").append(new android.util.Base64InputStream(
                    new ByteArrayInputStream(new byte[0]), 0).markSupported());
            try {
                android.util.Base64InputStream bad = new android.util.Base64InputStream(
                        new ByteArrayInputStream("a=bc".getBytes("US-ASCII")), 0);
                while (bad.read() >= 0) { }
            } catch (java.io.IOException e) {
                sb.append(" bad=").append(e.getClass().getSimpleName()).append(':').append(e.getMessage());
            }
        } catch (Exception e) {
            sb.append(" error=").append(e);
        }
        Log.d(TAG, sb.toString());
    }

    // ---- android.util.JsonReader/JsonWriter ----

    private void jsonStream() {
        StringBuilder sb = new StringBuilder("jsonStream");
        try {
            StringWriter w = new StringWriter();
            android.util.JsonWriter jw = new android.util.JsonWriter(w);
            jw.setIndent(" ");
            jw.beginObject();
            jw.name("s").value("a\"b\u2028</");
            jw.name("n").value(9007199254740993L);
            jw.name("d").value(2.5);
            jw.name("b").value(true);
            jw.name("z").nullValue();
            jw.name("a").beginArray().value(1).beginObject().endObject().beginArray().endArray().endArray();
            jw.endObject();
            jw.close();
            sb.append(" out=").append(w.toString().replace("\n", "|"));

            android.util.JsonReader r = new android.util.JsonReader(new StringReader(w.toString()));
            StringBuilder back = new StringBuilder();
            readValue(r, back);
            sb.append(" read=").append(back.toString().replace("\u2028", "<LS>")).append(' ').append(r.peek());
            r.close();

            android.util.JsonReader skip = new android.util.JsonReader(
                    new StringReader("{\"x\":[1,{\"y\":[2]}],\"k\":\"v\"}"));
            skip.beginObject();
            skip.nextName();
            skip.skipValue();
            sb.append(" skip=").append(skip.nextName()).append('=').append(skip.nextString());
            skip.endObject();

            android.util.JsonReader lenient = new android.util.JsonReader(
                    new StringReader("{a:'b'; c=>unq, // c\n d:[1;2,,]} # h\n[]"));
            lenient.setLenient(true);
            StringBuilder lv = new StringBuilder();
            readValue(lenient, lv);
            lenient.beginArray();
            lenient.endArray();
            sb.append(" lenient=").append(lv).append(',').append(lenient.isLenient())
                    .append(" numbers=");
            android.util.JsonReader nums = new android.util.JsonReader(
                    new StringReader("[\"12\", 1e2, -0, 3.0]"));
            nums.beginArray();
            sb.append(nums.nextInt()).append('|').append(nums.nextLong()).append('|')
                    .append(nums.nextDouble()).append('|').append(nums.nextInt());
            nums.endArray();

            for (String bad : new String[] {"{a:1}", "[1,]", "[1 2]", "{\"a\":tru}", ""}) {
                try {
                    android.util.JsonReader e = new android.util.JsonReader(new StringReader(bad));
                    readValue(e, new StringBuilder());
                    sb.append(" ok?");
                } catch (java.io.IOException e) {
                    sb.append(" err=").append(e.getClass().getSimpleName()).append(':').append(e.getMessage());
                }
            }
            android.util.JsonReader frac = new android.util.JsonReader(new StringReader("[1.5]"));
            try {
                frac.nextInt();
            } catch (IllegalStateException e) {
                sb.append(" state=").append(e.getMessage());
            }
            frac.beginArray();
            try {
                frac.nextInt();
            } catch (NumberFormatException e) {
                sb.append(" frac=").append(e.getMessage()).append(',').append(frac.nextDouble());
            }
            try {
                new android.util.JsonWriter(new StringWriter()).value("x");
            } catch (IllegalStateException e) {
                sb.append(" top=").append(e.getMessage());
            }
        } catch (Exception e) {
            sb.append(" error=").append(e);
        }
        Log.d(TAG, sb.toString());
    }

    private static void readValue(android.util.JsonReader r, StringBuilder sb) throws java.io.IOException {
        switch (r.peek()) {
            case BEGIN_OBJECT:
                r.beginObject();
                sb.append('{');
                while (r.hasNext()) {
                    sb.append(r.nextName()).append(':');
                    readValue(r, sb);
                    sb.append(';');
                }
                r.endObject();
                sb.append('}');
                break;
            case BEGIN_ARRAY:
                r.beginArray();
                sb.append('[');
                while (r.hasNext()) {
                    readValue(r, sb);
                    sb.append(';');
                }
                r.endArray();
                sb.append(']');
                break;
            case NUMBER: sb.append('#').append(r.nextString()); break;
            case BOOLEAN: sb.append(r.nextBoolean()); break;
            case NULL: r.nextNull(); sb.append("null"); break;
            default: sb.append('"').append(r.nextString()).append('"');
        }
    }

    // ---- UrlQuerySanitizer ----

    private void urlQuery() {
        android.net.UrlQuerySanitizer q =
                new android.net.UrlQuerySanitizer("http://h/p?a=1+2&b=%3Cb%3E&c=x%20y&a=3#f");
        StringBuilder sb = new StringBuilder("urlQuery");
        sb.append(" a=").append(q.getValue("a")).append(" b=").append(q.getValue("b"))
                .append(" c=").append(q.getValue("c")).append(" d=").append(q.getValue("d"))
                .append(" n=").append(q.getParameterList().size());
        android.net.UrlQuerySanitizer strict = new android.net.UrlQuerySanitizer();
        strict.registerParameter("k", android.net.UrlQuerySanitizer.getUrlLegal());
        strict.parseQuery("k=a%22b&skip=1");
        sb.append(" k=").append(strict.getValue("k")).append(" skip=").append(strict.hasParameter("skip"))
                .append(" unescape=").append(strict.unescape("a%20b+c%zz%41"));
        Log.d(TAG, sb.toString());
    }

    // ---- SAX through XmlPull ----

    private void sax() {
        final StringBuilder events = new StringBuilder();
        try {
            Driver driver = new Driver();
            driver.setContentHandler(new DefaultHandler() {
                @Override
                public void startPrefixMapping(String prefix, String uri) {
                    events.append(" pm(").append(prefix).append('=').append(uri).append(')');
                }

                @Override
                public void endPrefixMapping(String prefix) {
                    events.append(" /pm(").append(prefix).append(')');
                }

                @Override
                public void startElement(String uri, String localName, String qName,
                        Attributes attributes) {
                    events.append(" <").append(uri).append('|').append(qName);
                    for (int i = 0; i < attributes.getLength(); i++) {
                        events.append(' ').append(attributes.getQName(i)).append('=')
                                .append(attributes.getValue(i));
                    }
                    events.append('>');
                }

                @Override
                public void endElement(String uri, String localName, String qName) {
                    events.append(" </").append(qName).append('>');
                }

                @Override
                public void characters(char[] ch, int start, int length) {
                    events.append(" [").append(ch, start, length).append(']');
                }

                @Override
                public void endDocument() {
                    events.append(" end");
                }
            });
            driver.parse(new InputSource(new StringReader("<?xml version=\"1.0\"?>\n"
                    + "<!-- c --><root xmlns:p=\"urn:p\"><p:item n=\"1\">a&amp;<![CDATA[<b>]]>"
                    + "</p:item><item/></root>\n")));
        } catch (Exception e) {
            events.append(' ').append(e);
        }
        // The default factory is namespace-aware, as on Android: handlers get localName.
        final StringBuilder local = new StringBuilder();
        try {
            javax.xml.parsers.SAXParserFactory.newInstance().newSAXParser().parse(
                    new InputSource(new StringReader(
                            "<svg xmlns=\"urn:s\"><p:path xmlns:p=\"urn:p\"/></svg>")),
                    new DefaultHandler() {
                        @Override
                        public void startElement(String uri, String localName, String qName,
                                Attributes attributes) {
                            local.append(' ').append(uri).append('|').append(localName);
                        }
                    });
        } catch (Exception e) {
            local.append(' ').append(e);
        }
        Log.d(TAG, "sax" + events + " factory" + local);
    }

    // ---- XmlPullParser edge cases ----

    private static final String PULL_DOC = "<?xml version='1.0' standalone='yes'?>\r\n"
            + "<!DOCTYPE r [<!ENTITY e \"E\">]>\n"
            + "<r xmlns='urn:d' xmlns:p='urn:p' p:a='1&#x41;' b='x\ny\tz'><!--c--><?pi d?>"
            + "t&e;<![CDATA[<c>]]>&lt;<p:i/><j></j><k> s </k></r>";

    private void pull() {
        StringBuilder sb = new StringBuilder("pull");
        try {
            // nextToken: every token, namespaces off.
            XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
            p.setInput(new StringReader(PULL_DOC));
            sb.append(" tokens=");
            for (int t; (t = p.nextToken()) != XmlPullParser.END_DOCUMENT; ) {
                sb.append(XmlPullParser.TYPES[t], 0, 3);
                if (t == XmlPullParser.START_TAG || t == XmlPullParser.END_TAG
                        || t == XmlPullParser.ENTITY_REF) {
                    sb.append('(').append(p.getName()).append(')');
                } else {
                    sb.append('[').append(p.getText().replace("\n", "|")).append(']');
                }
                if (t == XmlPullParser.START_TAG && p.getName().equals("r")) {
                    sb.append(p.getAttributeCount()).append('@').append(p.getLineNumber())
                            .append(':').append(p.getColumnNumber());
                }
            }
            sb.append(" ver=").append(p.getProperty(
                    "http://xmlpull.org/v1/doc/properties.html#xmldecl-version"));
            // next: merged text, namespaces on.
            p = Xml.newPullParser();
            p.setInput(new StringReader(PULL_DOC));
            sb.append(" next=");
            for (int t; (t = p.next()) != XmlPullParser.END_DOCUMENT; ) {
                if (t == XmlPullParser.START_TAG) {
                    sb.append('<').append(p.getNamespace()).append('|').append(p.getPrefix())
                            .append(':').append(p.getName()).append(" d").append(p.getDepth())
                            .append(" ns").append(p.getNamespaceCount(p.getDepth()))
                            .append(p.isEmptyElementTag() ? " empty" : "");
                    for (int i = 0; i < p.getAttributeCount(); i++) {
                        sb.append(' ').append(p.getAttributeNamespace(i)).append('|')
                                .append(p.getAttributeName(i)).append('=')
                                .append(p.getAttributeValue(i).replace("\t", "\\t"));
                    }
                    sb.append('>');
                    if (p.getName().equals("k")) {
                        sb.append("nextText[").append(p.nextText()).append(']');
                    }
                } else if (t == XmlPullParser.END_TAG) {
                    sb.append("</").append(p.getName()).append('>');
                } else {
                    sb.append('[').append(p.getText()).append(']');
                }
            }
            sb.append(" a=").append(attr(PULL_DOC, "urn:p", "a")).append(',')
                    .append(attr(PULL_DOC, null, "b").replace("\t", "\\t"));
        } catch (Exception e) {
            sb.append(' ').append(e);
        }
        try {
            // Encodings: UTF-16LE with a byte order mark, ISO-8859-1 from the declaration.
            XmlPullParser p = Xml.newPullParser();
            p.setInput(new ByteArrayInputStream("\ufeff<r>\u00e9\u4e2d</r>".getBytes("UTF-16LE")),
                    null);
            p.next();
            sb.append(" enc=").append(p.getInputEncoding()).append(':').append(p.nextText());
            p.setInput(new ByteArrayInputStream(
                    "<?xml version='1.0' encoding='ISO-8859-1'?><r>\u00e9</r>".getBytes("ISO-8859-1")),
                    null);
            p.next();
            sb.append(',').append(p.getInputEncoding()).append(':').append(p.nextText());
            p.setInput(new ByteArrayInputStream("<r>\u00e9</r>".getBytes("UTF-8")), "UTF-8");
            p.nextTag();
            sb.append(',').append(p.getInputEncoding()).append(':').append(p.nextText());
        } catch (Exception e) {
            sb.append(' ').append(e);
        }
        // Errors, then relaxed mode.
        sb.append(" err=").append(error("<r><a></b></r>")).append(',').append(error("<r>&x;</r>"))
                .append(',').append(error("<r a=1/>")).append(',').append(error("<r><p:x/></r>"))
                .append(',').append(error("<r></r>x"));
        try {
            XmlPullParser p = Xml.newPullParser();
            p.setFeature(Xml.FEATURE_RELAXED, true);
            p.setInput(new StringReader("<r a=v>&x; &amp;</r>"));
            p.next();
            sb.append(" relaxed=").append(p.getAttributeValue(null, "a")).append(':')
                    .append(p.nextText());
        } catch (Exception e) {
            sb.append(' ').append(e);
        }
        Log.d(TAG, sb.toString());
    }

    private static String attr(String doc, String ns, String name) throws Exception {
        XmlPullParser p = Xml.newPullParser();
        p.setInput(new StringReader(doc));
        p.nextTag();
        return p.getAttributeValue(ns, name);
    }

    /** Where parsing {@code doc} fails (line:column), or "none". */
    private static String error(String doc) {
        try {
            XmlPullParser p = Xml.newPullParser();
            p.setInput(new StringReader(doc));
            while (p.next() != XmlPullParser.END_DOCUMENT) {
            }
            return "none";
        } catch (XmlPullParserException e) {
            return e.getLineNumber() + ":" + e.getColumnNumber();
        } catch (Exception e) {
            return e.toString();
        }
    }

    // ---- org.json ----

    private void json() {
        StringBuilder sb = new StringBuilder("json");
        try {
            JSONObject o = new JSONObject("{\"a\":1,\"b\":[true,null,2.5,\"x\\\"y\\u00e9\"],"
                    + "\"c\":{\"d\":9007199254740993}}");
            JSONArray b = o.getJSONArray("b");
            sb.append(" a=").append(o.getInt("a")).append(" b=").append(b.length()).append(',')
                    .append(b.getBoolean(0)).append(',').append(b.isNull(1)).append(',')
                    .append(b.getDouble(2)).append(',').append(b.getString(3).equals("x\"y\u00e9"))
                    .append(" long=").append(o.getJSONObject("c").getLong("d"));
            o.put("e", 1.0).put("f", "</t>\n").put("g", Long.MAX_VALUE).put("h", 0.1);
            sb.append(" str=").append(o.toString().replace("\u00e9", "(e)"));
            sb.append(" indent=").append(new JSONObject()
                    .put("k", new JSONArray().put(1).put(new JSONObject())).toString(2)
                    .replace("\n", "|"));
            sb.append(" opt=").append(o.optInt("missing", -1)).append(',').append(o.optString("a"))
                    .append(',').append(o.opt("zz")).append(',').append(o.optDouble("a"));
            try {
                o.getString("missing");
            } catch (JSONException e) {
                sb.append(" err=").append(e.getMessage());
            }
            try {
                o.getInt("f");
            } catch (JSONException e) {
                sb.append(" err2=").append(e.getMessage().replace("\n", "|"));
            }
            try {
                new JSONObject("{bad");
            } catch (JSONException e) {
                sb.append(" err3=").append(e.getMessage().replace('\'', '`'));
            }
            sb.append(" stringer=").append(new JSONStringer().object().key("n").value(3)
                    .key("l").array().value(false).endArray().endObject());
        } catch (JSONException e) {
            sb.append(' ').append(e);
        }
        Log.d(TAG, sb.toString());
    }

    // ---- XmlSerializer, Xml.parse ----

    private void xml() {
        StringBuilder sb = new StringBuilder("xml");
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            XmlSerializer s = Xml.newSerializer();
            s.setOutput(out, "utf-8");
            s.startDocument(null, true);
            s.setFeature("http://xmlpull.org/v1/doc/features.html#indent-output", true);
            s.setPrefix("a", "urn:a");
            s.startTag(null, "map");
            s.attribute("urn:a", "k", "v\"<&\t");
            s.startTag(null, "string").attribute(null, "name", "x").text("a<b&c>\u00e9")
                    .endTag(null, "string");
            s.startTag("urn:b", "e").attribute("urn:b", "q", "1").endTag("urn:b", "e");
            s.comment(" hi ");
            s.cdsect("x]]>y");
            s.endTag(null, "map");
            s.endDocument();
            sb.append(" doc=").append(new String(out.toByteArray(), "UTF-8")
                    .replace("\r\n", "|").replace("\u00e9", "(e)").replace('\'', '`'));
            StringWriter w = new StringWriter();
            s = XmlPullParserFactory.newInstance().newSerializer();
            s.setOutput(w);
            s.startTag(null, "t").text("\u00e9\ud83d\ude00").endTag(null, "t").flush();
            sb.append(" writer=").append(w);
            // androidx's ShortcutInfoCompatSaver names the charset "UTF_8", as Android allows.
            java.io.ByteArrayOutputStream u = new java.io.ByteArrayOutputStream();
            s = Xml.newSerializer();
            s.setOutput(u, "UTF_8");
            s.startTag(null, "u").text("\u00e9").endTag(null, "u").flush();
            sb.append(" utf_8=").append(u.size());
        } catch (Exception e) {
            sb.append(' ').append(e);
        }
        final StringBuilder events = new StringBuilder();
        try {
            Xml.parse("<a x='1'><b>t</b></a>", new DefaultHandler() {
                @Override
                public void startElement(String uri, String localName, String qName,
                        Attributes attributes) {
                    events.append('<').append(localName).append(attributes.getLength());
                }

                @Override
                public void characters(char[] ch, int start, int length) {
                    events.append('[').append(ch, start, length).append(']');
                }

                @Override
                public void endDocument() {
                    events.append(" end");
                }
            });
        } catch (Exception e) {
            events.append(' ').append(e);
        }
        sb.append(" parse=").append(events);
        Log.d(TAG, sb.toString());
    }

    // ---- Formatter ----

    private void formatter() {
        StringBuilder sb = new StringBuilder("formatter");
        for (long size : new long[] {0, 899, 901, 1500, 10_500_000, 123_456_789, -2048}) {
            sb.append(' ').append(Formatter.formatFileSize(this, size)).append('/')
                    .append(Formatter.formatShortFileSize(this, size));
        }
        sb.append(" ip=").append(Formatter.formatIpAddress(0x0100A8C0))
                .append(" null=").append(Formatter.formatFileSize(null, 1).isEmpty());
        Log.d(TAG, sb.toString());
    }

    // ---- android.text.format.DateFormat ----

    private void dateFormat() {
        StringBuilder sb = new StringBuilder("dateFormat");
        java.util.Calendar cal = java.util.Calendar.getInstance(
                java.util.TimeZone.getTimeZone("UTC"), java.util.Locale.US);
        cal.clear();
        cal.set(2024, java.util.Calendar.MARCH, 5, 19, 8, 9); // a Tuesday
        sb.append(" [").append(android.text.format.DateFormat.format("yyyy-MM-dd kk:mm:ss", cal))
                .append("] [").append(android.text.format.DateFormat.format(
                        "EEEE, MMMM d, yy h:mm a 'at' z zzzz", cal))
                .append("] [").append(android.text.format.DateFormat.format(
                        "EEE c MMM LLLLL M K A", cal))
                .append("] spanned=").append(android.text.format.DateFormat.format(
                        new android.text.SpannableString("yy"), cal)
                        instanceof android.text.Spanned)
                .append(" long=").append(android.text.format.DateFormat.format("yyyy",
                        cal.getTimeInMillis()))
                .append(" date=").append(android.text.format.DateFormat.format("yyyy",
                        cal.getTime()));
        String[][] skeletons = {
            {"en-US", "MMMd"}, {"en-US", "hm"}, {"en-US", "Hm"}, {"en-US", "jms"},
            {"en-US", "dMMMMyyyy"}, {"de-DE", "dMMMMyyyy"}, {"en-GB", "yMd"},
            {"en-US", "EEEEMMMMd"}, {"fr-FR", "MMMEd"}, {"en-US", "MMMM d"},
        };
        for (String[] k : skeletons) {
            sb.append(" ").append(k[0]).append(':').append(k[1]).append('=')
                    .append(android.text.format.DateFormat.getBestDateTimePattern(
                            java.util.Locale.forLanguageTag(k[0]), k[1]));
        }
        sb.append(" order=").append(new String(
                android.text.format.DateFormat.getDateFormatOrder(this)))
                .append(" time=").append(((java.text.SimpleDateFormat)
                        android.text.format.DateFormat.getTimeFormat(this)).toPattern())
                .append(" short=").append(((java.text.SimpleDateFormat)
                        android.text.format.DateFormat.getDateFormat(this)).toPattern())
                .append(" medium=").append(((java.text.SimpleDateFormat)
                        android.text.format.DateFormat.getMediumDateFormat(this)).toPattern())
                .append(" long=").append(((java.text.SimpleDateFormat)
                        android.text.format.DateFormat.getLongDateFormat(this)).toPattern());
        Log.d(TAG, sb.toString());
    }

    // ---- android.text.format.DateUtils ----

    private void dateUtils() {
        long t = java.time.Instant.parse("2024-03-05T19:08:09Z").toEpochMilli();
        int utc = android.text.format.DateUtils.FORMAT_UTC;
        int[] flags = {
            android.text.format.DateUtils.FORMAT_SHOW_DATE,
            android.text.format.DateUtils.FORMAT_SHOW_TIME,
            android.text.format.DateUtils.FORMAT_SHOW_DATE
                    | android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY
                    | android.text.format.DateUtils.FORMAT_ABBREV_ALL,
            android.text.format.DateUtils.FORMAT_NUMERIC_DATE,
            android.text.format.DateUtils.FORMAT_SHOW_TIME
                    | android.text.format.DateUtils.FORMAT_24HOUR,
            android.text.format.DateUtils.FORMAT_SHOW_DATE
                    | android.text.format.DateUtils.FORMAT_NO_YEAR,
            android.text.format.DateUtils.FORMAT_NO_MONTH_DAY,
        };
        StringBuilder sb = new StringBuilder("dateUtils");
        for (int f : flags) {
            sb.append(" [").append(android.text.format.DateUtils.formatDateTime(this, t, f | utc))
                    .append(']');
        }
        Log.d(TAG, sb.toString());
    }
}
