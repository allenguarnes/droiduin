package android.icu.text;

import java.text.ParsePosition;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.TreeSet;

/**
 * ICU's mutable set of code points and strings, as an inversion list (sorted range boundaries:
 * even indices start a range, odd ones end it, exclusive) plus a sorted set of multi-character
 * strings. Patterns ({@code [a-z]}, {@code [^...]}, nested sets with {@code &} and {@code -},
 * {@code {strings}}, escapes, {@code \p{..}}/{@code [:..:]} properties, {@code \N{name}}) are
 * parsed here; properties come from {@link UnicodeProperties} over the JDK's character data.
 * Case closure follows the JDK's case mappings (simple folding approximated as
 * lower(upper(c))).
 */
public class UnicodeSet extends android.icu.text.UnicodeFilter implements java.lang.Comparable<android.icu.text.UnicodeSet>, android.icu.util.Freezable<android.icu.text.UnicodeSet>, java.lang.Iterable<java.lang.String> {
    // Before ALL_CODE_POINTS and EMPTY, which build sets in the static initializer.
    private static final int[] NONE = {};
    public static final int ADD_CASE_MAPPINGS = 4;
    public static final android.icu.text.UnicodeSet ALL_CODE_POINTS =
            new UnicodeSet(0, 0x10FFFF).freeze();
    @Deprecated public static final int CASE = 2;
    public static final int CASE_INSENSITIVE = 2;
    public static final android.icu.text.UnicodeSet EMPTY = new UnicodeSet().freeze();
    public static final int IGNORE_SPACE = 1;
    public static final int MAX_VALUE = 1114111;
    public static final int MIN_VALUE = 0;
    public static final int SIMPLE_CASE_INSENSITIVE = 6;

    static final int OP_UNION = 0, OP_INTERSECT = 1, OP_SUBTRACT = 2, OP_XOR = 3;
    private static final int HIGH = MAX_VALUE + 1;

    /** Range boundaries, exact size. */
    private int[] list = NONE;
    private TreeSet<String> strings = new TreeSet<>();
    /** The pattern this set was built from, until it changes. */
    private String pat;
    private boolean frozen;

    public UnicodeSet() {
    }
    public UnicodeSet(android.icu.text.UnicodeSet p0) {
        set(p0);
    }
    public UnicodeSet(int p0, int p1) {
        add(p0, p1);
    }
    public UnicodeSet(int... p0) {
        if ((p0.length & 1) != 0) {
            throw new IllegalArgumentException("Must have even number of integers");
        }
        int[] l = new int[p0.length];
        int last = -1;
        for (int i = 0; i < p0.length; i += 2) {
            int start = p0[i], end = p0[i + 1];
            if (start <= last || end < start) {
                throw new IllegalArgumentException("Must be monotonically increasing.");
            }
            l[i] = start;
            l[i + 1] = end + 1;
            last = end + 1;
        }
        list = l;
    }
    public UnicodeSet(String p0) {
        applyPattern(p0, null, null, IGNORE_SPACE);
    }
    public UnicodeSet(String p0, boolean p1) {
        applyPattern(p0, null, null, p1 ? IGNORE_SPACE : 0);
    }
    public UnicodeSet(String p0, int p1) {
        applyPattern(p0, null, null, p1);
    }
    public UnicodeSet(String p0, java.text.ParsePosition p1, android.icu.text.SymbolTable p2) {
        applyPattern(p0, p1, p2, IGNORE_SPACE);
    }
    public UnicodeSet(String p0, java.text.ParsePosition p1, android.icu.text.SymbolTable p2, int p3) {
        applyPattern(p0, p1, p2, p3);
    }

    // ---- inversion lists ----

    /** Boolean combination of two inversion lists by a boundary sweep. */
    static int[] combine(int[] a, int alen, int[] b, int blen, int op) {
        int[] out = new int[alen + blen];
        int n = 0, i = 0, j = 0;
        boolean inA = false, inB = false, inOut = false;
        while (i < alen || j < blen) {
            int x = i < alen ? a[i] : Integer.MAX_VALUE;
            int y = j < blen ? b[j] : Integer.MAX_VALUE;
            int v = Math.min(x, y);
            if (x == v) { inA = !inA; i++; }
            if (y == v) { inB = !inB; j++; }
            boolean r = switch (op) {
                case OP_UNION -> inA || inB;
                case OP_INTERSECT -> inA && inB;
                case OP_SUBTRACT -> inA && !inB;
                default -> inA != inB;
            };
            if (r != inOut) {
                out[n++] = v;
                inOut = r;
            }
        }
        return n == out.length ? out : Arrays.copyOf(out, n);
    }

    private void apply(int[] other, int op) {
        checkFrozen();
        int[] r = combine(list, list.length, other, other.length, op);
        if (!Arrays.equals(r, list)) {
            list = r;
            pat = null;
        }
    }

    private static int[] range(int start, int end) {
        if (start < MIN_VALUE || start > MAX_VALUE || end < MIN_VALUE || end > MAX_VALUE) {
            throw new IllegalArgumentException("Invalid code point U+"
                    + Integer.toHexString(start < MIN_VALUE || start > MAX_VALUE ? start : end)
                            .toUpperCase(Locale.ROOT));
        }
        return start <= end ? new int[] {start, end + 1} : NONE;
    }

    private void checkFrozen() {
        if (frozen) {
            throw new UnsupportedOperationException("Attempt to modify frozen object");
        }
    }

    private void stringsChanged() {
        pat = null;
    }

    /** The single code point {@code s} consists of, or -1. */
    private static int singleCodePoint(CharSequence s) {
        int n = s.length();
        if (n == 1) return s.charAt(0);
        if (n == 2) {
            int c = Character.codePointAt(s, 0);
            if (c > 0xFFFF) return c;
        }
        return -1;
    }

