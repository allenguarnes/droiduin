package android.text.format;

/**
 * Date and time helpers. Relative spans follow AOSP's {@code RelativeDateTimeFormatter} over
 * ICU's ({@link android.icu.text.RelativeDateTimeFormatter}, CLDR data for common locales). A
 * date with flags is formatted with the pattern of AOSP's skeleton for the flags; a range of
 * two different dates is both of them joined by CLDR's interval fallback "{0} – {1}" (ICU's
 * interval patterns, which leave out the fields the ends share, are not here).
 */
public class DateUtils {
    @Deprecated public static final String ABBREV_MONTH_FORMAT = "%b";
    public static final String ABBREV_WEEKDAY_FORMAT = "%a";
    public static final long DAY_IN_MILLIS = 86400000L;
    @Deprecated public static final int FORMAT_12HOUR = 64;
    @Deprecated public static final int FORMAT_24HOUR = 128;
    public static final int FORMAT_ABBREV_ALL = 524288;
    public static final int FORMAT_ABBREV_MONTH = 65536;
    public static final int FORMAT_ABBREV_RELATIVE = 262144;
    public static final int FORMAT_ABBREV_TIME = 16384;
    public static final int FORMAT_ABBREV_WEEKDAY = 32768;
    @Deprecated public static final int FORMAT_CAP_AMPM = 256;
    @Deprecated public static final int FORMAT_CAP_MIDNIGHT = 4096;
    @Deprecated public static final int FORMAT_CAP_NOON = 1024;
    @Deprecated public static final int FORMAT_CAP_NOON_MIDNIGHT = 5120;
    public static final int FORMAT_NO_MIDNIGHT = 2048;
    public static final int FORMAT_NO_MONTH_DAY = 32;
    public static final int FORMAT_NO_NOON = 512;
    @Deprecated public static final int FORMAT_NO_NOON_MIDNIGHT = 2560;
    public static final int FORMAT_NO_YEAR = 8;
    public static final int FORMAT_NUMERIC_DATE = 131072;
    public static final int FORMAT_SHOW_DATE = 16;
    public static final int FORMAT_SHOW_TIME = 1;
    public static final int FORMAT_SHOW_WEEKDAY = 2;
    public static final int FORMAT_SHOW_YEAR = 4;
    @Deprecated public static final int FORMAT_UTC = 8192;
    public static final long HOUR_IN_MILLIS = 3600000L;
    @Deprecated public static final String HOUR_MINUTE_24 = "%H:%M";
    @Deprecated public static final int LENGTH_LONG = 10;
    @Deprecated public static final int LENGTH_MEDIUM = 20;
    @Deprecated public static final int LENGTH_SHORT = 30;
    @Deprecated public static final int LENGTH_SHORTER = 40;
    @Deprecated public static final int LENGTH_SHORTEST = 50;
    public static final long MINUTE_IN_MILLIS = 60000L;
    public static final String MONTH_DAY_FORMAT = "%-d";
    public static final String MONTH_FORMAT = "%B";
    public static final String NUMERIC_MONTH_FORMAT = "%m";
    public static final long SECOND_IN_MILLIS = 1000L;
    public static final String WEEKDAY_FORMAT = "%A";
    public static final long WEEK_IN_MILLIS = 604800000L;
    public static final String YEAR_FORMAT = "%Y";
    public static final String YEAR_FORMAT_TWO_DIGITS = "%g";
    @Deprecated public static final long YEAR_IN_MILLIS = 31449600000L;
    @Deprecated public static final int[] sameMonthTable = null;
    @Deprecated public static final int[] sameYearTable = null;
    public DateUtils() {
    }
    public static String formatDateRange(android.content.Context context, long startMillis, long endMillis, int flags) {
        java.util.Formatter f = new java.util.Formatter(new StringBuilder(50),
                java.util.Locale.getDefault());
        return formatDateRange(context, f, startMillis, endMillis, flags).toString();
    }
    public static java.util.Formatter formatDateRange(android.content.Context context, java.util.Formatter formatter, long startMillis, long endMillis, int flags) {
        return formatDateRange(context, formatter, startMillis, endMillis, flags, null);
    }
    public static java.util.Formatter formatDateRange(android.content.Context context, java.util.Formatter formatter, long startMillis, long endMillis, int flags, String timeZone) {
        // AOSP: a time without an explicit 12/24-hour flag follows the user's preference.
        if ((flags & (FORMAT_SHOW_TIME | FORMAT_12HOUR | FORMAT_24HOUR)) == FORMAT_SHOW_TIME) {
            flags |= DateFormat.is24HourFormat(context) ? FORMAT_24HOUR : FORMAT_12HOUR;
        }
        try {
            formatter.out().append(range(startMillis, endMillis, flags, timeZone));
        } catch (java.io.IOException impossible) {
            throw new AssertionError(impossible);
        }
        return formatter;
    }
    public static String formatDateTime(android.content.Context p0, long p1, int p2) {
        return formatDateRange(p0, p1, p1, p2);
    }
    public static String formatElapsedTime(long p0) {
        return formatElapsedTime(null, p0);
    }
    public static String formatElapsedTime(StringBuilder p0, long p1) {
        // AOSP: [H:]MM:SS.
        long hours = p1 / 3600;
        long minutes = (p1 % 3600) / 60;
        long seconds = p1 % 60;
        String s = hours > 0 ? String.format(java.util.Locale.getDefault(), "%d:%02d:%02d",
                hours, minutes, seconds)
                : String.format(java.util.Locale.getDefault(), "%02d:%02d", minutes, seconds);
        if (p0 != null) {
            p0.setLength(0);
            p0.append(s);
        }
        return s;
    }
    public static final CharSequence formatSameDayTime(long then, long now, int dateStyle, int timeStyle) {
        java.util.Calendar thenCal = new java.util.GregorianCalendar();
        thenCal.setTimeInMillis(then);
        java.util.Calendar nowCal = new java.util.GregorianCalendar();
        nowCal.setTimeInMillis(now);
        java.text.DateFormat f;
        if (thenCal.get(java.util.Calendar.YEAR) == nowCal.get(java.util.Calendar.YEAR)
                && thenCal.get(java.util.Calendar.MONTH) == nowCal.get(java.util.Calendar.MONTH)
                && thenCal.get(java.util.Calendar.DAY_OF_MONTH)
                        == nowCal.get(java.util.Calendar.DAY_OF_MONTH)) {
            f = java.text.DateFormat.getTimeInstance(timeStyle);
        } else {
            f = java.text.DateFormat.getDateInstance(dateStyle);
        }
        return f.format(thenCal.getTime());
    }
    @Deprecated public static String getAMPMString(int ampm) {
        return new java.text.DateFormatSymbols().getAmPmStrings()[ampm - java.util.Calendar.AM];
    }
    /** AOSP's name lengths: long is full, shortest is narrow, the others are abbreviated. */
    @Deprecated public static String getDayOfWeekString(int dayOfWeek, int abbrev) {
        if (abbrev == LENGTH_SHORTEST) {
            // Calendar's Sunday-first numbering onto java.time's Monday-first one.
            return java.time.DayOfWeek.of((dayOfWeek + 5) % 7 + 1).getDisplayName(
                    java.time.format.TextStyle.NARROW_STANDALONE, java.util.Locale.getDefault());
        }
        java.text.DateFormatSymbols symbols = new java.text.DateFormatSymbols();
        return (abbrev == LENGTH_LONG ? symbols.getWeekdays()
                : symbols.getShortWeekdays())[dayOfWeek];
    }
    @Deprecated public static String getMonthString(int month, int abbrev) {
        if (abbrev == LENGTH_SHORTEST) {
            return java.time.Month.of(month + 1).getDisplayName(
                    java.time.format.TextStyle.NARROW_STANDALONE, java.util.Locale.getDefault());
        }
        java.text.DateFormatSymbols symbols = new java.text.DateFormatSymbols();
        return (abbrev == LENGTH_LONG ? symbols.getMonths() : symbols.getShortMonths())[month];
    }
    public static CharSequence getRelativeDateTimeString(android.content.Context c, long time, long minResolution, long transitionResolution, int flags) {
        if ((flags & (FORMAT_SHOW_TIME | FORMAT_12HOUR | FORMAT_24HOUR)) == FORMAT_SHOW_TIME) {
            flags |= DateFormat.is24HourFormat(c) ? FORMAT_24HOUR : FORMAT_12HOUR;
        }
        // AOSP RelativeDateTimeFormatter.getRelativeDateTimeString.
        long now = System.currentTimeMillis();
        long duration = Math.abs(now - time);
        if (transitionResolution > WEEK_IN_MILLIS) {
            transitionResolution = WEEK_IN_MILLIS;
        }
        boolean abbrev = (flags & (FORMAT_ABBREV_RELATIVE | FORMAT_ABBREV_ALL)) != 0;
        java.util.TimeZone zone = java.util.TimeZone.getDefault();
        int days = (int) Math.abs(dayDistance(zone, time, now));
        String dateClause;
        if (duration < transitionResolution) {
            if (days > 0 && minResolution < DAY_IN_MILLIS) {
                minResolution = DAY_IN_MILLIS;
            }
            dateClause = relativeSpan(time, now, minResolution, flags,
                    android.icu.text.DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE);
        } else {
            int dateFlags = sameYear(zone, time, now)
                    ? FORMAT_SHOW_DATE | FORMAT_NO_YEAR | FORMAT_ABBREV_MONTH
                    : FORMAT_SHOW_DATE | FORMAT_SHOW_YEAR | FORMAT_NUMERIC_DATE;
            dateClause = capitalize(range(time, time, dateFlags, null));
        }
        String timeClause = range(time, time, FORMAT_SHOW_TIME | (flags
                & (FORMAT_12HOUR | FORMAT_24HOUR)), null);
        return formatter(abbrev, android.icu.text.DisplayContext.CAPITALIZATION_NONE)
                .combineDateAndTime(dateClause, timeClause);
    }
    public static CharSequence getRelativeTimeSpanString(long p0) {
        return getRelativeTimeSpanString(p0, System.currentTimeMillis(), MINUTE_IN_MILLIS);
    }
    public static CharSequence getRelativeTimeSpanString(long p0, long p1, long p2) {
        return getRelativeTimeSpanString(p0, p1, p2, FORMAT_SHOW_DATE | FORMAT_SHOW_YEAR
                | FORMAT_ABBREV_MONTH);
    }
    public static CharSequence getRelativeTimeSpanString(long time, long now, long minResolution, int flags) {
        return relativeSpan(time, now, minResolution, flags,
                android.icu.text.DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE);
    }
    public static CharSequence getRelativeTimeSpanString(android.content.Context c, long millis, boolean withPreposition) {
        // AOSP: a time today, else the date (numeric in another year), optionally "at"/"on".
        long now = System.currentTimeMillis();
        java.util.TimeZone zone = java.util.TimeZone.getDefault();
        java.util.Calendar nowCal = java.util.Calendar.getInstance(zone);
        nowCal.setTimeInMillis(now);
        java.util.Calendar thenCal = java.util.Calendar.getInstance(zone);
        thenCal.setTimeInMillis(millis);
        String result;
        String preposition;
        if (Math.abs(now - millis) < DAY_IN_MILLIS && nowCal.get(java.util.Calendar.DAY_OF_WEEK)
                == thenCal.get(java.util.Calendar.DAY_OF_WEEK)) {
            result = formatDateRange(c, millis, millis, FORMAT_SHOW_TIME);
            preposition = "preposition_for_time";
        } else if (nowCal.get(java.util.Calendar.YEAR) != thenCal.get(java.util.Calendar.YEAR)) {
            result = formatDateRange(c, millis, millis,
                    FORMAT_SHOW_DATE | FORMAT_SHOW_YEAR | FORMAT_NUMERIC_DATE);
            preposition = "preposition_for_date";
        } else {
            result = formatDateRange(c, millis, millis, FORMAT_SHOW_DATE | FORMAT_ABBREV_MONTH);
            preposition = "preposition_for_date";
        }
        if (withPreposition) {
            android.content.res.Resources res = c.getResources();
            int id = droiduin.view.PrivateRes.id(res, "string", preposition);
            result = id != 0 ? res.getString(id, result) : result;
        }
        return result;
    }
    public static CharSequence getRelativeTimeSpanString(android.content.Context c, long millis) {
        return getRelativeTimeSpanString(c, millis, false);
    }
    public static boolean isToday(long p0) {
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        return java.time.Instant.ofEpochMilli(p0).atZone(zone).toLocalDate()
                .equals(java.time.LocalDate.now(zone));
    }

