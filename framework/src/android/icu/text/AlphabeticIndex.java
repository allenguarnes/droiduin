package android.icu.text;

import java.lang.Character.UnicodeScript;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * ICU's index of labeled buckets for a sorted list ("A", "B", ... with "…" for what sorts
 * before, between or after the labels' scripts), as contact and country lists use it. Buckets
 * are built as ICU's {@code AlphabeticIndex} builds them: the locale's index characters,
 * filtered to those that sort distinctly and inside a script, cut down to the maximum label
 * count; an underflow bucket first, an inflow bucket where labels skip scripts, an overflow
 * bucket last; records go to the last bucket whose label sorts at or before them. Ordering is
 * {@link IndexCollator}'s: the JDK's {@link java.text.Collator} for the locale at primary
 * strength, with ICU's script order.
 *
 * <p>Index characters come from AOSP's ICU locale data ({@code ExemplarCharactersIndex} in
 * platform/external/icu icu4c/source/data/locales/*.txt @ android-15.0.0_r36) for the
 * locales whose labels are not A–Z; every other locale gets A–Z, which is ICU's data or
 * derived default for Latin-script locales. Simplified Chinese gets ICU's pinyin buckets for the
 * Han characters the JDK sorts by pinyin (see {@link IndexCollator}). Not modeled: stroke
 * buckets (zh-Hant gets A–Z, with Han in the overflow bucket) and Korean Hanja by reading.
 * {@link #getCollator()} and the {@link RuleBasedCollator} constructor need ICU's collator
 * and stay unimplemented.
 */
public final class AlphabeticIndex<V> implements java.lang.Iterable<android.icu.text.AlphabeticIndex.Bucket<V>> {
    private static final String ELLIPSIS = "\u2026";
    private static final int DEFAULT_MAX_LABEL_COUNT = 99;

