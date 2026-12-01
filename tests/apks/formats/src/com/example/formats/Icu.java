package com.example.formats;

import android.icu.number.Notation;
import android.icu.number.NumberFormatter;
import android.icu.number.Precision;
import android.icu.text.AlphabeticIndex;
import android.icu.text.BreakIterator;
import android.icu.text.CompactDecimalFormat;
import android.icu.text.DateFormat;
import android.icu.text.DecimalFormat;
import android.icu.text.DecimalFormatSymbols;
import android.icu.text.DisplayContext;
import android.icu.text.ListFormatter;
import android.icu.text.NumberFormat;
import android.icu.text.DateTimePatternGenerator;
import android.icu.text.SimpleDateFormat;
import android.icu.text.UnicodeSet;
import android.icu.util.Calendar;
import android.icu.util.GregorianCalendar;
import android.icu.util.MeasureUnit;
import android.icu.util.TimeZone;
import android.icu.util.ULocale;

import java.util.Arrays;
import java.util.Locale;

/**
 * android.icu number formats and locales: CompactDecimalFormat short and long (en-US, de-DE,
 * ja-JP), NumberFormat factories, DecimalFormat patterns, DecimalFormatSymbols and ULocale;
 * date formats from skeletons (as Compose's date picker uses them), styles and patterns, and
 * time zones; Calendar fields and week data, DateTimePatternGenerator best patterns and hour
 * cycles, BreakIterator boundaries and word statuses, NumberFormatter (precision, grouping,
 * sign, compact, units, temperature usage as androidx LocalePreferences asks it); UnicodeSet
 * patterns, properties, spans and case closure; ListFormatter lists; AlphabeticIndex buckets;
 * ICU-only number symbols.
 * Each line's expected value is what ICU4J prints for the same calls.
 */
final class Icu {
    private static final double[] NUMBERS = {
        0, 1.5, 999, 1050, 1234, 12345, 123456, 1500000, -2500, 2e9,
    };

    private Icu() {}

    static String compact() {
        StringBuilder sb = new StringBuilder("compact");
        for (String tag : new String[] {"en-US", "de-DE", "ja-JP"}) {
            for (CompactDecimalFormat.CompactStyle style : new CompactDecimalFormat.CompactStyle[] {
                    CompactDecimalFormat.CompactStyle.SHORT,
                    CompactDecimalFormat.CompactStyle.LONG}) {
                CompactDecimalFormat f =
                        CompactDecimalFormat.getInstance(Locale.forLanguageTag(tag), style);
                sb.append(" ").append(tag).append(':').append(style).append('=');
                for (double x : NUMBERS) {
                    sb.append(f.format(x)).append('|');
                }
                sb.append(f.format(4321L));
            }
        }
        sb.append(" ulocale=").append(CompactDecimalFormat.getInstance(new ULocale("en_US"),
                CompactDecimalFormat.CompactStyle.SHORT).format(98765));
        return sb.toString();
    }

    static String numbers() {
        NumberFormat de = NumberFormat.getInstance(Locale.GERMANY);
        DecimalFormat pattern = new DecimalFormat("#,##0.00",
                DecimalFormatSymbols.getInstance(Locale.US));
        DecimalFormatSymbols ar = DecimalFormatSymbols.getInstance(Locale.forLanguageTag("ar-EG"));
        DecimalFormatSymbols fr = DecimalFormatSymbols.getInstance(Locale.FRANCE);
        NumberFormat integer = NumberFormat.getIntegerInstance(Locale.US);
        String parsed;
        try {
            parsed = String.valueOf(NumberFormat.getInstance(Locale.US).parse("1,234.5"));
        } catch (java.text.ParseException e) {
            parsed = e.toString();
        }
        return "numbers de=" + de.format(1234567.891) + " pct="
                + NumberFormat.getPercentInstance(Locale.US).format(0.256)
                + " pattern=" + pattern.format(1234.5) + "," + pattern.toPattern()
                + " int=" + integer.format(2.5) + "," + integer.format(3.5)
                + " frac=" + fractions(de)
                + " parsed=" + parsed
                + " ar=" + Arrays.toString(ar.getDigitStrings()) + "," + (int) ar.getZeroDigit()
                + " fr=" + fr.getDecimalSeparator() + (int) fr.getGroupingSeparator()
                + " us=" + DecimalFormatSymbols.getInstance(Locale.US).getMinusSign()
                + DecimalFormatSymbols.getInstance(Locale.US).getPercent();
    }