    /** AOSP RelativeDateTimeFormatter.getRelativeTimeSpanString, in the default zone. */
    private static String relativeSpan(long time, long now, long minResolution, int flags,
            android.icu.text.DisplayContext context) {
        long duration = Math.abs(now - time);
        boolean past = now >= time;
        boolean abbrev = (flags & (FORMAT_ABBREV_RELATIVE | FORMAT_ABBREV_ALL)) != 0;
        android.icu.text.RelativeDateTimeFormatter.Direction direction = past
                ? android.icu.text.RelativeDateTimeFormatter.Direction.LAST
                : android.icu.text.RelativeDateTimeFormatter.Direction.NEXT;
        android.icu.text.RelativeDateTimeFormatter f = formatter(abbrev, context);
        java.util.TimeZone zone = java.util.TimeZone.getDefault();
        android.icu.text.RelativeDateTimeFormatter.RelativeUnit unit;
        int count;
        if (duration < MINUTE_IN_MILLIS && minResolution < MINUTE_IN_MILLIS) {
            count = (int) (duration / SECOND_IN_MILLIS);
            unit = android.icu.text.RelativeDateTimeFormatter.RelativeUnit.SECONDS;
        } else if (duration < HOUR_IN_MILLIS && minResolution < HOUR_IN_MILLIS) {
            count = (int) (duration / MINUTE_IN_MILLIS);
            unit = android.icu.text.RelativeDateTimeFormatter.RelativeUnit.MINUTES;
        } else if (duration < DAY_IN_MILLIS && minResolution < DAY_IN_MILLIS) {
            count = (int) (duration / HOUR_IN_MILLIS);
            unit = android.icu.text.RelativeDateTimeFormatter.RelativeUnit.HOURS;
        } else if (duration < WEEK_IN_MILLIS && minResolution < WEEK_IN_MILLIS) {
            count = (int) Math.abs(dayDistance(zone, time, now));
            unit = android.icu.text.RelativeDateTimeFormatter.RelativeUnit.DAYS;
            android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit day =
                    android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit.DAY;
            if (count == 2) {
                String str = f.format(past
                        ? android.icu.text.RelativeDateTimeFormatter.Direction.LAST_2
                        : android.icu.text.RelativeDateTimeFormatter.Direction.NEXT_2, day);
                if (str != null && !str.isEmpty()) {
                    return str;
                }
            } else if (count == 1) {
                return f.format(direction, day);
            } else if (count == 0) {
                return f.format(android.icu.text.RelativeDateTimeFormatter.Direction.THIS, day);
            }
        } else if (minResolution == WEEK_IN_MILLIS) {
            count = (int) (duration / WEEK_IN_MILLIS);
            unit = android.icu.text.RelativeDateTimeFormatter.RelativeUnit.WEEKS;
        } else {
            if ((flags & (FORMAT_NO_YEAR | FORMAT_SHOW_YEAR)) == 0) {
                flags |= sameYear(zone, time, now) ? FORMAT_NO_YEAR : FORMAT_SHOW_YEAR;
            }
            String date = range(time, time, flags, null);
            return context == android.icu.text.DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE
                    ? capitalize(date) : date;
        }
        return f.format(count, direction, unit);
    }