    /** The JDK's root has Ø after Z, CLDR's root a letter after O. */
    private static final String ROOT_FIXES = "& O < ø, Ø ";
    /** The JDK's Arabic tailoring sorts the hamza forms of alef before it, CLDR's with it. */
    private static final String AR = "& ا ; أ ; إ ; ئ ; ؤ < آ & ي ; ی";
    /**
     * language, scripts the collation moves first, index characters (AOSP ICU data), extra JDK
     * collation rules where the JDK's tailoring is not CLDR's (locales without a row get
     * {@link #ROOT_FIXES}).
     */
    private static final String[][] LOCALES = {
        {"ar", "ARABIC", "[ا ب ت ث ج ح خ د ذ ر ز س ش ص ض ط ظ ع غ ف ق ك ل م ن ه و ي]", AR},
        {"bg", "CYRILLIC", "[А Б В Г Д Е Ж З И Й К Л М Н О П Р С Т У Ф Х Ц Ч Ш Щ Ю Я]", null},
        {"cs", "", "[A B C Č D E F G H {CH} I J K L M N O P Q R Ř S Š T U V W X Y Z Ž]", ROOT_FIXES},
        {"da", "", "[A B C D E F G H I J K L M N O P Q R S T U V W X Y Z Æ Ø Å]", null},
        {"el", "GREEK", "[Α Β Γ Δ Ε Ζ Η Θ Ι Κ Λ Μ Ν Ξ Ο Π Ρ Σ Τ Υ Φ Χ Ψ Ω]", null},
        {"es", "", "[A B C D E F G H I J K L M N Ñ O P Q R S T U V W X Y Z]", ROOT_FIXES},
        {"fa", "ARABIC",
            "[آ ا ب پ ت ث ج چ ح خ د ذ ر ز ژ س ش ص ض ط ظ ع غ ف ق ک گ ل م ن و ه ی]",
            "& ء < آ < ا ; أ ; إ ; ئ ; ؤ & ب < پ < ت & ج < چ & ز < ژ & ق < ک < ك < گ & ن < و < ه"
            + " < ة < ی ; ي ; ى"},
        {"fi", "", "[A B C D E F G H I J K L M N O P Q R S T U V W X Y Z Å Ä Ö]", "& V < w, W"},
        {"fil", "", "[A B C D E F G H I J K L M N Ñ {Ng} O P Q R S T U V W X Y Z]",
            ROOT_FIXES + "& N < ñ, Ñ < ng, nG, Ng, NG"},
        {"he", "HEBREW", "[א ב ג ד ה ו ז ח ט י כ ל מ נ ס ע פ צ ק ר ש ת]", null},
        {"hi", "DEVANAGARI", "[अ आ इ ई उ ऊ ऋ ए ऐ ओ औ क ख ग घ ङ च छ ज झ ञ ट ठ ड ढ ण त थ द ध न प फ ब"
            + " भ म य र ल व श ष स ह]", null},
        {"hu", "", "[AÁ B C {CS} D {DZ} {DZS} EÉ F G {GY} H IÍ J K L {LY} M N {NY} OÓ ÖŐ P Q R"
            + " S {SZ} T {TY} UÚ ÜŰ V W X Y Z {ZS}]",
            "& D < dz, dZ, Dz, DZ < dzs, dzS, dZs, dZS, Dzs, DzS, DZs, DZS & N < ny, nY, Ny, NY"
            + " & T < ty, tY, Ty, TY & O < ö, Ö ; ő, Ő & U < ü, Ü ; ű, Ű " + ROOT_FIXES},
        {"ja", "LATIN KATAKANA HAN", "[あ か さ た な は ま や ら わ]", null},
        {"ko", "HANGUL HAN", "[ㄱ ㄴ ㄷ ㄹ ㅁ ㅂ ㅅ ㅇ ㅈ ㅊ ㅋ ㅌ ㅍ ㅎ]", null},
        {"nb", "", "[A B C D E F G H I J K L M N O P Q R S T U V W X Y Z Æ Ø Å]", null},
        {"pl", "", "[A B C Ć D E F G H I J K L Ł M N O Ó P Q R S Ś T U V W X Y Z Ź Ż]", ROOT_FIXES},
        {"ro", "", "[A Ă Â B C D E F G H I Î J K L M N O P Q R S Ș T Ț U V W X Y Z]",
            ROOT_FIXES + "& A < ă, Ă < â, Â & S < ș, Ș ; ş, Ş & T < ț, Ț ; ţ, Ţ"},
        {"ru", "CYRILLIC",
            "[А Б В Г Д ЕЁ Ж З И Й К Л М Н О П Р С Т У Ф Х Ц Ч Ш Щ Ы Э Ю Я]", null},
        {"sk", "", "[A Ä B C Č DĎ E F G H {CH} I J K LĽ M N O Ô P Q R S Š TŤ U V W X Y Z Ž]",
            ROOT_FIXES},
        {"sr", "CYRILLIC", "[А Б В Г Д Ђ Е Ж З И Ј К Л Љ М Н Њ О П Р С Т Ћ У Ф Х Ц Ч Џ Ш]",
            null},
        {"sv", "", "[A B C D E F G H I J K L M N O P Q R S T U V W X Y Z Å Ä Ö]", null},
        {"th", "THAI", "[ก ข ฃ ค ฅ ฆ ง จ ฉ ช ซ ฌ ญ ฎ ฏ ฐ ฑ ฒ ณ ด ต ถ ท ธ น บ ป ผ ฝ พ ฟ ภ ม ย ร ฤ ล ฦ"
            + " ว ศ ษ ส ห ฬ อ ฮ]", null},
        {"tr", "", "[A B C Ç D E F G H I İ J K L M N O Ö P Q R S Ş T U Ü V W X Y Z]", ROOT_FIXES},
        {"uk", "CYRILLIC",
            "[А Б В Г Ґ Д Е Є Ж З И І Ї Й К Л М Н О П Р С Т У Ф Х Ц Ч Ш Щ Ю Я]",
            "& Г < ґ, Ґ"},
        {"vi", "", "[A Ă Â B C D Đ E Ê F G H I J K L M N O Ô Ơ P Q R S T U Ư V W X Y Z]", ROOT_FIXES},
        // Simplified Chinese: pinyin labels (IndexCollator) besides A-Z.
        {"zh", "HAN", "[A-Z]", ROOT_FIXES},
    };
    private static final String DEFAULT_LABELS = "[A-Z]";

    private final IndexCollator collator;
    private final String[] scriptBoundaries;
    private final UnicodeSet initialLabels = new UnicodeSet();
    private List<Record<V>> inputList;
    private BucketList<V> buckets;
    private String overflowLabel = ELLIPSIS;
    private String underflowLabel = ELLIPSIS;
    private String inflowLabel = ELLIPSIS;
    private int maxLabelCount = DEFAULT_MAX_LABEL_COUNT;

