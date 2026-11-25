import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

/**
 * droiduin.runtime's DOM and SAX factories (Android's defaults): a document naming an
 * external DTD by URL (an EPUB's NCX) parses without reading it; internal entities expand.
 */
public class XmlFactoriesTest {
    // Port 9 refuses connections: a parser that fetched the DTD would fail.
    static final String DOC = "<?xml version=\"1.0\"?>\n"
            + "<!DOCTYPE ncx PUBLIC \"-//NISO//DTD ncx 2005-1//EN\" "
            + "\"http://127.0.0.1:9/ncx-2005-1.dtd\" [<!ENTITY who \"Alice\">]>\n"
            + "<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\"><docTitle>&who;</docTitle></ncx>";

    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static ByteArrayInputStream doc() {
        return new ByteArrayInputStream(DOC.getBytes(StandardCharsets.UTF_8));
    }

    public static void main(String[] args) throws Exception {
        org.w3c.dom.Document d = new droiduin.runtime.DocumentBuilderFactory()
                .newDocumentBuilder().parse(doc());
        check(d.getDocumentElement().getTextContent().equals("Alice"), "DOM");

        StringBuilder text = new StringBuilder();
        new droiduin.runtime.SaxParserFactory().newSAXParser().parse(doc(),
                new org.xml.sax.helpers.DefaultHandler() {
                    @Override
                    public void characters(char[] ch, int start, int length) {
                        text.append(ch, start, length);
                    }
                });
        check(text.toString().equals("Alice"), "SAX: " + text);
        System.out.println("ok: XmlFactoriesTest");
    }
}