    private static android.icu.text.RelativeDateTimeFormatter formatter(boolean abbrev,
            android.icu.text.DisplayContext context) {
        return android.icu.text.RelativeDateTimeFormatter.getInstance(
                android.icu.util.ULocale.getDefault(), null,
                abbrev ? android.icu.text.RelativeDateTimeFormatter.Style.SHORT
                        : android.icu.text.RelativeDateTimeFormatter.Style.LONG,
                context);
    }

    /** Calendar days from {@code start} to {@code end} in {@code zone}. */
    private static long dayDistance(java.util.TimeZone zone, long start, long end) {
        java.time.ZoneId id = zone.toZoneId();
        return java.time.temporal.ChronoUnit.DAYS.between(
                java.time.Instant.ofEpochMilli(start).atZone(id).toLocalDate(),
                java.time.Instant.ofEpochMilli(end).atZone(id).toLocalDate());
    }

    private static boolean sameYear(java.util.TimeZone zone, long a, long b) {
        java.time.ZoneId id = zone.toZoneId();
        return java.time.Instant.ofEpochMilli(a).atZone(id).getYear()
                == java.time.Instant.ofEpochMilli(b).atZone(id).getYear();
    }

    private static String capitalize(String s) {
        if (s.isEmpty() || !Character.isLowerCase(s.codePointAt(0))) {
            return s;
        }
        int n = Character.charCount(s.codePointAt(0));
        return s.substring(0, n).toUpperCase(java.util.Locale.getDefault()) + s.substring(n);
    }

