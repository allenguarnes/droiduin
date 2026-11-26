import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Charset names as Android (ICU) matches them, ignoring case and punctuation: "UTF_8" is UTF-8
 * for every name lookup (as NewPipeExtractor's URLEncoder.encode(query, "UTF_8") expects).
 */
public class CharsetNamesTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) throws Exception {
        for (String name : new String[] {"UTF_8", "utf8", "Utf-8", "UTF.8", "utf_08"}) {
            check(Charset.forName(name) == StandardCharsets.UTF_8, name);
        }
        check(Charset.forName("ISO_8859_1") == StandardCharsets.ISO_8859_1, "ISO_8859_1");
        check(Charset.forName("us_ascii") == StandardCharsets.US_ASCII, "us_ascii");
        check(Charset.forName("windows_1252").name().equals("windows-1252"), "windows_1252");
        check(URLEncoder.encode("a b/é", "UTF_8").equals("a+b%2F%C3%A9"), "URLEncoder");
        check(URLDecoder.decode("%C3%A9", "UTF_8").equals("é"), "URLDecoder");
        check(new String(new byte[] {(byte) 0xc3, (byte) 0xa9}, "UTF_8").equals("é"), "String");
        check("é".getBytes("UTF_8").length == 2, "getBytes");
        InputStreamReader reader = new InputStreamReader(
                new ByteArrayInputStream(new byte[] {(byte) 0xc3, (byte) 0xa9}), "UTF_8");
        check(reader.read() == 'é', "InputStreamReader");
        check(Charset.isSupported("UTF_8") && !Charset.isSupported("UTF_9"), "isSupported");
        System.out.println("ok charset names");
    }
}