    private static String fractions(NumberFormat f) {
        f.setMinimumFractionDigits(2);
        f.setMaximumFractionDigits(2);
        f.setGroupingUsed(false);
        return f.format(1234.5);
    }

    static String locales() {
        ULocale id = new ULocale("de_DE@collation=phonebook");
        ULocale sr = ULocale.addLikelySubtags(ULocale.forLocale(new Locale("sr")));
        return "ulocale id=" + id.getName() + "," + id.getBaseName() + ","
                + id.getKeywordValue("collation") + "," + new ULocale("zh_Hant_TW").toLanguageTag()
                + " likely=" + ULocale.addLikelySubtags(ULocale.forLocale(Locale.ENGLISH))
                + "," + ULocale.addLikelySubtags(new ULocale("zh_TW")) + "," + sr.getScript()
                + "," + ULocale.addLikelySubtags(ULocale.forLanguageTag("ar")).getScript()
                + " rtl=" + new ULocale("he").isRightToLeft() + new ULocale("en").isRightToLeft()
                + " parts=" + new ULocale("zh", "CN").getCountry()
                + new ULocale("zh_Hant_TW").getScript()
                + " tag=" + ULocale.forLanguageTag("pt-BR").getName()
                + " china=" + ULocale.CHINA + "," + ULocale.US.toLocale()
                + " built=" + new ULocale.Builder().setLanguageTag("en-GB")
                        .setUnicodeLocaleKeyword("ca", "japanese").build()
                + " display=" + ULocale.GERMANY.getDisplayCountry(ULocale.ENGLISH);
    }

    static String dates() {
        java.util.Date when = new java.util.Date(1709665689000L); // 2024-03-05T19:08:09Z
        TimeZone utc = TimeZone.getTimeZone("UTC");
        StringBuilder sb = new StringBuilder("icuDates");
        String[][] cases = {
            {"yMMMMEEEEd", "en-US"}, {"yMMMM", "es-ES"}, {"yMMMd", "de-DE"}, {"yMMMEd", "ja-JP"},
            {"jm", "en-US"}, {"jm", "de-DE"}, {"MMMMd", "fr-FR"},
        };
        for (String[] c : cases) {
            DateFormat f = DateFormat.getInstanceForSkeleton(c[0], Locale.forLanguageTag(c[1]));
            f.setContext(DisplayContext.CAPITALIZATION_FOR_STANDALONE);
            f.setTimeZone(utc);
            sb.append(" ").append(c[1]).append(':').append(c[0]).append('=').append(f.format(when));
        }
        DateFormat style = DateFormat.getDateInstance(DateFormat.LONG, Locale.US);
        style.setTimeZone(TimeZone.getTimeZone("Asia/Tokyo"));
        SimpleDateFormat pattern = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        pattern.setTimeZone(TimeZone.getTimeZone("America/New_York"));
        TimeZone ny = TimeZone.getTimeZone("America/New_York");
        sb.append(" long=").append(style.format(when)).append(" pattern=")
                .append(pattern.format(when)).append(',').append(pattern.toPattern())
                .append(" ny=").append(ny.getID()).append(',').append(ny.getRawOffset())
                .append(',').append(ny.getOffset(when.getTime())).append(',')
                .append(ny.useDaylightTime()).append(',').append(ny.inDaylightTime(when))
                .append(" unknown=").append(TimeZone.getTimeZone("Foo/Bar").getID())
                .append(" context=").append(style.getContext(DisplayContext.Type.CAPITALIZATION))
                .append(',').append(DisplayContext.CAPITALIZATION_FOR_STANDALONE.value());
        try {
            sb.append(" parsed=").append(pattern.parse("2024-03-05 14:08").getTime());
        } catch (java.text.ParseException e) {
            sb.append(" parsed=").append(e);
        }
        // ICU's zone id letter (Spotify), which java.text rejects.
        SimpleDateFormat zoned = new SimpleDateFormat("yyyy-MM-dd HH:mm VV", Locale.US);
        zoned.setTimeZone(ny);
        try {
            String s = zoned.format(when);
            sb.append(" zoned=").append(s).append(',').append(zoned.parse(s).getTime())
                    .append(',').append(zoned.toPattern());
        } catch (java.text.ParseException e) {
            sb.append(" zoned=").append(e);
        }
        return sb.toString();
    }

