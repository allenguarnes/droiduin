package android.icu.text;

import java.lang.Character.UnicodeScript;
import java.text.CollationElementIterator;
import java.text.Collator;
import java.text.ParseException;
import java.text.RuleBasedCollator;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.Locale;

/**
 * The collation {@link AlphabeticIndex} needs, over the JDK's {@link java.text.Collator}: a
 * primary-strength comparator that orders strings first by the script group of their first
 * non-ignorable character, in ICU's root order (Latin, Greek, Cyrillic, ... Hangul, Kana, Han)
 * with the locale's CLDR script reordering (Cyrillic first for ru, Kana after Latin for ja...),
 * and then by the JDK collator, with compatibility decomposition so that index characters such
 * as Korean compatibility jamo compare as their conjoining forms. Characters of no script
 * (digits, punctuation, symbols) form group 0, before every script, as in ICU.
 *
 * <p>It also gives ICU's script boundaries: {@code "\uFDD1"} followed by a group rank sorts
 * before every string of that group (ICU's U+FDD1 script-boundary contractions), and a string
 * ending in U+FFFF sorts after every string that starts with the rest of it (ICU's maximal
 * primary). For Chinese pinyin, {@code "\uFDD0"} and a letter sorts just before the first Han
 * character read with that initial (ICU's U+FDD0 pinyin contractions); the JDK's Chinese
 * collation sorts the GB2312 level-1 characters by pinyin, so the boundaries are their GB2312
 * section starts. Katakana compares as Hiragana, as in CLDR's root.
 */
final class IndexCollator implements Comparator<CharSequence> {
    /** Prefix of a script boundary; the next char is the group rank. */
    private static final char BOUNDARY = '\uFDD1';
    /** Prefix of a pinyin boundary; the next char is the initial letter. */
    static final char PINYIN = '\uFDD0';
    /** First GB2312 level-1 character of each pinyin initial A-Z, '-' for none. */
    private static final String PINYIN_STARTS = "啊芭擦搭蛾发噶哈-击喀垃妈拿哦啪期然撒塌--挖昔压匝";
    private static final char MAX = '\uFFFF';

    /** ICU root order of the script groups; Hiragana and Katakana share one group. */
    private static final UnicodeScript[][] ROOT_ORDER = {
        {UnicodeScript.LATIN}, {UnicodeScript.GREEK}, {UnicodeScript.COPTIC},
        {UnicodeScript.CYRILLIC}, {UnicodeScript.GLAGOLITIC}, {UnicodeScript.GEORGIAN},
        {UnicodeScript.ARMENIAN}, {UnicodeScript.HEBREW}, {UnicodeScript.SAMARITAN},
        {UnicodeScript.ARABIC}, {UnicodeScript.SYRIAC}, {UnicodeScript.THAANA},
        {UnicodeScript.NKO}, {UnicodeScript.TIFINAGH}, {UnicodeScript.ETHIOPIC},
        {UnicodeScript.DEVANAGARI}, {UnicodeScript.BENGALI}, {UnicodeScript.GURMUKHI},
        {UnicodeScript.GUJARATI}, {UnicodeScript.ORIYA}, {UnicodeScript.TAMIL},
        {UnicodeScript.TELUGU}, {UnicodeScript.KANNADA}, {UnicodeScript.MALAYALAM},
        {UnicodeScript.SINHALA}, {UnicodeScript.THAI}, {UnicodeScript.LAO},
        {UnicodeScript.TIBETAN}, {UnicodeScript.MYANMAR}, {UnicodeScript.KHMER},
        {UnicodeScript.MONGOLIAN},
        // Every other script: one group before Hangul.
        {},
        {UnicodeScript.HANGUL}, {UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA},
        {UnicodeScript.BOPOMOFO}, {UnicodeScript.HAN},
    };
    private static final int OTHER_GROUP = 31;

    private final RuleBasedCollator primary;
    private final RuleBasedCollator full;
    /** Rank (1-based) of each script; scripts not listed take the "other" group's rank. */
    private final EnumMap<UnicodeScript, Integer> ranks = new EnumMap<>(UnicodeScript.class);
    private final int otherRank;
    private final boolean shifted;
    private final boolean pinyin;