    /**
     * AOSP DateIntervalFormat.formatDateRange: the skeleton of the flags in the default locale,
     * the end moved back a day when the range ends at midnight (not shown as such), and two
     * different ends joined by CLDR's interval fallback.
     */
    private static String range(long startMillis, long endMillis, int flags, String olsonId) {
        if ((flags & FORMAT_UTC) != 0) {
            olsonId = "UTC";
        }
        java.util.TimeZone zone = olsonId != null ? java.util.TimeZone.getTimeZone(olsonId)
                : java.util.TimeZone.getDefault();
        java.util.Locale locale = java.util.Locale.getDefault();
        java.util.Calendar start = java.util.Calendar.getInstance(zone, locale);
        start.setTimeInMillis(startMillis);
        java.util.Calendar end = java.util.Calendar.getInstance(zone, locale);
        end.setTimeInMillis(endMillis);
        if (end.get(java.util.Calendar.HOUR_OF_DAY) == 0 && end.get(java.util.Calendar.MINUTE) == 0
                && end.get(java.util.Calendar.SECOND) == 0
                && end.get(java.util.Calendar.MILLISECOND) == 0) {
            boolean showTime = (flags & FORMAT_SHOW_TIME) == FORMAT_SHOW_TIME;
            boolean endsDayAfterStart = dayDistance(zone, startMillis, endMillis) == 1;
            boolean startShownAsMidnight = start.get(java.util.Calendar.HOUR_OF_DAY) == 0
                    && start.get(java.util.Calendar.MINUTE) == 0;
            if ((!showTime && startMillis != endMillis)
                    || (endsDayAfterStart && !startShownAsMidnight)) {
                end.add(java.util.Calendar.DAY_OF_MONTH, -1);
            }
        }
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat(
                DateFormat.getBestDateTimePattern(locale,
                        DateUtilsBridge.toSkeleton(start, end, flags)), locale);
        format.setTimeZone(zone);
        String from = format.format(start.getTime());
        String to = format.format(end.getTime());
        return from.equals(to) ? from : from + "\u2009\u2013\u2009" + to;
    }

}