    static String calendars() {
        StringBuilder sb = new StringBuilder("icuCalendar");
        TimeZone utc = TimeZone.getTimeZone("UTC");
        Calendar c = Calendar.getInstance(utc, Locale.US);
        c.setTimeInMillis(1709647680000L); // 2024-03-05 14:08 UTC
        sb.append(" type=").append(c.getType()).append(" fields=").append(c.get(Calendar.YEAR))
                .append(',').append(c.get(Calendar.MONTH)).append(',')
                .append(c.get(Calendar.DAY_OF_MONTH)).append(',')
                .append(c.get(Calendar.DAY_OF_WEEK)).append(',')
                .append(c.get(Calendar.HOUR_OF_DAY)).append(',')
                .append(c.get(Calendar.EXTENDED_YEAR)).append(',')
                .append(c.get(Calendar.JULIAN_DAY)).append(',')
                .append(c.get(Calendar.MILLISECONDS_IN_DAY)).append(',')
                .append(c.get(Calendar.DOW_LOCAL));
        Calendar de = Calendar.getInstance(Locale.GERMANY);
        sb.append(" week=").append(c.getFirstDayOfWeek()).append(',')
                .append(c.getMinimalDaysInFirstWeek()).append(',').append(de.getFirstDayOfWeek())
                .append(',').append(de.getMinimalDaysInFirstWeek()).append(',')
                .append(Calendar.getInstance(Locale.forLanguageTag("ar-EG")).getFirstDayOfWeek());
        Calendar next = (Calendar) c.clone();
        next.add(Calendar.MONTH, -1);
        sb.append(" feb=").append(next.get(Calendar.DAY_OF_MONTH)).append(',')
                .append(next.getActualMaximum(Calendar.DAY_OF_MONTH)).append(',')
                .append(next.before(c)).append(',').append(c.compareTo(next))
                .append(',').append(c.equals(c.clone()));
        GregorianCalendar g = new GregorianCalendar(utc, Locale.US);
        g.clear();
        g.set(1900, Calendar.JANUARY, 1);
        sb.append(" leap=").append(g.isLeapYear(2024)).append(',').append(g.isLeapYear(1900))
                .append(" millis=").append(g.getTimeInMillis()).append(" zone=")
                .append(g.getTimeZone().getID());
        return sb.toString();
    }

    static String patterns() {
        StringBuilder sb = new StringBuilder("icuPatterns");
        for (String tag : new String[] {"en-US", "de-DE", "ja-JP", "en-GB"}) {
            DateTimePatternGenerator g =
                    DateTimePatternGenerator.getInstance(Locale.forLanguageTag(tag));
            sb.append(' ').append(tag).append('=').append(g.getBestPattern("yMMMd")).append('|')
                    .append(g.getBestPattern("jm")).append('|').append(g.getDefaultHourCycle());
        }
        sb.append(" decimal=").append(DateTimePatternGenerator.getInstance(Locale.GERMANY)
                .getDecimal());
        return sb.toString();
    }

    static String breaks() {
        StringBuilder sb = new StringBuilder("icuBreaks");
        BreakIterator chars = BreakIterator.getCharacterInstance(Locale.US);
        chars.setText("e\u0301\ud83d\udc4d\ud83c\udffda");
        sb.append(" chars=").append(boundaries(chars));
        BreakIterator words = BreakIterator.getWordInstance(Locale.US);
        words.setText("Hello, world 42");
        sb.append(" words=");
        for (int b = words.first(); b != BreakIterator.DONE; b = words.next()) {
            sb.append(b).append(':').append(words.getRuleStatus()).append(',');
        }
        BreakIterator sentences = BreakIterator.getSentenceInstance(Locale.US);
        sentences.setText("Hi there. Bye now.");
        sb.append(" sentences=").append(boundaries(sentences));
        BreakIterator lines = BreakIterator.getLineInstance(Locale.US);
        lines.setText("one two-three");
        sb.append(" lines=").append(boundaries(lines)).append(" boundary=")
                .append(lines.isBoundary(4)).append(lines.isBoundary(5)).append(" preceding=")
                .append(lines.preceding(6)).append(" following=").append(lines.following(1));
        return sb.toString();
    }

