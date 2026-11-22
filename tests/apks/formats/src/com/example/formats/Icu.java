package com.example.formats;

import android.icu.text.CompactDecimalFormat;
import android.icu.text.DateFormat;
import android.icu.text.DecimalFormat;
import android.icu.text.DecimalFormatSymbols;
import android.icu.text.DisplayContext;
import android.icu.text.NumberFormat;
import android.icu.text.SimpleDateFormat;
import android.icu.util.TimeZone;
import android.icu.util.ULocale;

import java.util.Arrays;
import java.util.Locale;

/**
 * android.icu number formats and locales: CompactDecimalFormat short and long (en-US, de-DE,
 * ja-JP), NumberFormat factories, DecimalFormat patterns, DecimalFormatSymbols and ULocale;
 * date formats from skeletons (as Compose's date picker uses them), styles and patterns, and
 * time zones.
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
        return sb.toString();
    }
}
