import android.content.IntentFilter;
import android.net.Uri;
import android.os.PatternMatcher;
import android.util.Xml;

import java.io.StringReader;
import java.io.StringWriter;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;
import org.xmlpull.v1.XmlSerializer;

/** IntentFilter's XML form, as AOSP writes and reads it. */
public class IntentFilterXmlTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static IntentFilter read(String xml) throws Exception {
        XmlPullParserFactory factory = XmlPullParserFactory.newInstance();
        factory.setNamespaceAware(false);
        XmlPullParser p = factory.newPullParser();
        p.setInput(new StringReader(xml));
        p.nextTag();
        IntentFilter f = new IntentFilter();
        f.readFromXml(p);
        return f;
    }

    public static void main(String[] args) throws Exception {
        // A filter as an app keeps it in a string (Facebook's server-sent intent criteria), the
        // parser on its tag: unknown tags are skipped with what they hold.
        IntentFilter f = read("<filter><action name=\"android.intent.action.VIEW\"/>"
                + "<cat name=\"android.intent.category.BROWSABLE\"/>"
                + "<scheme name=\"https\"/><auth host=\"example.org\" port=\"8443\"/>"
                + "<path prefix=\"/a\"/><path sglob=\"/b.*\"/><ssp literal=\"x\"/>"
                + "<staticType name=\"text/plain\"/><type name=\"image/*\"/>"
                + "<unknown><action name=\"nested\"/></unknown></filter>");
        check(f.countActions() == 1 && f.hasAction("android.intent.action.VIEW"), "action");
        check(f.hasCategory("android.intent.category.BROWSABLE"), "category");
        check(f.hasDataScheme("https"), "scheme");
        check(f.getDataAuthority(0).getHost().equals("example.org")
                && f.getDataAuthority(0).getPort() == 8443, "authority");
        check(f.countDataPaths() == 2
                && f.getDataPath(0).getType() == PatternMatcher.PATTERN_PREFIX
                && f.getDataPath(1).getType() == PatternMatcher.PATTERN_SIMPLE_GLOB, "paths");
        check(f.hasDataSchemeSpecificPart("x"), "ssp");
        check(f.hasDataType("text/plain") && f.getDataType(1).equals("image/*"), "types");
        check(f.match("android.intent.action.VIEW", "text/plain", "https",
                Uri.parse("https://example.org:8443/a/1"), null, "t") > 0, "matches");

        // Written inside a tag of its own and read back: the same filter.
        StringWriter out = new StringWriter();
        XmlSerializer s = Xml.newSerializer();
        s.setOutput(out);
        s.startDocument(null, true);
        s.startTag(null, "filter");
        f.writeToXml(s);
        s.endTag(null, "filter");
        s.endDocument();
        IntentFilter back = read(out.toString());
        check(back.countActions() == 1 && back.hasCategory("android.intent.category.BROWSABLE")
                && back.hasDataScheme("https") && back.countDataAuthorities() == 1
                && back.getDataAuthority(0).getPort() == 8443 && back.countDataPaths() == 2
                && back.getDataPath(1).getPath().equals("/b.*")
                && back.hasDataSchemeSpecificPart("x") && back.countDataTypes() == 2
                && back.getDataType(1).equals("image/*"), "round trip: " + out);
        System.out.println("ok intent filter XML");
    }
}