    private static String boundaries(BreakIterator it) {
        StringBuilder sb = new StringBuilder();
        for (int b = it.first(); b != BreakIterator.DONE; b = it.next()) {
            sb.append(sb.length() == 0 ? "" : ",").append(b);
        }
        return sb.toString();
    }

    static String numberFormatter() {
        StringBuilder sb = new StringBuilder("icuNumberFormatter");
        for (String tag : new String[] {"en-US", "de-DE", "en-US-u-mu-celsius"}) {
            // androidx.core LocalePreferences.getTemperatureUnit.
            sb.append(' ').append(tag).append('=').append(NumberFormatter.with()
                    .usage("temperature").unit(MeasureUnit.CELSIUS)
                    .locale(Locale.forLanguageTag(tag)).format(1).getOutputUnit()
                    .getIdentifier());
        }
        android.icu.number.LocalizedNumberFormatter us = NumberFormatter.withLocale(Locale.US);
        sb.append(" plain=").append(us.format(1234.5678)).append('|').append(us.format(-42))
                .append('|').append(us.format(0.1234567891))
                .append(" fixed=").append(us.precision(Precision.fixedFraction(2)).format(1234.5678))
                .append(" sig=").append(us.precision(Precision.maxSignificantDigits(3))
                        .format(1234.5678))
                .append(" int=").append(us.precision(Precision.integer()).format(1234.5678))
                .append(" min=").append(us.precision(Precision.minFraction(2)).format(5))
                .append(" grouping=").append(us.grouping(NumberFormatter.GroupingStrategy.OFF)
                        .format(1234.5))
                .append(" sign=").append(us.sign(NumberFormatter.SignDisplay.ALWAYS).format(3))
                .append('|').append(us.sign(NumberFormatter.SignDisplay.EXCEPT_ZERO).format(0))
                .append(" de=").append(NumberFormatter.withLocale(Locale.GERMANY).format(1234.5))
                .append(" compact=").append(us.notation(Notation.compactShort()).format(1234))
                .append('|').append(us.notation(Notation.compactLong()).format(5600000))
                .append(" units=").append(us.unit(MeasureUnit.CELSIUS).format(21.5)).append('|')
                .append(us.unit(MeasureUnit.KILOMETER).format(5)).append('|')
                .append(us.unit(MeasureUnit.KILOMETER)
                        .unitWidth(NumberFormatter.UnitWidth.FULL_NAME).format(5)).append('|')
                .append(us.unit(MeasureUnit.PERCENT).format(25))
                .append(" usage=").append(us.usage("temperature").unit(MeasureUnit.CELSIUS)
                        .format(20))
                .append(" decimal=").append(us.precision(Precision.fixedFraction(1)).format(2.25)
                        .toBigDecimal())
                .append(" id=").append(MeasureUnit.forIdentifier("kilometer-per-hour").getType());
        android.icu.text.MeasureFormat wide = android.icu.text.MeasureFormat.getInstance(Locale.US,
                android.icu.text.MeasureFormat.FormatWidth.WIDE);
        android.icu.text.MeasureFormat short_ = android.icu.text.MeasureFormat.getInstance(
                Locale.US, android.icu.text.MeasureFormat.FormatWidth.SHORT);
        sb.append(" measure=").append(wide.format(new android.icu.util.Measure(5,
                        MeasureUnit.KILOMETER)))
                .append('|').append(wide.formatMeasurePerUnit(
                        new android.icu.util.Measure(12.3456, MeasureUnit.KILOMETER),
                        MeasureUnit.HOUR, new StringBuilder(), new java.text.FieldPosition(0)))
                .append('|').append(short_.formatMeasurePerUnit(
                        new android.icu.util.Measure(3, MeasureUnit.KILOMETER), MeasureUnit.HOUR,
                        new StringBuilder(), new java.text.FieldPosition(0)))
                .append('|').append(short_.formatMeasures(
                        new android.icu.util.Measure(2, MeasureUnit.HOUR),
                        new android.icu.util.Measure(5, MeasureUnit.MINUTE)))
                .append('|').append(wide.getWidth());
        return sb.toString();
    }