    public AlphabeticIndex(android.icu.util.ULocale p0) {
        this(p0.toLocale());
    }
    public AlphabeticIndex(java.util.Locale p0) {
        String[] row = row(p0);
        UnicodeScript[] reorder = new UnicodeScript[0];
        String rules = ROOT_FIXES;
        if (row != null) {
            if (!row[1].isEmpty()) {
                String[] names = row[1].split(" ");
                reorder = new UnicodeScript[names.length];
                for (int i = 0; i < names.length; i++) {
                    reorder[i] = UnicodeScript.valueOf(names[i]);
                }
            }
            rules = row[3];
        }
        String lang = row != null ? row[0] : "";
        // The JDK has no Persian tailoring, and its root leaves Arabic letters unordered: Persian
        // starts from its Arabic one. CLDR's Thai collation makes spaces and punctuation
        // ignorable (alternate=shifted).
        collator = new IndexCollator(lang.equals("fa") ? Locale.of("ar") : p0, reorder, rules,
                lang.equals("th"), lang.equals("zh"));
        scriptBoundaries = collator.scriptBoundaries();
        if (lang.equals("zh")) {
            // ICU takes Chinese labels from the collation, before any locale data.
            for (String label : IndexCollator.pinyinLabels()) {
                initialLabels.add(label);
            }
            initialLabels.add('A', 'Z');
        } else {
            addIndexExemplars(p0);
        }
    }
    public AlphabeticIndex(android.icu.text.RuleBasedCollator p0) {
        throw new droiduin.NotImplemented("android.icu.text.AlphabeticIndex#<init>(android.icu.text.RuleBasedCollator)");
    }

    private static String[] row(Locale locale) {
        if (isTraditionalChinese(locale)) {
            return null;
        }
        String lang = switch (locale.getLanguage()) {
            case "iw" -> "he";
            case "no", "nn" -> "nb";
            case "tl" -> "fil";
            default -> locale.getLanguage();
        };
        for (String[] row : LOCALES) {
            if (row[0].equals(lang)) {
                return row;
            }
        }
        return null;
    }

    private static boolean isTraditionalChinese(Locale locale) {
        if (!locale.getLanguage().equals("zh")) {
            return false;
        }
        String script = locale.getScript();
        return script.equals("Hant") || script.isEmpty()
                && switch (locale.getCountry()) {
                    case "TW", "HK", "MO" -> true;
                    default -> false;
                };
    }

    private void addIndexExemplars(Locale locale) {
        String[] row = row(locale);
        initialLabels.addAll(new UnicodeSet(row != null ? row[2] : DEFAULT_LABELS));
    }

    public android.icu.text.AlphabeticIndex<V> addLabels(android.icu.text.UnicodeSet p0) {
        initialLabels.addAll(p0);
        buckets = null;
        return this;
    }
    public android.icu.text.AlphabeticIndex<V> addLabels(android.icu.util.ULocale... p0) {
        for (android.icu.util.ULocale l : p0) {
            addIndexExemplars(l.toLocale());
        }
        buckets = null;
        return this;
    }
    public android.icu.text.AlphabeticIndex<V> addLabels(java.util.Locale... p0) {
        for (Locale l : p0) {
            addIndexExemplars(l);
        }
        buckets = null;
        return this;
    }
    public android.icu.text.AlphabeticIndex<V> addRecord(CharSequence p0, V p1) {
        // ICU rebuilds the buckets rather than inserting into them.
        buckets = null;
        if (inputList == null) {
            inputList = new ArrayList<>();
        }
        inputList.add(new Record<>(p0, p1));
        return this;
    }
    public android.icu.text.AlphabeticIndex.ImmutableIndex<V> buildImmutableIndex() {
        BucketList<V> list;
        if (inputList != null && !inputList.isEmpty()) {
            // A bucket list without records.
            list = createBucketList();
        } else {
            if (buckets == null) {
                buckets = createBucketList();
            }
            list = buckets;
        }
        return new ImmutableIndex<>(list, collator);
    }
    public android.icu.text.AlphabeticIndex<V> clearRecords() {
        if (inputList != null && !inputList.isEmpty()) {
            inputList.clear();
            buckets = null;
        }
        return this;
    }
    public int getBucketCount() {
        initBuckets();
        return buckets.visible.size();
    }
    public int getBucketIndex(CharSequence p0) {
        initBuckets();
        return buckets.getBucketIndex(p0, collator);
    }
    public java.util.List<java.lang.String> getBucketLabels() {
        initBuckets();
        ArrayList<String> out = new ArrayList<>();
        for (Bucket<V> b : buckets.visible) {
            out.add(b.label);
        }
        return out;
    }
    public android.icu.text.RuleBasedCollator getCollator() {
        throw new droiduin.NotImplemented("android.icu.text.AlphabeticIndex#getCollator()");
    }
    public String getInflowLabel() {
        return inflowLabel;
    }
    public int getMaxLabelCount() {
        return maxLabelCount;
    }
    public String getOverflowLabel() {
        return overflowLabel;
    }
    public int getRecordCount() {
        return inputList != null ? inputList.size() : 0;
    }
    public String getUnderflowLabel() {
        return underflowLabel;
    }
    public java.util.Iterator<android.icu.text.AlphabeticIndex.Bucket<V>> iterator() {
        initBuckets();
        return buckets.visible.iterator();
    }
    public android.icu.text.AlphabeticIndex<V> setInflowLabel(String p0) {
        inflowLabel = p0;
        buckets = null;
        return this;
    }
    public android.icu.text.AlphabeticIndex<V> setMaxLabelCount(int p0) {
        maxLabelCount = p0;
        buckets = null;
        return this;
    }
    public android.icu.text.AlphabeticIndex<V> setOverflowLabel(String p0) {
        overflowLabel = p0;
        buckets = null;
        return this;
    }
    public android.icu.text.AlphabeticIndex<V> setUnderflowLabel(String p0) {
        underflowLabel = p0;
        buckets = null;
        return this;
    }

