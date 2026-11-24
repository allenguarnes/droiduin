/*
 * Copyright (C) 2007 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Derived from AOSP frameworks/base/core/java/android/text/format/DateFormat.java @ android-15.0.0_r36

package android.text.format;

import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.SpannedString;

import java.text.SimpleDateFormat;
import java.time.DayOfWeek;
import java.time.Month;
import java.time.chrono.IsoChronology;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.TextStyle;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Utility class for producing strings with formatted date/time, in Android's pattern syntax
 * ({@link #format}). Without ICU, names come from the JDK's CLDR data ({@code java.time}) and
 * skeletons are matched by {@link DateTimeFormatterBuilder#getLocalizedDateTimePattern}.
 */
public class DateFormat {
    private static final char QUOTE = '\'';

    public DateFormat() {
    }

    /** The first locale of {@code context}'s configuration. */
    private static Locale locale(Context context) {
        return context.getResources().getConfiguration().getLocales().get(0);
    }

    public static boolean is24HourFormat(Context p0) {
        // Settings.System.TIME_12_24, else the locale's short time pattern (AOSP uses ICU's).
        String value = android.provider.Settings.System.getString(null,
                android.provider.Settings.System.TIME_12_24);
        if (value != null) {
            return value.equals("24");
        }
        Locale locale = p0 != null ? locale(p0) : Locale.getDefault();
        java.text.DateFormat f = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT,
                locale);
        return f instanceof SimpleDateFormat
                && ((SimpleDateFormat) f).toPattern().indexOf('H') >= 0;
    }

    /**
     * The best localized pattern for {@code skeleton} (fields in any order, as ICU accepts).
     * Fields are put in the order the JDK's matcher wants; {@code L}/{@code c} count as
     * {@code M}/{@code E}, {@code k}/{@code K} as {@code H}/{@code h}, and {@code a} is
     * implied by {@code h}. As ICU, the matched pattern's year, month, weekday and day widths
     * are then widened to the skeleton's.
     */
    // ponytail: JDK CLDR skeleton matching, not ICU's DateTimePatternGenerator: no distance
    // ranking, unmatched fields appended with a space; port ICU's generator for exact parity.
    public static String getBestDateTimePattern(Locale locale, String skeleton) {
        return getCompatibleEnglishPattern(locale, bestIcuPattern(locale, skeleton));
    }

    /**
     * {@link #getBestDateTimePattern} as ICU's {@code DateTimePatternGenerator} returns it,
     * without Android's English space compatibility (for {@code android.icu.text.DateFormat}).
     * Never throws for a skeleton of valid pattern letters: numeric fields are matched at one
     * letter and widened afterwards as ICU's {@code adjustFieldTypes} does, and fields the
     * JDK's CLDR {@code availableFormats} lack are appended as ICU's append items do.
     */
    @droiduin.Internal
    public static String bestIcuPattern(Locale locale, String skeleton) {
        final String order = "GyQMwEdBhHjCmsvz";
        final int[] counts = new int[order.length()];
        for (int i = 0; i < skeleton.length(); i++) {
            char c = skeleton.charAt(i);
            if (!(c >= 'a' && c <= 'z') && !(c >= 'A' && c <= 'Z')) {
                continue; // ICU ignores non-letters in a skeleton ("MMMM d" is "MMMMd")
            }
            switch (c) {
                case 'L' -> c = 'M';
                case 'c', 'e' -> c = 'E';
                case 'k' -> c = 'H';
                case 'K' -> c = 'h';
                case 'u', 'Y', 'r', 'U' -> c = 'y';
                case 'q' -> c = 'Q';
                case 'Z', 'O', 'X', 'x', 'V' -> c = 'z';
                // ponytail: fractions, day-of-year/week-in-month, Julian day and day periods
                // other than a/b are dropped rather than matched; a comes with h.
                case 'a', 'b', 'S', 'A', 'D', 'F', 'W', 'g' -> c = 0;
                default -> { }
            }
            if (c == 0) {
                continue;
            }
            final int at = order.indexOf(c);
            if (at < 0) {
                throw new IllegalArgumentException("Bad skeleton character '" + c + "' in "
                        + skeleton);
            }
            counts[at]++;
        }
        final StringBuilder template = new StringBuilder();
        for (int i = 0; i < counts.length; i++) {
            // CLDR lists numeric fields at one letter (the JDK matches only listed skeletons,
            // "hm" but not "hmm"); ICU keeps the matched hour, minute and second widths and
            // widens the year, day and numeric month afterwards. Zones cap at 4, text at 5.
            final char f = order.charAt(i);
            final int n = counts[i];
            final int max = "ydhHjCms".indexOf(f) >= 0 || (f == 'M' && n <= 2) ? 1
                    : f == 'v' || f == 'z' ? 4 : f == 'w' ? n : 5;
            template.repeat(f, Math.min(n, max));
        }
        return adjustFieldWidths(resolve(template.toString(), locale),
                counts[order.indexOf('y')], counts[order.indexOf('M')],
                counts[order.indexOf('E')], counts[order.indexOf('d')]);
    }

    /**
     * The JDK's pattern for {@code template}, else (as ICU's generator appends fields its
     * best match lacks) the pattern for the template without its last field, then that field.
     */
    private static String resolve(String template, Locale locale) {
        try {
            return localizedPattern(template, locale);
        } catch (java.time.DateTimeException e) {
            int last = template.length() - 1;
            while (last > 0 && template.charAt(last - 1) == template.charAt(last)) {
                last--;
            }
            final String field = template.substring(last);
            if (last == 0) {
                // A lone field CLDR doesn't list ("m", "Q"): the field itself.
                return field.charAt(0) == 'j' || field.charAt(0) == 'C'
                        ? resolve("j", locale) : field;
            }
            return resolve(template.substring(0, last), locale) + ' '
                    + resolve(field, locale);
        }
    }

    /** JDK skeleton matches by locale tag and template; filled under {@link #sPatterns}. */
    private static final java.util.concurrent.ConcurrentHashMap<String, String> sPatterns =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The JDK's pattern for {@code template}, cached. The JDK's first skeleton lookup is not
     * thread-safe (its LocaleResources publishes the skeleton table before the region map, so
     * a concurrent caller sees a null map), so misses are computed one at a time.
     */
    private static String localizedPattern(String template, Locale locale) {
        final String key = locale.toLanguageTag() + '|' + template;
        String pattern = sPatterns.get(key);
        if (pattern == null) {
            synchronized (sPatterns) {
                pattern = sPatterns.computeIfAbsent(key, k ->
                        DateTimeFormatterBuilder.getLocalizedDateTimePattern(template,
                                IsoChronology.INSTANCE, locale));
            }
        }
        return pattern;
    }

    /**
     * ICU's {@code DateTimePatternGenerator.adjustFieldTypes}: a year as wide as the
     * skeleton's (but 2 stays 2), text months and weekdays widened to it, and a one-letter
     * day or numeric month widened to a two-letter skeleton field.
     */
    private static String adjustFieldWidths(String pattern, int year, int month, int weekday,
            int day) {
        final StringBuilder out = new StringBuilder(pattern.length() + 4);
        boolean quoted = false;
        for (int i = 0; i < pattern.length(); ) {
            final char c = pattern.charAt(i);
            if (c == QUOTE) {
                quoted = !quoted;
            }
            if (quoted || c == QUOTE || !((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'))) {
                out.append(c);
                i++;
                continue;
            }
            int n = 1;
            while (i + n < pattern.length() && pattern.charAt(i + n) == c) {
                n++;
            }
            i += n;
            int want = n;
            if (c == 'y' && (year > 2 && n != 2 || year == 2 && n == 1)) {
                want = year;
            } else if ((c == 'M' || c == 'L') && (n >= 3 ? month > n : month == 2 && n == 1)) {
                want = month;
            } else if ((c == 'E' || c == 'c') && weekday >= 4 && weekday > n) {
                want = weekday;
            } else if (c == 'd' && day == 2 && n == 1) {
                want = 2;
            }
            out.repeat(c, want);
        }
        return out.toString();
    }

    public static java.text.DateFormat getTimeFormat(Context context) {
        final Locale locale = locale(context);
        return new SimpleDateFormat(getBestDateTimePattern(locale,
                is24HourFormat(context) ? "Hm" : "hm"), locale);
    }

    public static java.text.DateFormat getDateFormat(Context context) {
        return java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT, locale(context));
    }

    public static java.text.DateFormat getLongDateFormat(Context context) {
        return java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG, locale(context));
    }

    public static java.text.DateFormat getMediumDateFormat(Context context) {
        return java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, locale(context));
    }

    /** The order of day, month and year in the locale's short date pattern. */
    public static char[] getDateFormatOrder(Context context) {
        java.text.DateFormat df = getDateFormat(context);
        if (df instanceof SimpleDateFormat sdf) {
            return getDateFormatOrder(sdf.toPattern());
        }
        throw new AssertionError("!(df instanceof SimpleDateFormat)");
    }

    /** The order of day, month and year in {@code pattern}. */
    @droiduin.Internal
    public static char[] getDateFormatOrder(String pattern) {
        char[] result = new char[3];
        int resultIndex = 0;
        boolean sawDay = false;
        boolean sawMonth = false;
        boolean sawYear = false;

        for (int i = 0; i < pattern.length(); ++i) {
            char ch = pattern.charAt(i);
            if (ch == 'd' || ch == 'L' || ch == 'M' || ch == 'y') {
                if (ch == 'd' && !sawDay) {
                    result[resultIndex++] = 'd';
                    sawDay = true;
                } else if ((ch == 'L' || ch == 'M') && !sawMonth) {
                    result[resultIndex++] = 'M';
                    sawMonth = true;
                } else if ((ch == 'y') && !sawYear) {
                    result[resultIndex++] = 'y';
                    sawYear = true;
                }
            } else if (ch == 'G') {
                // Ignore the era specifier, if present.
            } else if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')) {
                throw new IllegalArgumentException("Bad pattern character '" + ch + "' in "
                    + pattern);
            } else if (ch == '\'') {
                if (i < pattern.length() - 1 && pattern.charAt(i + 1) == '\'') {
                    ++i;
                } else {
                    i = pattern.indexOf('\'', i + 1);
                    if (i == -1) {
                        throw new IllegalArgumentException("Bad quoting in " + pattern);
                    }
                    ++i;
                }
            } else {
                // Ignore spaces and punctuation.
            }
        }
        return result;
    }

    public static CharSequence format(CharSequence inFormat, long inTimeInMillis) {
        return format(inFormat, new Date(inTimeInMillis));
    }

    public static CharSequence format(CharSequence inFormat, Date inDate) {
        Calendar c = new GregorianCalendar();
        c.setTime(inDate);
        return format(inFormat, c);
    }

    /**
     * Android's pattern letters: {@code a}/{@code A} am/pm, {@code d}, {@code E}/{@code c}
     * weekday, {@code h}/{@code K}, {@code H}/{@code k} (both 0-23, as on Android), {@code L}/
     * {@code M}, {@code m}, {@code s}, {@code y}, {@code z}; quoted text is copied. Names are in
     * the default locale.
     */
    public static CharSequence format(CharSequence inFormat, Calendar inDate) {
        SpannableStringBuilder s = new SpannableStringBuilder(inFormat);
        int count;

        final Locale locale = Locale.getDefault();
        String[] amPm = java.text.DateFormatSymbols.getInstance(locale).getAmPmStrings();

        int len = inFormat.length();

        for (int i = 0; i < len; i += count) {
            count = 1;
            int c = s.charAt(i);

            if (c == QUOTE) {
                count = appendQuotedText(s, i);
                len = s.length();
                continue;
            }

            while ((i + count < len) && (s.charAt(i + count) == c)) {
                count++;
            }

            String replacement;
            switch (c) {
                case 'A':
                case 'a':
                    replacement = amPm[inDate.get(Calendar.AM_PM) - Calendar.AM];
                    break;
                case 'd':
                    replacement = zeroPad(inDate.get(Calendar.DATE), count);
                    break;
                case 'c':
                case 'E':
                    replacement = getDayOfWeekString(locale,
                                                     inDate.get(Calendar.DAY_OF_WEEK), count, c);
                    break;
                case 'K': // hour in am/pm (0-11)
                case 'h': // hour in am/pm (1-12)
                    {
                        int hour = inDate.get(Calendar.HOUR);
                        if (c == 'h' && hour == 0) {
                            hour = 12;
                        }
                        replacement = zeroPad(hour, count);
                    }
                    break;
                case 'H': // hour in day (0-23)
                case 'k': // hour in day (1-24) [but see note below]
                    // Historically on Android 'k' was interpreted as 'H', which wasn't
                    // implemented, so pretty much all callers that want to format 24-hour
                    // times are abusing 'k'. http://b/8359981.
                    replacement = zeroPad(inDate.get(Calendar.HOUR_OF_DAY), count);
                    break;
                case 'L':
                case 'M':
                    replacement = getMonthString(locale, inDate.get(Calendar.MONTH), count, c);
                    break;
                case 'm':
                    replacement = zeroPad(inDate.get(Calendar.MINUTE), count);
                    break;
                case 's':
                    replacement = zeroPad(inDate.get(Calendar.SECOND), count);
                    break;
                case 'y':
                    replacement = getYearString(inDate.get(Calendar.YEAR), count);
                    break;
                case 'z':
                    replacement = getTimeZoneString(inDate, count);
                    break;
                default:
                    replacement = null;
                    break;
            }

            if (replacement != null) {
                s.replace(i, i + count, replacement);
                count = replacement.length(); // CARE: count is used in the for loop above
                len = s.length();
            }
        }

        if (inFormat instanceof Spanned) {
            return new SpannedString(s);
        } else {
            return s.toString();
        }
    }

    /** 5 letters narrow, 4 wide, else abbreviated; {@code c} is the standalone form. */
    private static TextStyle textStyle(int count, boolean standalone) {
        if (count == 5) {
            return standalone ? TextStyle.NARROW_STANDALONE : TextStyle.NARROW;
        } else if (count == 4) {
            return standalone ? TextStyle.FULL_STANDALONE : TextStyle.FULL;
        }
        return standalone ? TextStyle.SHORT_STANDALONE : TextStyle.SHORT;
    }

    private static String getDayOfWeekString(Locale locale, int day, int count, int kind) {
        // Calendar.SUNDAY == 1; DayOfWeek.MONDAY == 1.
        return DayOfWeek.of(day == Calendar.SUNDAY ? 7 : day - 1)
                .getDisplayName(textStyle(count, kind == 'c'), locale);
    }

    private static String getMonthString(Locale locale, int month, int count, int kind) {
        if (count >= 3) {
            return Month.of(month + 1).getDisplayName(textStyle(count, kind == 'L'), locale);
        }
        // Calendar.JANUARY == 0, so add 1 to month.
        return zeroPad(month + 1, count);
    }

    private static String getTimeZoneString(Calendar inDate, int count) {
        TimeZone tz = inDate.getTimeZone();
        if (count < 2) { // FIXME: shouldn't this be <= 2 ?
            return formatZoneOffset(inDate.get(Calendar.DST_OFFSET) +
                                    inDate.get(Calendar.ZONE_OFFSET),
                                    count);
        } else {
            boolean dst = inDate.get(Calendar.DST_OFFSET) != 0;
            return tz.getDisplayName(dst, TimeZone.SHORT);
        }
    }

    private static String formatZoneOffset(int offset, int count) {
        offset /= 1000; // milliseconds to seconds
        StringBuilder tb = new StringBuilder();

        if (offset < 0) {
            tb.insert(0, "-");
            offset = -offset;
        } else {
            tb.insert(0, "+");
        }

        int hours = offset / 3600;
        int minutes = (offset % 3600) / 60;

        tb.append(zeroPad(hours, 2));
        tb.append(zeroPad(minutes, 2));
        return tb.toString();
    }

    private static String getYearString(int year, int count) {
        return (count <= 2) ? zeroPad(year % 100, 2)
                            : String.format(Locale.getDefault(), "%d", year);
    }

    /**
     * Strips quotation marks from the {@code formatString} and appends the result back to the
     * {@code formatString}.
     *
     * @param formatString the format string, as described in
     *                     {@link android.text.format.DateFormat}, to be modified
     * @param index        index of the first quote
     * @return the length of the quoted text that was appended.
     */
    @droiduin.Internal
    public static int appendQuotedText(SpannableStringBuilder formatString, int index) {
        int length = formatString.length();
        if (index + 1 < length && formatString.charAt(index + 1) == QUOTE) {
            formatString.delete(index, index + 1);
            return 1;
        }

        int count = 0;

        // delete leading quote
        formatString.delete(index, index + 1);
        length--;

        while (index < length) {
            char c = formatString.charAt(index);

            if (c == QUOTE) {
                //  QUOTEQUOTE -> QUOTE
                if (index + 1 < length && formatString.charAt(index + 1) == QUOTE) {

                    formatString.delete(index, index + 1);
                    length--;
                    count++;
                    index++;
                } else {
                    //  Closing QUOTE ends quoted text copying
                    formatString.delete(index, index + 1);
                    break;
                }
            } else {
                index++;
                count++;
            }
        }

        return count;
    }

    private static String zeroPad(int inValue, int inMinDigits) {
        return String.format(Locale.getDefault(), "%0" + inMinDigits + "d", inValue);
    }

    /**
     * See http://b/266731719: English (no region or US) patterns use a plain space, not CLDR's
     * narrow no-break space before am/pm.
     */
    private static String getCompatibleEnglishPattern(Locale locale, String pattern) {
        if (pattern == null || locale == null || !"en".equals(locale.getLanguage())) {
            return pattern;
        }

        String region = locale.getCountry();
        if (region != null && !region.isEmpty() && !"US".equals(region)) {
            return pattern;
        }

        return pattern.replace(' ', ' ');
    }
}