    /**
     * UnicodeSet: emoji-range sets built by addAll/add as Telegram does, patterns (ranges,
     * nested sets with &amp; and -, strings, escapes, properties), spans, case closure, ranges,
     * frozen sets.
     */
    static String unicodeSets() {
        UnicodeSet emoji = new UnicodeSet();
        emoji.addAll(0x1F600, 0x1F64F).addAll(0x2600, 0x26FF).add(0x2764).add(0x1F44D);
        emoji.freeze();
        StringBuilder sb = new StringBuilder("unicodeSet emoji=").append(emoji.size())
                .append(',').append(emoji.contains(0x1F602)).append(emoji.contains('a'))
                .append(',').append(emoji.containsAll("❤😀"))
                .append(emoji.containsAll("❤a")).append(',').append(emoji.getRangeCount())
                .append(',').append(emoji.isFrozen());
        try {
            emoji.add('x');
            sb.append(",mutable");
        } catch (UnsupportedOperationException e) {
            sb.append(",frozen");
        }
        UnicodeSet set = new UnicodeSet("[a-z\\u00e9{ch}[0-9]-[5]]");
        sb.append(" pattern=").append(set.toPattern(false)).append('|').append(set)
                .append('|').append(set.size()).append('|').append(set.contains("ch"))
                .append(set.contains("c")).append(" flat=")
                .append(new UnicodeSet("[ a - c x {xy} ]").toPattern(false))
                .append(" ops=").append(new UnicodeSet("[[a-z]&[c-f]]").addAll("q").toPattern(false))
                .append(',').append(new UnicodeSet("[^a-c]").toPattern(false))
                .append(',').append(new UnicodeSet("[^a-c]").complement().toPattern(true))
                .append(" props=").append(new UnicodeSet("[:Lu:]").contains('A'))
                .append(new UnicodeSet("\\p{Lu}").contains('a'))
                .append(new UnicodeSet("[\\p{Nd}&[\\u0000-\\u007f]]").toPattern(true))
                .append(',').append(new UnicodeSet("[[:Greek:]&[\\u0391-\\u0393]]").size())
                .append(',').append(new UnicodeSet("\\p{Extended_Pictographic}").contains(0x1F600))
                .append(new UnicodeSet("\\p{Emoji_Presentation}").contains('#'))
                .append(new UnicodeSet("[:White_Space:]").contains(0x3000))
                .append(new UnicodeSet("\\p{gc=Sc}").contains(0x20AC))
                .append(new UnicodeSet("\\P{L}").contains('5'))
                .append(new UnicodeSet().applyPropertyAlias("sc", "Cyrl").contains(0x416))
                .append(new UnicodeSet().applyIntPropertyValue(
                        android.icu.lang.UProperty.GENERAL_CATEGORY_MASK, 1 << 9).contains('7'));
        try {
            new UnicodeSet("[a");
        } catch (IllegalArgumentException e) {
            sb.append(" bad=IllegalArgumentException");
        }
        UnicodeSet words = new UnicodeSet("[{ab}{abc}c]");
        sb.append(" span=").append(words.span("abcabcx", UnicodeSet.SpanCondition.SIMPLE))
                .append(',').append(words.span("ababcab", UnicodeSet.SpanCondition.CONTAINED))
                .append(',').append(words.spanBack("xxabc", UnicodeSet.SpanCondition.SIMPLE))
                .append(',').append(new UnicodeSet("[a-c]").span("xyzab",
                        UnicodeSet.SpanCondition.NOT_CONTAINED))
                .append(" case=").append(new UnicodeSet("[ab]").closeOver(UnicodeSet.CASE_INSENSITIVE)
                        .toPattern(false))
                .append(',').append(new UnicodeSet("[kß]").closeOver(UnicodeSet.CASE_INSENSITIVE)
                        .toPattern(true))
                .append(',').append(new UnicodeSet("[a{Bc}]").closeOver(UnicodeSet.ADD_CASE_MAPPINGS)
                        .toPattern(false))
                .append(',').append(new UnicodeSet("[A-C]", UnicodeSet.CASE_INSENSITIVE).size())
                .append(" ranges=");
        for (UnicodeSet.EntryRange r : new UnicodeSet("[a-cx\\U0001F600]").ranges()) {
            sb.append(r).append(';');
        }
        sb.append(" iter=");
        for (String s : new UnicodeSet("[b-c{xy}]")) {
            sb.append(s).append(';');
        }
        UnicodeSet ops = new UnicodeSet(0x61, 0x7A);
        ops.removeAll(new UnicodeSet("[aeiou]")).retain(0x61, 0x6A).complement(0x6B);
        sb.append(" mutate=").append(ops.toPattern(false)).append(',').append(ops.charAt(2))
                .append(',').append(ops.indexOf('k')).append(',')
                .append(new UnicodeSet("[a-c]").compareTo(new UnicodeSet("[a-d]")))
                .append(new UnicodeSet("[a-c]").containsNone("xyz"))
                .append(new UnicodeSet("[a-z]").containsAll(new UnicodeSet("[c-e]")))
                .append(new UnicodeSet("[a-z]").containsSome(0x7A, 0x7F))
                .append(new UnicodeSet("[a-c]").equals(new UnicodeSet(0x61, 0x63)))
                .append(',').append(UnicodeSet.EMPTY.isEmpty())
                .append(UnicodeSet.ALL_CODE_POINTS.size());
        return sb.toString();
    }