    private static int[] codePointsOf(CharSequence s) {
        int[] l = NONE;
        for (int i = 0; i < s.length(); ) {
            int c = Character.codePointAt(s, i);
            l = combine(l, l.length, new int[] {c, c + 1}, 2, OP_UNION);
            i += Character.charCount(c);
        }
        return l;
    }

    // ---- mutation ----

    public StringBuffer _generatePattern(StringBuffer p0, boolean p1) {
        return _generatePattern(p0, p1, true);
    }
    public StringBuffer _generatePattern(StringBuffer p0, boolean p1, boolean p2) {
        StringBuilder sb = new StringBuilder();
        generatePattern(sb, p1, p2);
        return p0.append(sb);
    }
    public android.icu.text.UnicodeSet add(int p0, int p1) {
        apply(range(p0, p1), OP_UNION);
        return this;
    }
    public final android.icu.text.UnicodeSet add(int p0) {
        return add(p0, p0);
    }
    public final android.icu.text.UnicodeSet add(CharSequence p0) {
        int c = singleCodePoint(p0);
        if (c >= 0) return add(c);
        checkFrozen();
        if (strings.add(p0.toString())) stringsChanged();
        return this;
    }
    public android.icu.text.UnicodeSet add(Iterable<?> p0) {
        return addAll(p0);
    }
    public android.icu.text.UnicodeSet addAll(int p0, int p1) {
        return add(p0, p1);
    }
    public final android.icu.text.UnicodeSet addAll(CharSequence p0) {
        apply(codePointsOf(p0), OP_UNION);
        return this;
    }
    public android.icu.text.UnicodeSet addAll(android.icu.text.UnicodeSet p0) {
        apply(p0.list, OP_UNION);
        if (strings.addAll(p0.strings)) stringsChanged();
        return this;
    }
    public android.icu.text.UnicodeSet addAll(Iterable<?> p0) {
        checkFrozen();
        for (Object o : p0) {
            add(o.toString());
        }
        return this;
    }
    public <T extends java.lang.CharSequence> android.icu.text.UnicodeSet addAll(T... p0) {
        checkFrozen();
        for (T s : p0) {
            add(s);
        }
        return this;
    }
    public <T extends java.util.Collection<java.lang.String>> T addAllTo(T p0) {
        for (String s : this) {
            p0.add(s);
        }
        return p0;
    }
    public void addMatchSetTo(android.icu.text.UnicodeSet p0) {
        p0.addAll(this);
    }
    public android.icu.text.UnicodeSet applyIntPropertyValue(int p0, int p1) {
        checkFrozen();
        int[] l = UnicodeProperties.lookup(p0, p1);
        if (l == null) {
            throw new droiduin.NotImplemented("android.icu.text.UnicodeSet#applyIntPropertyValue(int,int) for property " + p0);
        }
        list = l;
        strings.clear();
        pat = null;
        return this;
    }
    public final android.icu.text.UnicodeSet applyPattern(String p0) {
        return applyPattern(p0, null, null, IGNORE_SPACE);
    }
    public android.icu.text.UnicodeSet applyPattern(String p0, boolean p1) {
        return applyPattern(p0, null, null, p1 ? IGNORE_SPACE : 0);
    }
    public android.icu.text.UnicodeSet applyPattern(String p0, int p1) {
        return applyPattern(p0, null, null, p1);
    }
    public android.icu.text.UnicodeSet applyPropertyAlias(String p0, String p1) {
        return applyPropertyAlias(p0, p1, null);
    }
    public android.icu.text.UnicodeSet applyPropertyAlias(String p0, String p1, android.icu.text.SymbolTable p2) {
        checkFrozen();
        int[] l;
        try {
            l = UnicodeProperties.lookup(p0, p1 == null || p1.isEmpty() ? null : p1);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid property alias: " + p0 + "=" + p1);
        }
        list = l;
        strings.clear();
        pat = null;
        return this;
    }
    public int charAt(int p0) {
        if (p0 >= 0) {
            for (int i = 0; i < list.length; i += 2) {
                int n = list[i + 1] - list[i];
                if (p0 < n) return list[i] + p0;
                p0 -= n;
            }
        }
        return -1;
    }
    public android.icu.text.UnicodeSet clear() {
        checkFrozen();
        list = NONE;
        strings.clear();
        pat = null;
        return this;
    }
    public Object clone() {
        return frozen ? this : new UnicodeSet(this);
    }
    public android.icu.text.UnicodeSet cloneAsThawed() {
        return new UnicodeSet(this);
    }
    public android.icu.text.UnicodeSet closeOver(int p0) {
        checkFrozen();
        if ((p0 & (CASE_INSENSITIVE | ADD_CASE_MAPPINGS)) == 0) return this;
        UnicodeSet out = new UnicodeSet(this);
        if ((p0 & CASE_INSENSITIVE) != 0) out.strings.clear();
        boolean fold = (p0 & CASE_INSENSITIVE) != 0;
        boolean simple = p0 == SIMPLE_CASE_INSENSITIVE;
        for (int i = 0; i < list.length; i += 2) {
            for (int c = list[i]; c < list[i + 1]; c++) {
                if (fold) {
                    CaseClosure.addClass(out, c);
                    if (!simple) {
                        String full = CaseClosure.fullFold(new String(Character.toChars(c)));
                        if (full.codePointCount(0, full.length()) > 1) out.strings.add(full);
                    }
                } else {
                    String s = new String(Character.toChars(c));
                    out.add(s.toLowerCase(Locale.ROOT));
                    out.add(s.toUpperCase(Locale.ROOT));
                    out.add(CaseClosure.title(s));
                }
            }
        }
        if (fold) {
            for (String s : strings) {
                String f = simple ? s : CaseClosure.fullFold(s);
                int c = singleCodePoint(f);
                if (c >= 0) CaseClosure.addClass(out, c);
                else out.strings.add(f);
            }
        } else {
            for (String s : strings) {
                out.add(s.toLowerCase(Locale.ROOT));
                out.add(s.toUpperCase(Locale.ROOT));
                out.add(CaseClosure.title(s));
            }
        }
        if (!out.equals(this)) {
            list = out.list;
            strings = out.strings;
            pat = null;
        }
        return this;
    }
    public android.icu.text.UnicodeSet compact() {
        checkFrozen();
        return this;
    }
    public int compareTo(android.icu.text.UnicodeSet p0) {
        return compareTo(p0, ComparisonStyle.LEXICOGRAPHIC);
    }
    public int compareTo(android.icu.text.UnicodeSet p0, android.icu.text.UnicodeSet.ComparisonStyle p1) {
        if (p1 != ComparisonStyle.LEXICOGRAPHIC) {
            int diff = size() - p0.size();
            if (diff != 0) {
                return (diff < 0) == (p1 == ComparisonStyle.SHORTER_FIRST) ? -1 : 1;
            }
        }
        // Element by element (code points, then strings); a prefix sorts first.
        for (int i = 0; ; i++) {
            int a = boundary(list, i), b = boundary(p0.list, i);
            if (a == b) {
                if (a == HIGH) break;
                continue;
            }
            if ((i & 1) == 0) {
                if (a == HIGH) return firstStringVersus(strings, b, -1);
                if (b == HIGH) return -firstStringVersus(p0.strings, a, -1);
                return a < b ? -1 : 1;
            }
            // One range ended first; the other's next element is the smaller end.
            if (a < b) {
                return boundary(list, i + 1) != HIGH ? 1 : firstStringVersus(strings, a, -1);
            }
            return boundary(p0.list, i + 1) != HIGH ? -1 : -firstStringVersus(p0.strings, b, -1);
        }
        return compareIterables(strings, p0.strings);
    }

