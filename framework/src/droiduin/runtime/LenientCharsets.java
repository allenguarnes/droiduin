package droiduin.runtime;

import java.nio.charset.Charset;
import java.nio.charset.spi.CharsetProvider;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Charset names as Android matches them. Android resolves names it doesn't know itself through
 * ICU, which compares them ignoring case and every character but letters and digits (and a
 * zero leading another digit, ICU's {@code ucnv_compareNames}), so apps pass names such as
 * {@code "UTF_8"} or {@code "ISO_8859_1"} to {@code Charset.forName}, {@code URLEncoder},
 * {@code new String(bytes, name)} and the like. The JDK matches only its exact names and
 * aliases (ignoring case) and throws for these.
 *
 * <p>This provider, registered through {@code META-INF/services} in framework.jar (on the
 * system class path), is the JDK's last resort for every name lookup, after its standard and
 * extended charsets: names the JDK knows never reach it. It maps a name onto the JDK charset
 * whose name or alias is equal under ICU's comparison. It lists no charsets of its own.
 */
public final class LenientCharsets extends CharsetProvider {
    /** JDK charsets by the ICU comparison key of each name and alias, built on first miss. */
    private static final class Index {
        static final Map<String, Charset> BY_KEY = build();

        private static Map<String, Charset> build() {
            Map<String, Charset> byKey = new HashMap<>();
            for (Charset cs : Charset.availableCharsets().values()) {
                byKey.putIfAbsent(key(cs.name()), cs);
                for (String alias : cs.aliases()) {
                    byKey.putIfAbsent(key(alias), cs);
                }
            }
            return byKey;
        }
    }

    @Override
    public Iterator<Charset> charsets() {
        return Collections.emptyIterator();
    }

    @Override
    public Charset charsetForName(String charsetName) {
        return Index.BY_KEY.get(key(charsetName));
    }

    /** ICU's {@code ucnv_io_stripASCIIForCompare}: letters lowercased, digits, nothing else. */
    static String key(String name) {
        StringBuilder key = new StringBuilder(name.length());
        boolean afterDigit = false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z') {
                key.append(Character.toLowerCase(c));
                afterDigit = false;
            } else if (c >= '1' && c <= '9') {
                key.append(c);
                afterDigit = true;
            } else if (c == '0') {
                char next = i + 1 < name.length() ? name.charAt(i + 1) : 0;
                if (afterDigit || next < '0' || next > '9') {
                    key.append(c);
                }
            } else {
                afterDigit = false;
            }
        }
        return key.toString();
    }
}