    /** ListFormatter: and/or/units lists in several locales and widths. */
    static String lists() {
        StringBuilder sb = new StringBuilder("lists");
        java.util.List<String> abc = Arrays.asList("A", "B", "C");
        String[] tags = {"en-US", "en-GB", "de-DE", "fr-FR", "ja-JP", "zh-TW", "ru-RU"};
        for (String tag : tags) {
            Locale l = Locale.forLanguageTag(tag);
            sb.append(' ').append(tag).append('=')
                    .append(ListFormatter.getInstance(l).format(abc)).append('|')
                    .append(ListFormatter.getInstance(l, ListFormatter.Type.OR,
                            ListFormatter.Width.WIDE).format("x", "y")).append('|')
                    .append(ListFormatter.getInstance(l, ListFormatter.Type.UNITS,
                            ListFormatter.Width.NARROW).format(abc));
        }
        Locale es = Locale.forLanguageTag("es");
        sb.append(" es=").append(ListFormatter.getInstance(es).format("agua", "hielo", "invierno"))
                .append('|').append(ListFormatter.getInstance(es, ListFormatter.Type.OR,
                        ListFormatter.Width.WIDE).format("siete", "ocho"))
                .append(" short=").append(ListFormatter.getInstance(Locale.US,
                        ListFormatter.Type.AND, ListFormatter.Width.SHORT).format(abc))
                .append(" pattern=").append(ListFormatter.getInstance(Locale.US)
                        .getPatternForNumItems(4))
                .append(" one=").append(ListFormatter.getInstance(Locale.US).format("solo"))
                .append(" empty=[").append(ListFormatter.getInstance(Locale.US).format())
                .append(']');
        return sb.toString();
    }