    /** The sorted labels: distinct, inside a script, at most the maximum count (ICU initLabels). */
    private List<String> initLabels() {
        ArrayList<String> labels = new ArrayList<>();
        String firstScriptBoundary = scriptBoundaries[0];
        String overflowBoundary = scriptBoundaries[scriptBoundaries.length - 1];
        for (String item : initialLabels) {
            boolean checkDistinct;
            if (item.codePointCount(0, item.length()) <= 1
                    || item.charAt(0) == IndexCollator.PINYIN) {
                checkDistinct = false;
            } else if (item.charAt(item.length() - 1) == '*'
                    && item.charAt(item.length() - 2) != '*') {
                // One trailing star keeps a label even if it does not sort distinctly.
                item = item.substring(0, item.length() - 1);
                checkDistinct = false;
            } else {
                checkDistinct = true;
            }
            if (collator.compare(item, firstScriptBoundary) < 0) {
                // Ignorable or not in a script.
            } else if (collator.compare(item, overflowBoundary) >= 0) {
                // Would land in the overflow bucket.
            } else if (checkDistinct && !collator.isContraction(item)) {
                // Sorts like its separate characters.
            } else {
                int at = Collections.binarySearch(labels, item, collator);
                if (at < 0) {
                    labels.add(~at, item);
                } else if (isBetterLabel(item, labels.get(at))) {
                    labels.set(at, item);
                }
            }
        }
        // Too many: keep every nth label.
        int size = labels.size() - 1;
        if (size > maxLabelCount) {
            int count = 0;
            int old = -1;
            for (Iterator<String> it = labels.iterator(); it.hasNext(); ) {
                ++count;
                it.next();
                int bump = count * maxLabelCount / size;
                if (bump == old) {
                    it.remove();
                } else {
                    old = bump;
                }
            }
        }
        return labels;
    }

    /** Of two primary-equal labels, the one with fewer NFKD code points, then binary order. */
    private static boolean isBetterLabel(String one, String other) {
        String n1 = Normalizer.normalize(one, Normalizer.Form.NFKD);
        String n2 = Normalizer.normalize(other, Normalizer.Form.NFKD);
        int result = n1.codePointCount(0, n1.length()) - n2.codePointCount(0, n2.length());
        if (result != 0) {
            return result < 0;
        }
        result = compareCodePoints(n1, n2);
        if (result != 0) {
            return result < 0;
        }
        return compareCodePoints(one, other) < 0;
    }