    private static int boundary(int[] l, int i) {
        return i < l.length ? l[i] : HIGH;
    }

    /** Sign of the first string versus code point {@code c}, or {@code none} without strings. */
    private static int firstStringVersus(TreeSet<String> strings, int c, int none) {
        return strings.isEmpty() ? none
                : Integer.signum(compareStringToCodePoint(strings.first(), c));
    }
    public int compareTo(Iterable<java.lang.String> p0) {
        return compareIterables(this, p0);
    }

    private static int compareStringToCodePoint(String s, int c) {
        int first = s.codePointAt(0);
        if (first != c) return first - c;
        return s.length() > Character.charCount(c) ? 1 : 0;
    }

    private static int compareIterables(Iterable<String> a, Iterable<String> b) {
        Iterator<String> x = a.iterator(), y = b.iterator();
        while (x.hasNext()) {
            if (!y.hasNext()) return 1;
            int r = x.next().compareTo(y.next());
            if (r != 0) return r;
        }
        return y.hasNext() ? -1 : 0;
    }

    public android.icu.text.UnicodeSet complement(int p0, int p1) {
        apply(range(p0, p1), OP_XOR);
        return this;
    }
    public final android.icu.text.UnicodeSet complement(int p0) {
        return complement(p0, p0);
    }
    public android.icu.text.UnicodeSet complement() {
        apply(new int[] {0, HIGH}, OP_XOR);
        return this;
    }
    public final android.icu.text.UnicodeSet complement(CharSequence p0) {
        int c = singleCodePoint(p0);
        if (c >= 0) return complement(c);
        checkFrozen();
        String s = p0.toString();
        if (!strings.remove(s)) strings.add(s);
        stringsChanged();
        return this;
    }
    public final android.icu.text.UnicodeSet complementAll(CharSequence p0) {
        apply(codePointsOf(p0), OP_XOR);
        return this;
    }
    public android.icu.text.UnicodeSet complementAll(android.icu.text.UnicodeSet p0) {
        apply(p0.list, OP_XOR);
        for (String s : p0.strings) {
            if (!strings.remove(s)) strings.add(s);
        }
        if (!p0.strings.isEmpty()) stringsChanged();
        return this;
    }
    public boolean contains(int p0) {
        if (p0 < MIN_VALUE || p0 > MAX_VALUE) {
            throw new IllegalArgumentException("Invalid code point U+"
                    + Integer.toHexString(p0).toUpperCase(Locale.ROOT));
        }
        return (findIndex(p0) & 1) != 0;
    }