    /**
     * AlphabeticIndex as a country picker uses it: en labels (A-Z between the underflow and
     * overflow "…"), names in their buckets, records per bucket, an immutable index, a cut-down
     * label count, custom labels; ru (Cyrillic first, Latin in the overflow), ja (kana rows,
     * Latin in the underflow, an inflow after added English labels) and zh (pinyin into A-Z).
     */
    static String alphabeticIndex() {
        StringBuilder sb = new StringBuilder("alphabeticIndex");
        AlphabeticIndex<Integer> en = new AlphabeticIndex<Integer>(Locale.US);
        sb.append(" en=").append(join(en.getBucketLabels())).append(',')
                .append(en.getBucketCount());
        String[] names = {"Albania", "Åland Islands", "Côte d’Ivoire", "Zimbabwe", "united states",
            "1st", "(x)", "Ελλάδα", "Россия", "日本"};
        for (int i = 0; i < names.length; i++) {
            en.addRecord(names[i], i);
        }
        sb.append(" buckets=");
        for (AlphabeticIndex.Bucket<Integer> b : en) {
            if (b.size() > 0) {
                sb.append(b.getLabel()).append(b.getLabelType().name().charAt(0)).append(':');
                for (AlphabeticIndex.Record<Integer> r : b) {
                    sb.append(r.getName()).append('=').append(r.getData()).append(';');
                }
                sb.append('|');
            }
        }
        sb.append(" records=").append(en.getRecordCount());
        AlphabeticIndex.ImmutableIndex<Integer> im = en.buildImmutableIndex();
        sb.append(" immutable=").append(im.getBucketCount()).append(',')
                .append(im.getBucket(im.getBucketIndex("Peru")).getLabel()).append(',')
                .append(im.getBucket(0).getLabelType()).append(',')
                .append(im.getBucket(im.getBucketCount()) == null).append(',')
                .append(im.getBucket(im.getBucketIndex("日本")).size());
        en.clearRecords().setMaxLabelCount(6).setUnderflowLabel("<").setOverflowLabel(">");
        sb.append(" max=").append(join(en.getBucketLabels())).append(',')
                .append(en.getRecordCount()).append(',').append(en.getMaxLabelCount())
                .append(",").append(en.getInflowLabel());

        AlphabeticIndex<Integer> ru = new AlphabeticIndex<Integer>(Locale.forLanguageTag("ru"));
        sb.append(" ru=").append(join(ru.getBucketLabels())).append(' ');
        for (String n : new String[] {"Россия", "Ёлка", "Йемен", "Latvia", "42"}) {
            sb.append(n).append('>').append(ru.getBucketLabels().get(ru.getBucketIndex(n)))
                    .append(';');
        }
        AlphabeticIndex<Integer> ja = new AlphabeticIndex<Integer>(Locale.JAPAN);
        sb.append(" ja=").append(join(ja.getBucketLabels())).append(' ');
        for (String n : new String[] {"にほん", "カナダ", "わかやま", "America", "日本"}) {
            sb.append(n).append('>').append(ja.getBucketLabels().get(ja.getBucketIndex(n)))
                    .append(';');
        }
        ja.addLabels(Locale.ENGLISH);
        sb.append(" ja+en=").append(join(ja.getBucketLabels()));
        AlphabeticIndex<Integer> zh = new AlphabeticIndex<Integer>(Locale.SIMPLIFIED_CHINESE);
        sb.append(" zh=").append(zh.getBucketCount()).append(' ');
        for (String n : new String[] {"中国", "美国", "阿富汗", "Brazil", "日本"}) {
            sb.append(n).append('>').append(zh.getBucketLabels().get(zh.getBucketIndex(n)))
                    .append(';');
        }
        return sb.toString();
    }

    private static String join(java.util.List<String> labels) {
        StringBuilder sb = new StringBuilder();
        for (String l : labels) {
            sb.append(l);
        }
        return sb.toString();
    }

    /** DecimalFormatSymbols: ICU-only symbols and string setters. */
    static String symbols() {
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        DecimalFormatSymbols de = DecimalFormatSymbols.getInstance(Locale.GERMANY);
        DecimalFormatSymbols he = DecimalFormatSymbols.getInstance(Locale.forLanguageTag("he"));
        StringBuilder sb = new StringBuilder("symbols plus=").append(us.getPlusSign())
                .append(us.getPlusSignString()).append(',').append(he.getPlusSignString().length())
                .append(" pad=").append(us.getPadEscape()).append(" sig=")
                .append(us.getSignificantDigit()).append(" exp=")
                .append(us.getExponentMultiplicationSign()).append(de.getExponentMultiplicationSign())
                .append(" spacing=").append(us.getPatternForCurrencySpacing(
                        DecimalFormatSymbols.CURRENCY_SPC_CURRENCY_MATCH, true)).append('|')
                .append(us.getPatternForCurrencySpacing(
                        DecimalFormatSymbols.CURRENCY_SPC_SURROUNDING_MATCH, false)).append('|')
                .append((int) us.getPatternForCurrencySpacing(
                        DecimalFormatSymbols.CURRENCY_SPC_INSERT, true).charAt(0));
        DecimalFormatSymbols s = (DecimalFormatSymbols) us.clone();
        s.setDecimalSeparatorString("::");
        s.setGroupingSeparatorString("'");
        s.setPlusSignString("++");
        s.setMinusSignString("−");
        s.setPercentString("pct");
        sb.append(" set=").append(s.getDecimalSeparatorString()).append(s.getDecimalSeparator())
                .append(s.getGroupingSeparatorString()).append(s.getGroupingSeparator())
                .append(s.getPlusSignString()).append(s.getPlusSign())
                .append((int) s.getMinusSign()).append(s.getPercentString())
                .append(s.getPercent()).append(',').append(s.equals(us))
                .append(us.equals(DecimalFormatSymbols.getInstance(Locale.US)));
        return sb.toString();
    }
}