    private static int compareCodePoints(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            int ca = a.codePointAt(i), cb = b.codePointAt(j);
            if (ca != cb) {
                return Integer.compare(ca, cb);
            }
            i += Character.charCount(ca);
            j += Character.charCount(cb);
        }
        return Integer.compare(a.length() - i, b.length() - j);
    }

    /** ICU createBucketList: underflow, labels with inflows between scripts, overflow. */
    private BucketList<V> createBucketList() {
        List<String> labels = initLabels();
        boolean hasInvisibleBuckets = false;
        // Latin A-Z and pinyin A-Z buckets, for the pinyin redirects.
        @SuppressWarnings("unchecked")
        Bucket<V>[] asciiBuckets = new Bucket[26];
        @SuppressWarnings("unchecked")
        Bucket<V>[] pinyinBuckets = new Bucket[26];
        boolean hasPinyin = false;
        ArrayList<Bucket<V>> all = new ArrayList<>();
        all.add(new Bucket<>(underflowLabel, "", Bucket.LabelType.UNDERFLOW));

        int scriptIndex = -1;
        String scriptUpperBoundary = "";
        for (String current : labels) {
            if (collator.compare(current, scriptUpperBoundary) >= 0) {
                // Crossed into a new script.
                String inflowBoundary = scriptUpperBoundary;
                boolean skippedScript = false;
                for (;;) {
                    scriptUpperBoundary = scriptBoundaries[++scriptIndex];
                    if (collator.compare(current, scriptUpperBoundary) < 0) {
                        break;
                    }
                    skippedScript = true;
                }
                if (skippedScript && all.size() > 1) {
                    all.add(new Bucket<>(inflowLabel, inflowBoundary, Bucket.LabelType.INFLOW));
                }
            }
            boolean isPinyin = current.charAt(0) == IndexCollator.PINYIN;
            Bucket<V> bucket = new Bucket<>(isPinyin ? current.substring(1) : current, current,
                    Bucket.LabelType.NORMAL);
            all.add(bucket);
            char c = current.charAt(current.length() - 1);
            if (current.length() == (isPinyin ? 2 : 1) && 'A' <= c && c <= 'Z') {
                if (isPinyin) {
                    pinyinBuckets[c - 'A'] = bucket;
                    hasPinyin = true;
                } else {
                    asciiBuckets[c - 'A'] = bucket;
                }
            }
            if (!isPinyin && collator.hasMultiplePrimaries(current)
                    && !current.endsWith("\uFFFF")) {
                // "Æ" or "Sch": strings after the expansion go back to the last
                // single-character bucket ("Sch\uFFFF" -> "S").
                for (int i = all.size() - 2; ; --i) {
                    Bucket<V> single = all.get(i);
                    if (single.labelType != Bucket.LabelType.NORMAL) {
                        break;
                    }
                    if (single.displayBucket == null
                            && !collator.hasMultiplePrimaries(single.lowerBoundary)) {
                        bucket = new Bucket<>("", current + "\uFFFF", Bucket.LabelType.NORMAL);
                        bucket.displayBucket = single;
                        all.add(bucket);
                        hasInvisibleBuckets = true;
                        break;
                    }
                }
            }
        }
        if (all.size() == 1) {
            // No real labels: only the underflow bucket.
            return new BucketList<>(all, all);
        }
        all.add(new Bucket<>(overflowLabel, scriptUpperBoundary, Bucket.LabelType.OVERFLOW));
        if (hasPinyin) {
            // Han strings of each pinyin initial go to the Latin letter's bucket.
            Bucket<V> ascii = null;
            for (int i = 0; i < 26; i++) {
                if (asciiBuckets[i] != null) {
                    ascii = asciiBuckets[i];
                }
                if (pinyinBuckets[i] != null && ascii != null) {
                    pinyinBuckets[i].displayBucket = ascii;
                    hasInvisibleBuckets = true;
                }
            }
        }
        if (!hasInvisibleBuckets) {
            return new BucketList<>(all, all);
        }
        // Merge an inflow bucket into a following non-normal one (backwards: into overflow).
        int i = all.size() - 1;
        Bucket<V> next = all.get(i);
        while (--i > 0) {
            Bucket<V> bucket = all.get(i);
            if (bucket.displayBucket != null) {
                continue;
            }
            if (bucket.labelType == Bucket.LabelType.INFLOW
                    && next.labelType != Bucket.LabelType.NORMAL) {
                bucket.displayBucket = next;
                continue;
            }
            next = bucket;
        }
        ArrayList<Bucket<V>> visible = new ArrayList<>();
        for (Bucket<V> bucket : all) {
            if (bucket.displayBucket == null) {
                visible.add(bucket);
            }
        }
        return new BucketList<>(all, visible);
    }

    /** Builds the buckets and puts the records, sorted, into them. */
    private void initBuckets() {
        if (buckets != null) {
            return;
        }
        buckets = createBucketList();
        if (inputList == null || inputList.isEmpty()) {
            return;
        }
        inputList.sort((a, b) -> collator.compareFully(a.name, b.name));
        Iterator<Bucket<V>> it = buckets.all.iterator();
        Bucket<V> current = it.next();
        Bucket<V> next;
        String upperBoundary;
        if (it.hasNext()) {
            next = it.next();
            upperBoundary = next.lowerBoundary;
        } else {
            next = null;
            upperBoundary = null;
        }
        for (Record<V> r : inputList) {
            while (upperBoundary != null && collator.compare(r.name, upperBoundary) >= 0) {
                current = next;
                if (it.hasNext()) {
                    next = it.next();
                    upperBoundary = next.lowerBoundary;
                } else {
                    upperBoundary = null;
                }
            }
            Bucket<V> bucket = current.displayBucket != null ? current.displayBucket : current;
            if (bucket.records == null) {
                bucket.records = new ArrayList<>();
            }
            bucket.records.add(r);
        }
    }

    /** All buckets (with invisible redirects) and the visible ones, numbered. */
    private static final class BucketList<V> {
        final List<Bucket<V>> all;
        final List<Bucket<V>> visible;

        BucketList(ArrayList<Bucket<V>> all, ArrayList<Bucket<V>> visible) {
            this.all = all;
            this.visible = Collections.unmodifiableList(visible);
            int index = 0;
            for (Bucket<V> b : visible) {
                b.displayIndex = index++;
            }
        }

        int getBucketIndex(CharSequence name, IndexCollator collator) {
            int start = 0;
            int limit = all.size();
            while (start + 1 < limit) {
                int i = (start + limit) / 2;
                if (collator.compare(name, all.get(i).lowerBoundary) < 0) {
                    limit = i;
                } else {
                    start = i;
                }
            }
            Bucket<V> bucket = all.get(start);
            if (bucket.displayBucket != null) {
                bucket = bucket.displayBucket;
            }
            return bucket.displayIndex;
        }
    }

    public static class Bucket<V> implements java.lang.Iterable<android.icu.text.AlphabeticIndex.Record<V>> {
        private final String label;
        private final String lowerBoundary;
        private final LabelType labelType;
        private Bucket<V> displayBucket;
        private int displayIndex;
        private List<Record<V>> records;

        Bucket(String label, String lowerBoundary, LabelType labelType) {
            this.label = label;
            this.lowerBoundary = lowerBoundary;
            this.labelType = labelType;
        }
        public String getLabel() {
            return label;
        }
        public android.icu.text.AlphabeticIndex.Bucket.LabelType getLabelType() {
            return labelType;
        }
        public java.util.Iterator<android.icu.text.AlphabeticIndex.Record<V>> iterator() {
            if (records == null) {
                return Collections.<Record<V>>emptyList().iterator();
            }
            return records.iterator();
        }
        public int size() {
            return records == null ? 0 : records.size();
        }
        @Override
        public String toString() {
            return "{labelType=" + labelType + ", lowerBoundary=" + lowerBoundary + ", label="
                    + label + "}";
        }
        public enum LabelType {
            INFLOW, NORMAL, OVERFLOW, UNDERFLOW;
        }
    }
    public static final class ImmutableIndex<V> implements java.lang.Iterable<android.icu.text.AlphabeticIndex.Bucket<V>> {
        private final BucketList<V> buckets;
        private final IndexCollator collator;

        ImmutableIndex(BucketList<V> buckets, IndexCollator collator) {
            this.buckets = buckets;
            this.collator = collator;
        }
        public android.icu.text.AlphabeticIndex.Bucket<V> getBucket(int p0) {
            return 0 <= p0 && p0 < buckets.visible.size() ? buckets.visible.get(p0) : null;
        }
        public int getBucketCount() {
            return buckets.visible.size();
        }
        public int getBucketIndex(CharSequence p0) {
            return buckets.getBucketIndex(p0, collator);
        }
        public java.util.Iterator<android.icu.text.AlphabeticIndex.Bucket<V>> iterator() {
            return buckets.visible.iterator();
        }
    }
    public static class Record<V> {
        private final CharSequence name;
        private final V data;

        Record(CharSequence name, V data) {
            this.name = name;
            this.data = data;
        }
        public V getData() {
            return data;
        }
        public CharSequence getName() {
            return name;
        }
        @Override
        public String toString() {
            return name + "=" + data;
        }
    }
}