    /** Number of boundaries <= c: odd means c is in the set. */
    private int findIndex(int c) {
        int lo = 0, hi = list.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (list[mid] <= c) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    public boolean contains(int p0, int p1) {
        int i = findIndex(p0);
        return (i & 1) != 0 && p1 < list[i];
    }
    public final boolean contains(CharSequence p0) {
        int c = singleCodePoint(p0);
        return c >= 0 ? contains(c) : strings.contains(p0.toString());
    }
    public boolean containsAll(android.icu.text.UnicodeSet p0) {
        return Arrays.equals(combine(p0.list, p0.list.length, list, list.length, OP_SUBTRACT), NONE)
                && strings.containsAll(p0.strings);
    }
    public boolean containsAll(String p0) {
        if (strings.isEmpty()) {
            for (int i = 0; i < p0.length(); ) {
                int c = p0.codePointAt(i);
                if (!contains(c)) return false;
                i += Character.charCount(c);
            }
            return true;
        }
        return span(p0, SpanCondition.CONTAINED) == p0.length();
    }
    public <T extends java.lang.CharSequence> boolean containsAll(Iterable<T> p0) {
        for (T s : p0) {
            if (!contains(s)) return false;
        }
        return true;
    }
    public boolean containsNone(int p0, int p1) {
        int i = findIndex(p0);
        return (i & 1) == 0 && (i == list.length || p1 < list[i]);
    }
    public boolean containsNone(android.icu.text.UnicodeSet p0) {
        if (combine(list, list.length, p0.list, p0.list.length, OP_INTERSECT).length != 0) {
            return false;
        }
        return Collections.disjoint(strings, p0.strings);
    }
    public boolean containsNone(CharSequence p0) {
        return span(p0, SpanCondition.NOT_CONTAINED) == p0.length();
    }
    public <T extends java.lang.CharSequence> boolean containsNone(Iterable<T> p0) {
        for (T s : p0) {
            if (contains(s)) return false;
        }
        return true;
    }
    public final boolean containsSome(int p0, int p1) {
        return !containsNone(p0, p1);
    }
    public final boolean containsSome(android.icu.text.UnicodeSet p0) {
        return !containsNone(p0);
    }
    public final boolean containsSome(CharSequence p0) {
        return !containsNone(p0);
    }
    public final <T extends java.lang.CharSequence> boolean containsSome(Iterable<T> p0) {
        return !containsNone(p0);
    }
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof UnicodeSet)) return false;
        UnicodeSet u = (UnicodeSet) o;
        return Arrays.equals(list, u.list) && strings.equals(u.strings);
    }
    public int hashCode() {
        return Arrays.hashCode(list) * 31 + strings.hashCode();
    }
    public android.icu.text.UnicodeSet freeze() {
        frozen = true;
        return this;
    }
    public static android.icu.text.UnicodeSet from(CharSequence p0) {
        return new UnicodeSet().add(p0);
    }
    public static android.icu.text.UnicodeSet fromAll(CharSequence p0) {
        return new UnicodeSet().addAll(p0);
    }
    public int getRangeCount() {
        return list.length / 2;
    }
    public int getRangeEnd(int p0) {
        return list[p0 * 2 + 1] - 1;
    }
    public int getRangeStart(int p0) {
        return list[p0 * 2];
    }
    public boolean hasStrings() {
        return !strings.isEmpty();
    }
    public int indexOf(int p0) {
        int n = 0;
        for (int i = 0; i < list.length; i += 2) {
            if (p0 < list[i]) return -1;
            if (p0 < list[i + 1]) return n + p0 - list[i];
            n += list[i + 1] - list[i];
        }
        return -1;
    }
    public boolean isEmpty() {
        return list.length == 0 && strings.isEmpty();
    }
    public boolean isFrozen() {
        return frozen;
    }
    public java.util.Iterator<java.lang.String> iterator() {
        return new Iterator<String>() {
            private int range;
            private int next = list.length > 0 ? list[0] : -1;
            private final Iterator<String> rest = strings.iterator();

            @Override
            public boolean hasNext() {
                return next >= 0 || rest.hasNext();
            }

            @Override
            public String next() {
                if (next < 0) return rest.next();
                String s = new String(Character.toChars(next));
                if (++next >= list[range + 1]) {
                    range += 2;
                    next = range < list.length ? list[range] : -1;
                }
                return s;
            }
        };
    }
    public int matches(android.icu.text.Replaceable p0, int[] p1, int p2, boolean p3) {
        int offset = p1[0];
        if (offset == p2) {
            if (contains(UnicodeMatcher.ETHER)) return p3 ? U_PARTIAL_MATCH : U_MATCH;
            return U_MISMATCH;
        }
        boolean forward = offset < p2;
        if (forward) {
            int best = 0;
            for (String s : strings) {
                int n = s.length();
                if (n == 0) continue;
                int i = 0;
                while (i < n && offset + i < p2 && p0.charAt(offset + i) == s.charAt(i)) i++;
                if (i == n && n > best) best = n;
                else if (p3 && offset + i == p2 && i < n && i > 0) return U_PARTIAL_MATCH;
            }
            int c = p0.char32At(offset);
            int len = Character.charCount(c);
            if (contains(c) && len > best) best = len;
            if (best > 0) {
                p1[0] = offset + best;
                return U_MATCH;
            }
            return U_MISMATCH;
        }
        int c = p0.char32At(offset);
        if (contains(c)) {
            p1[0] = offset - 1;
            return U_MATCH;
        }
        return U_MISMATCH;
    }
    public boolean matchesIndexValue(int p0) {
        for (int i = 0; i < list.length; i += 2) {
            int start = list[i], end = list[i + 1] - 1;
            if ((start & ~0xFF) == (end & ~0xFF)) {
                if ((start & 0xFF) <= p0 && p0 <= (end & 0xFF)) return true;
            } else if ((start & 0xFF) <= p0 || p0 <= (end & 0xFF)) {
                return true;
            }
        }
        for (String s : strings) {
            if (!s.isEmpty() && (s.codePointAt(0) & 0xFF) == p0) return true;
        }
        return false;
    }
    public Iterable<android.icu.text.UnicodeSet.EntryRange> ranges() {
        int[] l = list;
        return () -> new Iterator<EntryRange>() {
            private int i;
            private final EntryRange r = new EntryRange();

            @Override
            public boolean hasNext() {
                return i < l.length;
            }

            @Override
            public EntryRange next() {
                if (i >= l.length) throw new NoSuchElementException();
                r.codepoint = l[i];
                r.codepointEnd = l[i + 1] - 1;
                i += 2;
                return r;
            }
        };
    }
    public android.icu.text.UnicodeSet remove(int p0, int p1) {
        apply(range(p0, p1), OP_SUBTRACT);
        return this;
    }
    public final android.icu.text.UnicodeSet remove(int p0) {
        return remove(p0, p0);
    }
    public final android.icu.text.UnicodeSet remove(CharSequence p0) {
        int c = singleCodePoint(p0);
        if (c >= 0) return remove(c);
        checkFrozen();
        if (strings.remove(p0.toString())) stringsChanged();
        return this;
    }
    public final android.icu.text.UnicodeSet removeAll(CharSequence p0) {
        apply(codePointsOf(p0), OP_SUBTRACT);
        return this;
    }
    public android.icu.text.UnicodeSet removeAll(android.icu.text.UnicodeSet p0) {
        apply(p0.list, OP_SUBTRACT);
        if (strings.removeAll(p0.strings)) stringsChanged();
        return this;
    }
    public <T extends java.lang.CharSequence> android.icu.text.UnicodeSet removeAll(Iterable<T> p0) {
        checkFrozen();
        for (T s : p0) {
            remove(s);
        }
        return this;
    }
    public final android.icu.text.UnicodeSet removeAllStrings() {
        checkFrozen();
        if (!strings.isEmpty()) {
            strings.clear();
            stringsChanged();
        }
        return this;
    }
    public android.icu.text.UnicodeSet retain(int p0, int p1) {
        apply(range(p0, p1), OP_INTERSECT);
        if (!strings.isEmpty()) {
            strings.clear();
            stringsChanged();
        }
        return this;
    }
    public final android.icu.text.UnicodeSet retain(int p0) {
        return retain(p0, p0);
    }
    public final android.icu.text.UnicodeSet retain(CharSequence p0) {
        int c = singleCodePoint(p0);
        if (c >= 0) return retain(c);
        checkFrozen();
        String s = p0.toString();
        boolean had = strings.contains(s);
        if (had && list.length == 0 && strings.size() == 1) return this;
        list = NONE;
        strings.clear();
        if (had) strings.add(s);
        pat = null;
        return this;
    }
    public final android.icu.text.UnicodeSet retainAll(CharSequence p0) {
        apply(codePointsOf(p0), OP_INTERSECT);
        if (!strings.isEmpty()) {
            strings.clear();
            stringsChanged();
        }
        return this;
    }
    public android.icu.text.UnicodeSet retainAll(android.icu.text.UnicodeSet p0) {
        apply(p0.list, OP_INTERSECT);
        if (strings.retainAll(p0.strings)) stringsChanged();
        return this;
    }
    public <T extends java.lang.CharSequence> android.icu.text.UnicodeSet retainAll(Iterable<T> p0) {
        checkFrozen();
        UnicodeSet keep = new UnicodeSet();
        for (T s : p0) {
            keep.add(s);
        }
        return retainAll(keep);
    }
    public android.icu.text.UnicodeSet set(int p0, int p1) {
        checkFrozen();
        clear();
        return add(p0, p1);
    }
    public android.icu.text.UnicodeSet set(android.icu.text.UnicodeSet p0) {
        checkFrozen();
        list = p0.list;
        strings = new TreeSet<>(p0.strings);
        pat = p0.pat;
        return this;
    }
    public int size() {
        int n = 0;
        for (int i = 0; i < list.length; i += 2) {
            n += list[i + 1] - list[i];
        }
        return n + strings.size();
    }

    // ---- spans ----

    public int span(CharSequence p0, android.icu.text.UnicodeSet.SpanCondition p1) {
        return span(p0, 0, p1);
    }
    public int span(CharSequence p0, int p1, android.icu.text.UnicodeSet.SpanCondition p2) {
        int end = p0.length();
        int i = Math.max(p1, 0);
        if (i >= end) return end;
        boolean in = p2 != SpanCondition.NOT_CONTAINED;
        if (strings.isEmpty()) {
            while (i < end) {
                int c = Character.codePointAt(p0, i);
                if (contains(c) != in) break;
                i += Character.charCount(c);
            }
            return i;
        }
        if (!in) {
            while (i < end) {
                int c = Character.codePointAt(p0, i);
                if (contains(c) || matchLength(p0, i, true) > 0) return i;
                i += Character.charCount(c);
            }
            return end;
        }
        if (p2 == SpanCondition.SIMPLE) {
            while (i < end) {
                int c = Character.codePointAt(p0, i);
                int n = Math.max(contains(c) ? Character.charCount(c) : 0, matchLength(p0, i, true));
                if (n == 0) break;
                i += n;
            }
            return i;
        }
        // CONTAINED: the furthest position reachable through any sequence of set elements.
        boolean[] reach = new boolean[end - i + 1];
        reach[0] = true;
        int best = i;
        for (int p = i; p < end; p++) {
            if (!reach[p - i]) continue;
            int c = Character.codePointAt(p0, p);
            if (contains(c)) reach[p - i + Character.charCount(c)] = true;
            for (String s : strings) {
                if (!s.isEmpty() && regionMatches(p0, p, s)) reach[p - i + s.length()] = true;
            }
        }
        for (int p = end; p >= i; p--) {
            if (reach[p - i]) {
                best = p;
                break;
            }
        }
        return best;
    }
    public int spanBack(CharSequence p0, android.icu.text.UnicodeSet.SpanCondition p1) {
        return spanBack(p0, p0.length(), p1);
    }
    public int spanBack(CharSequence p0, int p1, android.icu.text.UnicodeSet.SpanCondition p2) {
        int i = Math.min(p1, p0.length());
        if (i <= 0) return 0;
        boolean in = p2 != SpanCondition.NOT_CONTAINED;
        while (i > 0) {
            int c = Character.codePointBefore(p0, i);
            int n = contains(c) ? Character.charCount(c) : 0;
            int s = matchLength(p0, i, false);
            if (!in) {
                if (n > 0 || s > 0) return i;
                i -= Character.charCount(c);
            } else {
                n = Math.max(n, s);
                if (n == 0) return i;
                i -= n;
            }
        }
        return 0;
    }

    /** Length of the longest set string at (forward) or ending at (backward) {@code i}. */
    private int matchLength(CharSequence s, int i, boolean forward) {
        int best = 0;
        for (String t : strings) {
            int n = t.length();
            if (n <= best || n == 0) continue;
            if (forward ? regionMatches(s, i, t) : (i >= n && regionMatches(s, i - n, t))) best = n;
        }
        return best;
    }

    private static boolean regionMatches(CharSequence s, int at, String t) {
        if (at + t.length() > s.length()) return false;
        for (int k = 0; k < t.length(); k++) {
            if (s.charAt(at + k) != t.charAt(k)) return false;
        }
        return true;
    }

    public java.util.Collection<java.lang.String> strings() {
        return Collections.unmodifiableSortedSet(strings);
    }

    // ---- patterns ----

    public String toPattern(boolean p0) {
        if (pat != null) {
            return p0 ? escapePattern(pat) : pat;
        }
        StringBuilder sb = new StringBuilder();
        generatePattern(sb, p0, true);
        return sb.toString();
    }
    public String toString() {
        return toPattern(true);
    }

    private void generatePattern(StringBuilder sb, boolean escape, boolean withStrings) {
        sb.append('[');
        int count = list.length / 2;
        if (count > 1 && list[0] == MIN_VALUE && list[list.length - 1] == HIGH
                && strings.isEmpty()) {
            sb.append('^');
            for (int i = 1; i < list.length - 1; i += 2) {
                appendRange(sb, list[i], list[i + 1] - 1, escape);
            }
        } else {
            for (int i = 0; i < list.length; i += 2) {
                appendRange(sb, list[i], list[i + 1] - 1, escape);
            }
        }
        if (withStrings) {
            for (String s : strings) {
                appendString(sb, s, escape);
            }
        }
        sb.append(']');
    }

    private static void appendRange(StringBuilder sb, int start, int end, boolean escape) {
        appendToPat(sb, start, escape);
        if (start != end) {
            if (start + 1 != end) sb.append('-');
            appendToPat(sb, end, escape);
        }
    }

    private static void appendString(StringBuilder sb, String s, boolean escape) {
        sb.append('{');
        for (int i = 0; i < s.length(); ) {
            int c = s.codePointAt(i);
            appendToPat(sb, c, escape);
            i += Character.charCount(c);
        }
        sb.append('}');
    }

    static void appendToPat(StringBuilder sb, int c, boolean escape) {
        boolean hex = escape ? (c < 0x20 || c > 0x7E)
                : c < 0x20 || (c >= 0x7F && c <= 0x9F) || (c >= 0xD800 && c <= 0xDFFF)
                        || (c >= 0xFDD0 && c <= 0xFDEF) || (c & 0xFFFE) == 0xFFFE;
        if (hex) {
            appendHex(sb, c);
            return;
        }
        switch (c) {
            case '[', ']', '-', '^', '&', '\\', '{', '}', ':', '$' -> sb.append('\\');
            default -> {
                if (UnicodeProperties.isPatternWhiteSpace(c)) sb.append('\\');
            }
        }
        sb.appendCodePoint(c);
    }

    private static void appendHex(StringBuilder sb, int c) {
        String h = Integer.toHexString(c).toUpperCase(Locale.ROOT);
        int width = c > 0xFFFF ? 8 : 4;
        sb.append(c > 0xFFFF ? "\\U" : "\\u");
        for (int k = h.length(); k < width; k++) sb.append('0');
        sb.append(h);
    }

    /** Escapes unprintable characters of a stored pattern, leaving escape sequences alone. */
    private static String escapePattern(String p) {
        StringBuilder sb = new StringBuilder(p.length());
        for (int i = 0; i < p.length(); ) {
            int c = p.codePointAt(i);
            i += Character.charCount(c);
            if (c == '\\' && i < p.length()) {
                int d = p.codePointAt(i);
                i += Character.charCount(d);
                sb.append('\\');
                if (d < 0x20 || d > 0x7E) appendHex(sb.deleteCharAt(sb.length() - 1), d);
                else sb.appendCodePoint(d);
            } else if (c < 0x20 || c > 0x7E) {
                appendHex(sb, c);
            } else {
                sb.appendCodePoint(c);
            }
        }
        return sb.toString();
    }

    private android.icu.text.UnicodeSet applyPattern(String pattern, ParsePosition pos,
            SymbolTable symbols, int options) {
        checkFrozen();
        boolean whole = pos == null;
        if (whole) pos = new ParsePosition(0);
        Parser p = new Parser(pattern, pos.getIndex(), symbols, (options & IGNORE_SPACE) != 0);
        StringBuilder rebuilt = new StringBuilder();
        UnicodeSet r = p.parseSet(rebuilt);
        if (whole) {
            p.skipSpace(true);
            if (p.i != pattern.length()) {
                throw new IllegalArgumentException(
                        "Parse of \"" + pattern + "\" failed at " + p.i);
            }
        }
        pos.setIndex(p.i);
        list = r.list;
        strings = r.strings;
        pat = rebuilt.toString();
        if ((options & (CASE_INSENSITIVE | ADD_CASE_MAPPINGS)) != 0) {
            closeOver(options & (CASE_INSENSITIVE | ADD_CASE_MAPPINGS));
        }
        return this;
    }

    /** Recursive-descent parser for set patterns. */
    private static final class Parser {
        final String p;
        int i;
        final SymbolTable symbols;
        final boolean ignoreSpace;

        Parser(String p, int start, SymbolTable symbols, boolean ignoreSpace) {
            this.p = p;
            this.i = start;
            this.symbols = symbols;
            this.ignoreSpace = ignoreSpace;
        }

        IllegalArgumentException error(String what) {
            return new IllegalArgumentException("Error: " + what + " at \""
                    + p.substring(0, Math.min(i, p.length())) + "|"
                    + p.substring(Math.min(i, p.length())) + "\"");
        }

        void skipSpace(boolean always) {
            if (!ignoreSpace && !always) return;
            while (i < p.length() && UnicodeProperties.isPatternWhiteSpace(p.charAt(i))) i++;
        }

        boolean atSetStart() {
            if (i >= p.length()) return false;
            char c = p.charAt(i);
            if (c == '[') return true;
            if (c == '\\' && i + 1 < p.length()) {
                char d = p.charAt(i + 1);
                return d == 'p' || d == 'P' || d == 'N';
            }
            return false;
        }

        UnicodeSet parseSet(StringBuilder rebuilt) {
            if (p.startsWith("[:", i) || (p.startsWith("\\", i) && i + 1 < p.length()
                    && "pPN".indexOf(p.charAt(i + 1)) >= 0)) {
                return parseProperty(rebuilt);
            }
            if (i >= p.length() || p.charAt(i) != '[') throw error("Missing '['");
            i++;
            StringBuilder rb = new StringBuilder("[");
            skipSpace(false);
            boolean negate = false;
            if (i < p.length() && p.charAt(i) == '^') {
                negate = true;
                rb.append('^');
                i++;
            }
            UnicodeSet result = new UnicodeSet();
            boolean nested = false;
            int pending = -1;
            char op = 0;
            boolean first = true;
            while (true) {
                skipSpace(false);
                if (i >= p.length()) throw error("Missing ']'");
                char c = p.charAt(i);
                if (c == ']' && !first) {
                    i++;
                    break;
                }
                if (atSetStart()) {
                    if (pending >= 0) {
                        result.add(pending);
                        appendToPat(rb, pending, false);
                        pending = -1;
                    }
                    StringBuilder inner = new StringBuilder();
                    UnicodeSet s = parseSet(inner);
                    if (op == '&') result.retainAll(s);
                    else if (op == '-') result.removeAll(s);
                    else result.addAll(s);
                    if (op != 0) rb.append(op);
                    rb.append(inner);
                    op = 0;
                    nested = true;
                    first = false;
                    continue;
                }
                if (op != 0) throw error("Set expected after operator");
                if ((c == '&' || c == '-') && !first) {
                    int save = i;
                    i++;
                    skipSpace(false);
                    if (atSetStart() && (c == '&' || pending < 0 || nested)) {
                        if (pending >= 0) {
                            result.add(pending);
                            appendToPat(rb, pending, false);
                            pending = -1;
                        }
                        op = c;
                        continue;
                    }
                    if (c == '-') {
                        if (i < p.length() && p.charAt(i) == ']') {
                            // Trailing '-' is a literal.
                            if (pending >= 0) {
                                result.add(pending);
                                appendToPat(rb, pending, false);
                            }
                            pending = '-';
                            continue;
                        }
                        if (pending >= 0) {
                            int end = parseChar();
                            if (end < pending) throw error("Invalid range");
                            result.add(pending, end);
                            appendToPat(rb, pending, false);
                            rb.append('-');
                            appendToPat(rb, end, false);
                            pending = -1;
                            continue;
                        }
                    }
                    i = save;
                    if (c == '&') throw error("Set expected after operator");
                }
                first = false;
                if (c == '{') {
                    if (pending >= 0) {
                        result.add(pending);
                        appendToPat(rb, pending, false);
                        pending = -1;
                    }
                    i++;
                    StringBuilder s = new StringBuilder();
                    while (true) {
                        if (i >= p.length()) throw error("Invalid multicharacter string");
                        if (p.charAt(i) == '}') {
                            i++;
                            break;
                        }
                        s.appendCodePoint(parseChar());
                    }
                    result.add(s);
                    appendString(rb, s.toString(), false);
                    continue;
                }
                if (c == '$' && symbols != null && i + 1 < p.length()
                        && Character.isUnicodeIdentifierStart(p.charAt(i + 1))) {
                    int start = ++i;
                    while (i < p.length() && Character.isUnicodeIdentifierPart(p.charAt(i))) i++;
                    String name = p.substring(start, i);
                    char[] value = symbols.lookup(name);
                    if (value == null) throw error("Undefined variable $" + name);
                    String v = new String(value);
                    Parser sub = new Parser(v, 0, symbols, ignoreSpace);
                    if (sub.atSetStart()) {
                        result.addAll(sub.parseSet(new StringBuilder()));
                        rb.append('$').append(name);
                        nested = true;
                    } else {
                        if (pending >= 0) {
                            result.add(pending);
                            appendToPat(rb, pending, false);
                        }
                        pending = v.codePointAt(0);
                    }
                    continue;
                }
                if (c == '$') {
                    int save = i++;
                    skipSpace(false);
                    if (i < p.length() && p.charAt(i) == ']') {
                        if (pending >= 0) {
                            result.add(pending);
                            appendToPat(rb, pending, false);
                            pending = -1;
                        }
                        result.add(UnicodeMatcher.ETHER);
                        rb.append('$');
                        continue;
                    }
                    i = save;
                }
                int ch = parseChar();
                if (pending >= 0) {
                    result.add(pending);
                    appendToPat(rb, pending, false);
                }
                pending = ch;
            }
            if (op != 0) throw error("Set expected after operator");
            if (pending >= 0) {
                result.add(pending);
                appendToPat(rb, pending, false);
            }
            if (negate) {
                result.complement();
            }
            if (nested) {
                rebuilt.append(rb).append(']');
            } else {
                // A flat set is written back in canonical form, as ICU does.
                result.generatePattern(rebuilt, false, true);
            }
            return result;
        }

        /** One literal character or escape at {@code i}. */
        int parseChar() {
            if (i >= p.length()) throw error("Missing ']'");
            int c = p.codePointAt(i);
            if (c != '\\') {
                i += Character.charCount(c);
                return c;
            }
            i++;
            int v = unescape();
            if (Character.isHighSurrogate((char) v) && p.startsWith("\\u", i)) {
                int save = i;
                i++;
                int low = unescape();
                if (Character.isLowSurrogate((char) low)) return Character.toCodePoint((char) v, (char) low);
                i = save;
            }
            return v;
        }

        /** Escape body after a backslash. */
        private int unescape() {
            if (i >= p.length()) throw error("Invalid escape");
            char e = p.charAt(i++);
            switch (e) {
                case 'u': return hex(4, 4);
                case 'U': return hex(8, 8);
                case 'x':
                    if (i < p.length() && p.charAt(i) == '{') {
                        i++;
                        int v = hex(1, 8);
                        if (i >= p.length() || p.charAt(i) != '}') throw error("Invalid escape");
                        i++;
                        return v;
                    }
                    return hex(1, 2);
                case 'a': return 7;
                case 'b': return 8;
                case 'e': return 0x1B;
                case 'f': return 0xC;
                case 'n': return 0xA;
                case 'r': return 0xD;
                case 't': return 9;
                case 'v': return 0xB;
                case 'c':
                    if (i < p.length()) return p.charAt(i++) & 0x1F;
                    throw error("Invalid escape");
                default:
                    if (e >= '0' && e <= '7') {
                        int v = e - '0';
                        for (int k = 0; k < 2 && i < p.length() && p.charAt(i) >= '0'
                                && p.charAt(i) <= '7'; k++) {
                            v = v * 8 + p.charAt(i++) - '0';
                        }
                        return v;
                    }
                    i--;
                    int c = p.codePointAt(i);
                    i += Character.charCount(c);
                    return c;
            }
        }

        private int hex(int min, int max) {
            int v = 0, n = 0;
            while (n < max && i < p.length() && Character.digit(p.charAt(i), 16) >= 0) {
                v = v * 16 + Character.digit(p.charAt(i++), 16);
                n++;
            }
            if (n < min || v > MAX_VALUE) throw error("Invalid escape");
            return v;
        }

        UnicodeSet parseProperty(StringBuilder rebuilt) {
            int start = i;
            boolean negate;
            String body;
            if (p.startsWith("[:", i)) {
                i += 2;
                negate = i < p.length() && p.charAt(i) == '^';
                if (negate) i++;
                int close = p.indexOf(":]", i);
                if (close < 0) throw error("Invalid property pattern");
                body = p.substring(i, close);
                i = close + 2;
            } else {
                char kind = p.charAt(i + 1);
                i += 2;
                if (i >= p.length() || p.charAt(i) != '{') throw error("Invalid property pattern");
                int close = p.indexOf('}', i);
                if (close < 0) throw error("Invalid property pattern");
                body = p.substring(i + 1, close);
                i = close + 1;
                if (kind == 'N') {
                    int c;
                    try {
                        c = Character.codePointOf(body.trim());
                    } catch (IllegalArgumentException e) {
                        throw new IllegalArgumentException("Invalid character name: " + body);
                    }
                    rebuilt.append(p, start, i);
                    return new UnicodeSet(c, c);
                }
                negate = kind == 'P';
            }
            int eq = body.indexOf('=');
            String name = (eq < 0 ? body : body.substring(0, eq)).trim();
            String value = eq < 0 ? null : body.substring(eq + 1).trim();
            if (eq >= 0 && (name.equals("na") || name.equalsIgnoreCase("name"))) {
                int c = Character.codePointOf(value);
                rebuilt.append(p, start, i);
                UnicodeSet s = new UnicodeSet(c, c);
                return negate ? s.complement() : s;
            }
            UnicodeSet s = new UnicodeSet();
            try {
                s.list = UnicodeProperties.lookup(name, value);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Invalid property alias: " + name + "="
                        + (value == null ? "" : value));
            }
            if (negate) s.complement();
            rebuilt.append(p, start, i);
            return s;
        }
    }

    /** Case closure over the JDK's case mappings. */
    private static final class CaseClosure {
        private static volatile HashMap<Integer, int[]> classes;

        static int simpleFold(int c) {
            if (c == 0x130 || c == 0x131) return c;
            return Character.toLowerCase(Character.toUpperCase(c));
        }

        static String fullFold(String s) {
            StringBuilder sb = new StringBuilder(s.length());
            for (int i = 0; i < s.length(); ) {
                int c = s.codePointAt(i);
                i += Character.charCount(c);
                String one = new String(Character.toChars(c));
                String up = one.toUpperCase(Locale.ROOT);
                if (c != 0x130 && c != 0x131 && up.codePointCount(0, up.length()) > 1) {
                    sb.append(up.toLowerCase(Locale.ROOT));
                } else {
                    sb.appendCodePoint(simpleFold(c));
                }
            }
            return sb.toString();
        }

        static String title(String s) {
            if (s.isEmpty()) return s;
            int c = s.codePointAt(0);
            int n = Character.charCount(c);
            return new String(Character.toChars(Character.toTitleCase(c)))
                    + s.substring(n).toLowerCase(Locale.ROOT);
        }

        static void addClass(UnicodeSet out, int c) {
            int[] members = classes().get(simpleFold(c));
            if (members != null) {
                for (int m : members) {
                    out.list = combine(out.list, out.list.length, new int[] {m, m + 1}, 2, OP_UNION);
                }
            }
        }

        private static HashMap<Integer, int[]> classes() {
            HashMap<Integer, int[]> m = classes;
            if (m != null) return m;
            HashMap<Integer, ArrayList<Integer>> build = new HashMap<>();
            for (int c = 0; c <= MAX_VALUE; c++) {
                int f = simpleFold(c);
                if (f != c) {
                    ArrayList<Integer> l = build.computeIfAbsent(f, k -> new ArrayList<>(java.util.List.of(k)));
                    l.add(c);
                }
            }
            m = new HashMap<>();
            for (var e : build.entrySet()) {
                m.put(e.getKey(), e.getValue().stream().mapToInt(Integer::intValue).toArray());
            }
            classes = m;
            return m;
        }
    }

    public enum ComparisonStyle {
        SHORTER_FIRST, LEXICOGRAPHIC, LONGER_FIRST;
    }

    public static class EntryRange {
        public int codepoint;
        public int codepointEnd;
        EntryRange() {
        }
        public String toString() {
            StringBuilder sb = new StringBuilder();
            appendToPat(sb, codepoint, false);
            if (codepointEnd != codepoint) {
                sb.append('-');
                appendToPat(sb, codepointEnd, false);
            }
            return sb.toString();
        }
    }

    public enum SpanCondition {
        NOT_CONTAINED, CONTAINED, SIMPLE, CONDITION_COUNT;
    }
}
