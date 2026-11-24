package android.icu.text;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;

/**
 * Joins items into a locale's list ("a, b, and c") from the CLDR list patterns in
 * {@link ListPatterns}: the "2" pattern for two items, otherwise start, middle... and end,
 * with ICU's Spanish (y/e, o/u) and Hebrew (vav before non-Hebrew) contextual forms. Field
 * positions of {@link FormattedList} are not implemented.
 */
public final class ListFormatter {
    private static final String[] STYLE_KEYS = {"2", "start", "middle", "end"};
    private static volatile HashMap<String, String> sTable;

    private final String two, start, middle, end;
    private final String language;
    private final Type type;

    ListFormatter() {
        this(Locale.ROOT, Type.AND, Width.WIDE);
    }

    private ListFormatter(Locale locale, Type type, Width width) {
        String row = lookup(locale);
        int base = (type.ordinal() * 3 + width.ordinal()) * 8;
        two = pattern(row, base);
        start = pattern(row, base + 2);
        middle = pattern(row, base + 4);
        end = pattern(row, base + 6);
        language = locale.getLanguage();
        this.type = type;
    }

    private static String pattern(String row, int at) {
        return ListPatterns.POOL[Integer.parseInt(row, at, at + 2, 36)];
    }

    /**
     * The 72-character index row of the closest locale with data: the exact tag, then the
     * likely-subtags form with its region and script dropped in turn, then (as ICU's resource
     * fallback does) the default locale, then root.
     */
    private static String lookup(Locale locale) {
        String row = lookupLanguage(locale);
        if (row == null && !locale.getLanguage().isEmpty()) {
            Locale def = Locale.getDefault();
            if (!def.getLanguage().equals(locale.getLanguage())) row = lookupLanguage(def);
        }
        return row != null ? row : table().get("und");
    }

    private static String lookupLanguage(Locale locale) {
        HashMap<String, String> table = table();
        String lang = locale.getLanguage();
        if (lang.isEmpty()) return null;
        Locale max = android.icu.util.ULocale.addLikelySubtags(
                android.icu.util.ULocale.forLocale(locale)).toLocale();
        String script = max.getScript(), region = max.getCountry();
        for (String tag : new String[] {
                join(lang, locale.getScript(), locale.getCountry()), join(lang, script, region),
                join(lang, script, ""), join(lang, "", region), lang}) {
            String row = table.get(tag);
            if (row != null) return row;
        }
        return null;
    }

    private static String join(String lang, String script, String region) {
        StringBuilder sb = new StringBuilder(lang.isEmpty() ? "und" : lang);
        if (!script.isEmpty()) sb.append('-').append(script);
        if (!region.isEmpty()) sb.append('-').append(region);
        return sb.toString();
    }

    private static HashMap<String, String> table() {
        HashMap<String, String> t = sTable;
        if (t != null) return t;
        t = new HashMap<>();
        String row = null;
        for (String line : ListPatterns.LOCALES.split("\n")) {
            String[] parts = line.trim().split(" ");
            int first = 0;
            if (!line.startsWith(" ")) {
                row = parts[0];
                first = 1;
            }
            for (int i = first; i < parts.length; i++) {
                t.put(parts[i], row);
            }
        }
        sTable = t;
        return t;
    }

    public String format(java.lang.Object... p0) {
        return format(Arrays.asList(p0));
    }
    public String format(java.util.Collection<?> p0) {
        String[] items = new String[p0.size()];
        int i = 0;
        for (Object o : p0) {
            items[i++] = String.valueOf(o);
        }
        return join(items);
    }

    private String join(String[] items) {
        int n = items.length;
        if (n == 0) return "";
        if (n == 1) return items[0];
        if (n == 2) return apply(contextual(two, items[1]), items[0], items[1]);
        String result = apply(contextual(end, items[n - 1]), items[n - 2], items[n - 1]);
        for (int i = n - 3; i >= 1; i--) {
            result = apply(middle, items[i], result);
        }
        return apply(start, items[0], result);
    }

