package android.text.format;

/**
 * Date and time helpers. Relative spans follow libcore's unit choice in English (no ICU
 * data for other locales). A single date with flags is formatted with the pattern of AOSP's
 * skeleton for the flags; date ranges are not implemented.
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
        throw new droiduin.NotImplemented("android.text.format.DateUtils#<init>()");
    }
    public static String formatDateRange(android.content.Context p0, long p1, long p2, int p3) {
        throw new droiduin.NotImplemented("android.text.format.DateUtils#formatDateRange(android.content.Context,long,long,int)");
    }
    public static java.util.Formatter formatDateRange(android.content.Context p0, java.util.Formatter p1, long p2, long p3, int p4) {
        throw new droiduin.NotImplemented("android.text.format.DateUtils#formatDateRange(android.content.Context,java.util.Formatter,long,long,int)");
    }
    public static java.util.Formatter formatDateRange(android.content.Context p0, java.util.Formatter p1, long p2, long p3, int p4, String p5) {
        throw new droiduin.NotImplemented("android.text.format.DateUtils#formatDateRange(android.content.Context,java.util.Formatter,long,long,int,java.lang.String)");
    }
    public static String formatDateTime(android.content.Context p0, long p1, int p2) {
        // AOSP: formatDateRange from p1 to p1, in UTC or the default zone, default locale.
        java.util.TimeZone zone = (p2 & FORMAT_UTC) != 0 ? java.util.TimeZone.getTimeZone("UTC")
                : java.util.TimeZone.getDefault();
        java.util.Locale locale = java.util.Locale.getDefault();
        java.util.Calendar calendar = java.util.Calendar.getInstance(zone, locale);
        calendar.setTimeInMillis(p1);
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat(
                DateFormat.getBestDateTimePattern(locale,
                        DateUtilsBridge.toSkeleton(calendar, p2)), locale);
        format.setTimeZone(zone);
        return format.format(calendar.getTime());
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
    public static final CharSequence formatSameDayTime(long p0, long p1, int p2, int p3) {
        throw new droiduin.NotImplemented("android.text.format.DateUtils#formatSameDayTime(long,long,int,int)");
    }
    @Deprecated public static String getAMPMString(int p0) {
        throw new droiduin.NotImplemented("android.text.format.DateUtils#getAMPMString(int)");
    }
    @Deprecated public static String getDayOfWeekString(int p0, int p1) {
        throw new droiduin.NotImplemented("android.text.format.DateUtils#getDayOfWeekString(int,int)");
    }
    @Deprecated public static String getMonthString(int p0, int p1) {
        throw new droiduin.NotImplemented("android.text.format.DateUtils#getMonthString(int,int)");
    }
    public static CharSequence getRelativeDateTimeString(android.content.Context p0, long p1, long p2, long p3, int p4) {
        throw new droiduin.NotImplemented("android.text.format.DateUtils#getRelativeDateTimeString(android.content.Context,long,long,long,int)");
    }
    public static CharSequence getRelativeTimeSpanString(long p0) {
        return getRelativeTimeSpanString(p0, System.currentTimeMillis(), MINUTE_IN_MILLIS);
    }
    public static CharSequence getRelativeTimeSpanString(long p0, long p1, long p2) {
        return getRelativeTimeSpanString(p0, p1, p2, FORMAT_SHOW_DATE | FORMAT_SHOW_YEAR
                | FORMAT_ABBREV_MONTH);
    }
    public static CharSequence getRelativeTimeSpanString(long p0, long p1, long p2, int p3) {
        // libcore RelativeDateTimeFormatter's unit choice, with English wording (no ICU data).
        final long duration = Math.abs(p1 - p0);
        final boolean past = p1 >= p0;
        final boolean abbrev = (p3 & (FORMAT_ABBREV_RELATIVE | FORMAT_ABBREV_ALL)) != 0;
        if (duration < MINUTE_IN_MILLIS && p2 < MINUTE_IN_MILLIS) {
            return relative(duration / SECOND_IN_MILLIS, abbrev ? "sec." : "second", abbrev, past);
        } else if (duration < HOUR_IN_MILLIS && p2 < HOUR_IN_MILLIS) {
            return relative(duration / MINUTE_IN_MILLIS, abbrev ? "min." : "minute", abbrev, past);
        } else if (duration < DAY_IN_MILLIS && p2 < DAY_IN_MILLIS) {
            return relative(duration / HOUR_IN_MILLIS, abbrev ? "hr." : "hour", abbrev, past);
        } else if (duration < WEEK_IN_MILLIS && p2 < WEEK_IN_MILLIS) {
            java.time.ZoneId zone = java.time.ZoneId.systemDefault();
            long days = Math.abs(java.time.temporal.ChronoUnit.DAYS.between(
                    java.time.Instant.ofEpochMilli(p1).atZone(zone).toLocalDate(),
                    java.time.Instant.ofEpochMilli(p0).atZone(zone).toLocalDate()));
            if (days == 0) {
                return "Today";
            } else if (days == 1) {
                return past ? "Yesterday" : "Tomorrow";
            }
            return relative(days, "day", abbrev, past);
        } else if (p2 == WEEK_IN_MILLIS) {
            return relative(duration / WEEK_IN_MILLIS, abbrev ? "wk." : "week", abbrev, past);
        }
        java.time.ZonedDateTime t = java.time.Instant.ofEpochMilli(p0)
                .atZone(java.time.ZoneId.systemDefault());
        boolean sameYear = t.getYear() == java.time.Instant.ofEpochMilli(p1)
                .atZone(java.time.ZoneId.systemDefault()).getYear();
        String pattern = (p3 & FORMAT_NUMERIC_DATE) != 0 ? (sameYear ? "M/d" : "M/d/yyyy")
                : sameYear ? "MMM d" : "MMM d, yyyy";
        return java.time.format.DateTimeFormatter.ofPattern(pattern).format(t);
    }
    public static CharSequence getRelativeTimeSpanString(android.content.Context p0, long p1, boolean p2) {
        throw new droiduin.NotImplemented("android.text.format.DateUtils#getRelativeTimeSpanString(android.content.Context,long,boolean)");
    }
    public static CharSequence getRelativeTimeSpanString(android.content.Context p0, long p1) {
        throw new droiduin.NotImplemented("android.text.format.DateUtils#getRelativeTimeSpanString(android.content.Context,long)");
    }
    public static boolean isToday(long p0) {
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        return java.time.Instant.ofEpochMilli(p0).atZone(zone).toLocalDate()
                .equals(java.time.LocalDate.now(zone));
    }

    private static String relative(long count, String unit, boolean abbrev, boolean past) {
        String units = count == 1 || abbrev ? unit : unit + "s";
        return past ? count + " " + units + " ago" : "In " + count + " " + units;
    }

}