    /**
     * @param reorder scripts the locale's collation moves to the front, in order
     * @param rules extra JDK collation rules where the JDK's tailoring differs from CLDR's,
     *     or null
     * @param shifted whether spaces and punctuation are ignorable (CLDR alternate=shifted), so
     *     that they do not put a string before every script
     * @param pinyin whether this is a Chinese pinyin collation with pinyin boundaries
     */
    IndexCollator(Locale locale, UnicodeScript[] reorder, String rules, boolean shifted,
            boolean pinyin) {
        RuleBasedCollator base = (RuleBasedCollator) Collator.getInstance(locale);
        String text = base.getRules();
        // The JDK's root leaves Cyrillic unordered (by code point, cases apart): take its
        // Russian order where the locale has none.
        String extra = text.indexOf('\u0430') < 0 ? cyrillic() : "";
        if (rules != null) {
            extra += rules;
        }
        if (!extra.isEmpty()) {
            try {
                base = new RuleBasedCollator(text + extra);
            } catch (ParseException e) {
                throw new IllegalStateException(e);
            }
        }
        base.setDecomposition(Collator.FULL_DECOMPOSITION);
        full = base;
        primary = (RuleBasedCollator) base.clone();
        primary.setStrength(Collator.PRIMARY);

        int rank = 1;
        boolean[] placed = new boolean[ROOT_ORDER.length];
        for (UnicodeScript s : reorder) {
            int group = groupOf(s);
            if (!placed[group]) {
                placed[group] = true;
                rank = assign(group, rank);
            }
        }
        int other = 0;
        for (int group = 0; group < ROOT_ORDER.length; group++) {
            if (!placed[group]) {
                if (group == OTHER_GROUP) {
                    other = rank;
                }
                rank = assign(group, rank);
            }
        }
        otherRank = other;
        this.shifted = shifted;
        this.pinyin = pinyin;
    }

    private static String cyrillic() {
        String root = ((RuleBasedCollator) Collator.getInstance(Locale.ROOT)).getRules();
        String ru = ((RuleBasedCollator) Collator.getInstance(Locale.of("ru"))).getRules();
        return ru.startsWith(root) ? ru.substring(root.length()) : "";
    }

    private int assign(int group, int rank) {
        for (UnicodeScript s : ROOT_ORDER[group]) {
            ranks.put(s, rank);
        }
        return rank + 1;
    }

    private static int groupOf(UnicodeScript script) {
        for (int g = 0; g < ROOT_ORDER.length; g++) {
            for (UnicodeScript s : ROOT_ORDER[g]) {
                if (s == script) {
                    return g;
                }
            }
        }
        return OTHER_GROUP;
    }

    /**
     * ICU's first strings in scripts: the boundary of every script group in order (twice for
     * Hiragana and Katakana, which ICU bounds separately at the same place), then the boundary
     * of unassigned code points, where the overflow starts at the latest.
     */
    String[] scriptBoundaries() {
        int kana = ranks.get(UnicodeScript.HIRAGANA);
        String[] out = new String[ROOT_ORDER.length + 2];
        int n = 0;
        for (int rank = 1; rank <= ROOT_ORDER.length + 1; rank++) {
            out[n++] = boundary(rank);
            if (rank == kana) {
                out[n++] = boundary(rank);
            }
        }
        return out;
    }

    /** The pinyin boundaries: {@link #PINYIN} and each initial letter that has one. */
    static String[] pinyinLabels() {
        String[] out = new String[26];
        int n = 0;
        for (int i = 0; i < 26; i++) {
            if (PINYIN_STARTS.charAt(i) != '-') {
                out[n++] = new String(new char[] {PINYIN, (char) ('A' + i)});
            }
        }
        return Arrays.copyOf(out, n);
    }

    /** The boundary string that sorts before every string of the group with this rank. */
    private static String boundary(int rank) {
        return new String(new char[] {BOUNDARY, (char) rank});
    }

    /** Group rank of a string: 0 for no script, -1 for empty. */
    private int rank(CharSequence s) {
        int n = s.length();
        if (n == 0) {
            return -1;
        }
        if (s.charAt(0) == BOUNDARY && n == 2) {
            return s.charAt(1);
        }
        if (isPinyin(s)) {
            return ranks.get(UnicodeScript.HAN);
        }
        for (int i = 0; i < n; ) {
            int c = Character.codePointAt(s, i);
            i += Character.charCount(c);
            switch (Character.getType(c)) {
                case Character.FORMAT, Character.NON_SPACING_MARK, Character.ENCLOSING_MARK,
                        Character.CONTROL -> {
                    continue;
                }
                case Character.SPACE_SEPARATOR, Character.CONNECTOR_PUNCTUATION,
                        Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
                        Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION,
                        Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION -> {
                    if (shifted) {
                        continue;
                    }
                }
                default -> {}
            }
            UnicodeScript script = UnicodeScript.of(c);
            switch (script) {
                case COMMON, INHERITED -> {
                    return 0;
                }
                case UNKNOWN -> {
                    // Unassigned code points: after Han, as ICU's implicit weights.
                    return ROOT_ORDER.length + 1;
                }
                default -> {
                    Integer r = ranks.get(script);
                    return r != null ? r : otherRank;
                }
            }
        }
        return 0;
    }