    private static String apply(String pattern, String a, String b) {
        int i0 = pattern.indexOf("{0}"), i1 = pattern.indexOf("{1}");
        if (i0 < i1) {
            return pattern.substring(0, i0) + a + pattern.substring(i0 + 3, i1) + b
                    + pattern.substring(i1 + 3);
        }
        return pattern.substring(0, i1) + b + pattern.substring(i1 + 3, i0) + a
                + pattern.substring(i0 + 3);
    }

    /** ICU's contextual forms of the conjunction before the last item. */
    private String contextual(String pattern, String next) {
        String lower = next.toLowerCase(Locale.ROOT);
        if (language.equals("es")) {
            if (type != Type.OR && (lower.startsWith("i")
                    || (lower.startsWith("hi") && !lower.matches("hi[ae].*")))) {
                return pattern.replace(" y ", " e ");
            }
            if (type == Type.OR && (lower.startsWith("o") || lower.startsWith("ho")
                    || lower.startsWith("8") || lower.matches("11(\\D.*)?"))) {
                return pattern.replace(" o ", " u ");
            }
        } else if (language.equals("he") || language.equals("iw")) {
            if (!next.isEmpty() && Character.UnicodeBlock.of(next.codePointAt(0))
                    != Character.UnicodeBlock.HEBREW) {
                return pattern.replace("\u05d5{1}", "\u05d5-{1}");
            }
        }
        return pattern;
    }

    public android.icu.text.ListFormatter.FormattedList formatToValue(java.lang.Object... p0) {
        return new FormattedList(format(p0));
    }
    public android.icu.text.ListFormatter.FormattedList formatToValue(java.util.Collection<?> p0) {
        return new FormattedList(format(p0));
    }
    public static android.icu.text.ListFormatter getInstance(android.icu.util.ULocale p0, android.icu.text.ListFormatter.Type p1, android.icu.text.ListFormatter.Width p2) {
        return getInstance(p0.toLocale(), p1, p2);
    }
    public static android.icu.text.ListFormatter getInstance(java.util.Locale p0, android.icu.text.ListFormatter.Type p1, android.icu.text.ListFormatter.Width p2) {
        return new ListFormatter(p0, p1, p2);
    }
    public static android.icu.text.ListFormatter getInstance(android.icu.util.ULocale p0) {
        return getInstance(p0.toLocale());
    }
    public static android.icu.text.ListFormatter getInstance(java.util.Locale p0) {
        return new ListFormatter(p0, Type.AND, Width.WIDE);
    }
    public static android.icu.text.ListFormatter getInstance() {
        return getInstance(Locale.getDefault(Locale.Category.FORMAT));
    }
    public String getPatternForNumItems(int p0) {
        if (p0 <= 0) throw new IllegalArgumentException("count must be > 0");
        String[] items = new String[p0];
        for (int i = 0; i < p0; i++) {
            items[i] = "{" + i + "}";
        }
        return join(items);
    }

    public static final class FormattedList implements android.icu.text.FormattedValue {
        private final String mText;

        FormattedList() {
            this("");
        }
        FormattedList(String text) {
            mText = text;
        }
        public <A extends java.lang.Appendable> A appendTo(A p0) {
            try {
                p0.append(mText);
            } catch (java.io.IOException e) {
                throw new android.icu.util.ICUUncheckedIOException(e);
            }
            return p0;
        }
        public char charAt(int p0) {
            return mText.charAt(p0);
        }
        public int length() {
            return mText.length();
        }
        public boolean nextPosition(android.icu.text.ConstrainedFieldPosition p0) {
            throw new droiduin.NotImplemented("android.icu.text.ListFormatter.FormattedList#nextPosition(android.icu.text.ConstrainedFieldPosition)");
        }
        public CharSequence subSequence(int p0, int p1) {
            return mText.subSequence(p0, p1);
        }
        public java.text.AttributedCharacterIterator toCharacterIterator() {
            throw new droiduin.NotImplemented("android.icu.text.ListFormatter.FormattedList#toCharacterIterator()");
        }
        public String toString() {
            return mText;
        }
    }

    public enum Type {
        AND, OR, UNITS;
    }

    public enum Width {
        WIDE, SHORT, NARROW;
    }
}