    /** Primary-strength comparison. */
    @Override
    public int compare(CharSequence a, CharSequence b) {
        int na = a.length(), nb = b.length();
        if (na > 0 && a.charAt(na - 1) == MAX) {
            return afterPrefix(b, a.subSequence(0, na - 1).toString()) ? -1 : 1;
        }
        if (nb > 0 && b.charAt(nb - 1) == MAX) {
            return afterPrefix(a, b.subSequence(0, nb - 1).toString()) ? 1 : -1;
        }
        int ra = rank(a), rb = rank(b);
        if (ra != rb) {
            return ra < rb ? -1 : 1;
        }
        boolean ba = isBoundary(a), bb = isBoundary(b);
        if (ba || bb) {
            return ba == bb ? 0 : ba ? -1 : 1;
        }
        boolean pa = isPinyin(a), pb = isPinyin(b);
        if (pa || pb) {
            int c = pa && pb ? Character.compare(a.charAt(1), b.charAt(1))
                    : primary.compare(pa ? pinyinStart(a) : a.toString(),
                            pb ? pinyinStart(b) : b.toString());
            return c != 0 || pa == pb ? c : pa ? -1 : 1;
        }
        return primary.compare(foldKana(a), foldKana(b));
    }

    private boolean isPinyin(CharSequence s) {
        return pinyin && s.length() == 2 && s.charAt(0) == PINYIN;
    }

    private static String pinyinStart(CharSequence s) {
        return String.valueOf(PINYIN_STARTS.charAt(s.charAt(1) - 'A'));
    }

    /** s with Katakana as Hiragana, which the JDK's root leaves apart by code point. */
    private static String foldKana(CharSequence s) {
        String str = s.toString();
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            if (c >= '\u30A1' && c <= '\u30F6') {
                char[] out = str.toCharArray();
                for (int j = i; j < out.length; j++) {
                    if (out[j] >= '\u30A1' && out[j] <= '\u30F6') {
                        out[j] -= 0x60;
                    }
                }
                return new String(out);
            }
        }
        return str;
    }

    /** Whether s sorts at or after {@code prefix + U+FFFF}. */
    private boolean afterPrefix(CharSequence s, String prefix) {
        if (compare(s, prefix) <= 0) {
            return false;
        }
        int[] p = primaries(prefix);
        int[] q = primaries(s.toString());
        return !(q.length >= p.length && Arrays.equals(q, 0, p.length, p, 0, p.length));
    }

    private static boolean isBoundary(CharSequence s) {
        return s.length() == 2 && s.charAt(0) == BOUNDARY;
    }

    /** Full-strength comparison, consistent with {@link #compare}: records sort by this. */
    int compareFully(CharSequence a, CharSequence b) {
        int c = compare(a, b);
        return c != 0 ? c : full.compare(a.toString(), b.toString());
    }

    /** The non-zero primary weights of s, as the JDK collation gives them. */
    int[] primaries(String s) {
        CollationElementIterator it = primary.getCollationElementIterator(foldKana(s));
        int[] out = new int[s.length() + 4];
        int n = 0;
        for (int e; (e = it.next()) != CollationElementIterator.NULLORDER; ) {
            int p = CollationElementIterator.primaryOrder(e);
            if (p != 0) {
                if (n == out.length) {
                    out = Arrays.copyOf(out, n * 2);
                }
                out[n++] = p;
            }
        }
        return Arrays.copyOf(out, n);
    }

    /** Whether s has more than one primary weight ("Æ", "Sch"). */
    boolean hasMultiplePrimaries(String s) {
        return primaries(s).length > 1;
    }

    /**
     * Whether s, of several code points, sorts differently from its code points each collated
     * alone (a contraction such as Czech "ch"), as ICU tests by inserting U+034F between them.
     */
    boolean isContraction(String s) {
        int[] whole = primaries(s);
        int[] parts = new int[0];
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            int[] p = primaries(new String(Character.toChars(c)));
            int old = parts.length;
            parts = Arrays.copyOf(parts, old + p.length);
            System.arraycopy(p, 0, parts, old, p.length);
            i += Character.charCount(c);
        }
        return !Arrays.equals(whole, parts);
    }
}
