package android.icu.text;

/**
 * ICU date format over {@link java.text.SimpleDateFormat}: the style factories use the JDK's
 * CLDR patterns, skeletons resolve through the JDK's CLDR skeleton matching (as
 * {@link android.text.format.DateFormat#getBestDateTimePattern}), and formatting, parsing,
 * the time zone, leniency and the capitalization context apply to {@code java.util.Date}
 * values. A formatter's ICU {@link android.icu.util.Calendar} (always Gregorian here) gives it
 * its time zone and week rules ({@link #setCalendar}).
 */
public abstract class DateFormat extends android.icu.text.UFormat {
    public static final String ABBR_GENERIC_TZ = "v";
    public static final String ABBR_MONTH = "MMM";
    public static final String ABBR_MONTH_DAY = "MMMd";
    public static final String ABBR_MONTH_WEEKDAY_DAY = "MMMEd";
    public static final String ABBR_QUARTER = "QQQ";
    public static final String ABBR_SPECIFIC_TZ = "z";
    public static final String ABBR_UTC_TZ = "ZZZZ";
    public static final String ABBR_WEEKDAY = "E";
    public static final int AM_PM_FIELD = 14;
    public static final int AM_PM_MIDNIGHT_NOON_FIELD = 35;
    public static final int DATE_FIELD = 3;
    public static final String DAY = "d";
    public static final int DAY_OF_WEEK_FIELD = 9;
    public static final int DAY_OF_WEEK_IN_MONTH_FIELD = 11;
    public static final int DAY_OF_YEAR_FIELD = 10;
    public static final int DEFAULT = 2;
    public static final int DOW_LOCAL_FIELD = 19;
    public static final int ERA_FIELD = 0;
    public static final int EXTENDED_YEAR_FIELD = 20;
    public static final int FLEXIBLE_DAY_PERIOD_FIELD = 36;
    public static final int FRACTIONAL_SECOND_FIELD = 8;
    public static final int FULL = 0;
    public static final String GENERIC_TZ = "vvvv";
    public static final String HOUR = "j";
    public static final int HOUR0_FIELD = 16;
    public static final int HOUR1_FIELD = 15;
    public static final String HOUR24 = "H";
    public static final String HOUR24_MINUTE = "Hm";
    public static final String HOUR24_MINUTE_SECOND = "Hms";
    public static final String HOUR_MINUTE = "jm";
    public static final String HOUR_MINUTE_SECOND = "jms";
    public static final int HOUR_OF_DAY0_FIELD = 5;
    public static final int HOUR_OF_DAY1_FIELD = 4;
    public static final int JULIAN_DAY_FIELD = 21;
    public static final String LOCATION_TZ = "VVVV";
    public static final int LONG = 1;
    public static final int MEDIUM = 2;
    public static final int MILLISECONDS_IN_DAY_FIELD = 22;
    public static final int MILLISECOND_FIELD = 8;
    public static final String MINUTE = "m";
    public static final int MINUTE_FIELD = 6;
    public static final String MINUTE_SECOND = "ms";
    public static final String MONTH = "MMMM";
    public static final String MONTH_DAY = "MMMMd";
    public static final int MONTH_FIELD = 2;
    public static final String MONTH_WEEKDAY_DAY = "MMMMEEEEd";
    public static final int NONE = -1;
    public static final String NUM_MONTH = "M";
    public static final String NUM_MONTH_DAY = "Md";
    public static final String NUM_MONTH_WEEKDAY_DAY = "MEd";
    public static final String QUARTER = "QQQQ";
    public static final int QUARTER_FIELD = 27;
    public static final int RELATIVE = 128;
    public static final int RELATIVE_DEFAULT = 130;
    public static final int RELATIVE_FULL = 128;
    public static final int RELATIVE_LONG = 129;
    public static final int RELATIVE_MEDIUM = 130;
    public static final int RELATIVE_SHORT = 131;
    public static final String SECOND = "s";
    public static final int SECOND_FIELD = 7;
    public static final int SHORT = 3;
    public static final String SPECIFIC_TZ = "zzzz";
    public static final int STANDALONE_DAY_FIELD = 25;
    public static final int STANDALONE_MONTH_FIELD = 26;
    public static final int STANDALONE_QUARTER_FIELD = 28;
    public static final int TIMEZONE_FIELD = 17;
    public static final int TIMEZONE_GENERIC_FIELD = 24;
    public static final int TIMEZONE_ISO_FIELD = 32;
    public static final int TIMEZONE_ISO_LOCAL_FIELD = 33;
    public static final int TIMEZONE_LOCALIZED_GMT_OFFSET_FIELD = 31;
    public static final int TIMEZONE_RFC_FIELD = 23;
    public static final int TIMEZONE_SPECIAL_FIELD = 29;
    public static final String WEEKDAY = "EEEE";
    public static final int WEEK_OF_MONTH_FIELD = 13;
    public static final int WEEK_OF_YEAR_FIELD = 12;
    public static final String YEAR = "y";
    public static final String YEAR_ABBR_MONTH = "yMMM";
    public static final String YEAR_ABBR_MONTH_DAY = "yMMMd";
    public static final String YEAR_ABBR_MONTH_WEEKDAY_DAY = "yMMMEd";
    public static final String YEAR_ABBR_QUARTER = "yQQQ";
    public static final int YEAR_FIELD = 1;
    public static final String YEAR_MONTH = "yMMMM";
    public static final String YEAR_MONTH_DAY = "yMMMMd";
    public static final String YEAR_MONTH_WEEKDAY_DAY = "yMMMMEEEEd";
    public static final int YEAR_NAME_FIELD = 30;
    public static final String YEAR_NUM_MONTH = "yM";
    public static final String YEAR_NUM_MONTH_DAY = "yMd";
    public static final String YEAR_NUM_MONTH_WEEKDAY_DAY = "yMEd";
    public static final String YEAR_QUARTER = "yQQQQ";
    public static final int YEAR_WOY_FIELD = 18;
    protected android.icu.util.Calendar calendar;
    protected android.icu.text.NumberFormat numberFormat;
    protected DateFormat() {
    }
    public final StringBuffer format(Object p0, StringBuffer p1, java.text.FieldPosition p2) {
        if (p0 instanceof android.icu.util.Calendar c) {
            return format(c, p1, p2);
        } else if (p0 instanceof java.util.Date d) {
            return format(d, p1, p2);
        } else if (p0 instanceof Number n) {
            return format(new java.util.Date(n.longValue()), p1, p2);
        }
        throw new IllegalArgumentException("Cannot format given Object ("
                + p0.getClass().getName() + ") as a Date");
    }
    public abstract StringBuffer format(android.icu.util.Calendar p0, StringBuffer p1, java.text.FieldPosition p2);
    public StringBuffer format(java.util.Date p0, StringBuffer p1, java.text.FieldPosition p2) {
        String text = jdk("format(java.util.Date,StringBuffer,FieldPosition)")
                .format(p0, new StringBuffer(), p2).toString();
        if (!text.isEmpty() && mCapitalization != null
                && mCapitalization != DisplayContext.CAPITALIZATION_NONE
                && mCapitalization != DisplayContext.CAPITALIZATION_FOR_MIDDLE_OF_SENTENCE) {
            // ICU titlecases the first word per locale data; the first letter covers the
            // languages whose month and day names are lowercase.
            int first = text.codePointAt(0);
            text = new StringBuilder().appendCodePoint(Character.toTitleCase(first))
                    .append(text, Character.charCount(first), text.length()).toString();
        }
        return p1.append(text);
    }
    public final String format(java.util.Date p0) {
        return format(p0, new StringBuffer(64), new java.text.FieldPosition(0)).toString();
    }
    public static java.util.Locale[] getAvailableLocales() {
        return java.text.DateFormat.getAvailableLocales();
    }
    public boolean getBooleanAttribute(android.icu.text.DateFormat.BooleanAttribute p0) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getBooleanAttribute(android.icu.text.DateFormat.BooleanAttribute)");
    }
    /**
     * The calendar {@link #setCalendar} gave, else a Gregorian calendar in the formatter's
     * time zone.
     */
    public android.icu.util.Calendar getCalendar() {
        if (calendar == null) {
            calendar = android.icu.util.Calendar.getInstance(android.icu.util.TimeZone
                    .getTimeZone(jdk("getCalendar()").getTimeZone().getID()));
        }
        return calendar;
    }
    public android.icu.text.DisplayContext getContext(android.icu.text.DisplayContext.Type p0) {
        return switch (p0) {
            case CAPITALIZATION -> mCapitalization == null ? DisplayContext.CAPITALIZATION_NONE
                    : mCapitalization;
            case DIALECT_HANDLING -> DisplayContext.STANDARD_NAMES;
            case DISPLAY_LENGTH -> DisplayContext.LENGTH_FULL;
            case SUBSTITUTE_HANDLING -> DisplayContext.SUBSTITUTE;
        };
    }
    public static final android.icu.text.DateFormat getDateInstance() {
        return of(java.text.DateFormat.getDateInstance(DEFAULT, java.util.Locale.getDefault(java.util.Locale.Category.FORMAT)));
    }
    public static final android.icu.text.DateFormat getDateInstance(int p0) {
        return of(java.text.DateFormat.getDateInstance(style(p0), java.util.Locale.getDefault(java.util.Locale.Category.FORMAT)));
    }
    public static final android.icu.text.DateFormat getDateInstance(int p0, java.util.Locale p1) {
        return of(java.text.DateFormat.getDateInstance(style(p0), p1));
    }
    public static final android.icu.text.DateFormat getDateInstance(int p0, android.icu.util.ULocale p1) {
        return of(java.text.DateFormat.getDateInstance(style(p0), p1.toLocale()));
    }
    public static final android.icu.text.DateFormat getDateInstance(android.icu.util.Calendar p0, int p1, java.util.Locale p2) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getDateInstance(android.icu.util.Calendar,int,java.util.Locale)");
    }
    public static final android.icu.text.DateFormat getDateInstance(android.icu.util.Calendar p0, int p1, android.icu.util.ULocale p2) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getDateInstance(android.icu.util.Calendar,int,android.icu.util.ULocale)");
    }
    public static final android.icu.text.DateFormat getDateInstance(android.icu.util.Calendar p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getDateInstance(android.icu.util.Calendar,int)");
    }
    public static final android.icu.text.DateFormat getDateTimeInstance() {
        return of(java.text.DateFormat.getDateTimeInstance(DEFAULT, DEFAULT, java.util.Locale.getDefault(java.util.Locale.Category.FORMAT)));
    }
    public static final android.icu.text.DateFormat getDateTimeInstance(int p0, int p1) {
        return of(java.text.DateFormat.getDateTimeInstance(style(p0), style(p1), java.util.Locale.getDefault(java.util.Locale.Category.FORMAT)));
    }
    public static final android.icu.text.DateFormat getDateTimeInstance(int p0, int p1, java.util.Locale p2) {
        return of(java.text.DateFormat.getDateTimeInstance(style(p0), style(p1), p2));
    }
    public static final android.icu.text.DateFormat getDateTimeInstance(int p0, int p1, android.icu.util.ULocale p2) {
        return of(java.text.DateFormat.getDateTimeInstance(style(p0), style(p1), p2.toLocale()));
    }
    public static final android.icu.text.DateFormat getDateTimeInstance(android.icu.util.Calendar p0, int p1, int p2, java.util.Locale p3) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getDateTimeInstance(android.icu.util.Calendar,int,int,java.util.Locale)");
    }
    public static final android.icu.text.DateFormat getDateTimeInstance(android.icu.util.Calendar p0, int p1, int p2, android.icu.util.ULocale p3) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getDateTimeInstance(android.icu.util.Calendar,int,int,android.icu.util.ULocale)");
    }
    public static final android.icu.text.DateFormat getDateTimeInstance(android.icu.util.Calendar p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getDateTimeInstance(android.icu.util.Calendar,int,int)");
    }
    public static final android.icu.text.DateFormat getInstance() {
        return of(java.text.DateFormat.getDateTimeInstance(SHORT, SHORT, java.util.Locale.getDefault(java.util.Locale.Category.FORMAT)));
    }
    public static final android.icu.text.DateFormat getInstance(android.icu.util.Calendar p0, java.util.Locale p1) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getInstance(android.icu.util.Calendar,java.util.Locale)");
    }
    public static final android.icu.text.DateFormat getInstance(android.icu.util.Calendar p0, android.icu.util.ULocale p1) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getInstance(android.icu.util.Calendar,android.icu.util.ULocale)");
    }
    public static final android.icu.text.DateFormat getInstance(android.icu.util.Calendar p0) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getInstance(android.icu.util.Calendar)");
    }
    public static final android.icu.text.DateFormat getInstanceForSkeleton(String p0) {
        return new SimpleDateFormat(android.text.format.DateFormat.bestIcuPattern(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT), p0), java.util.Locale.getDefault(java.util.Locale.Category.FORMAT));
    }
    public static final android.icu.text.DateFormat getInstanceForSkeleton(String p0, java.util.Locale p1) {
        return new SimpleDateFormat(android.text.format.DateFormat.bestIcuPattern(p1, p0), p1);
    }
    public static final android.icu.text.DateFormat getInstanceForSkeleton(String p0, android.icu.util.ULocale p1) {
        return getInstanceForSkeleton(p0, p1.toLocale());
    }
    /** As ICU: the skeleton's best pattern for the locale, formatting with {@code p0}. */
    public static final android.icu.text.DateFormat getInstanceForSkeleton(android.icu.util.Calendar p0, String p1, java.util.Locale p2) {
        android.icu.text.DateFormat format = getInstanceForSkeleton(p1, p2);
        format.setCalendar(p0);
        return format;
    }
    public static final android.icu.text.DateFormat getInstanceForSkeleton(android.icu.util.Calendar p0, String p1, android.icu.util.ULocale p2) {
        return getInstanceForSkeleton(p0, p1, p2.toLocale());
    }
    public android.icu.text.NumberFormat getNumberFormat() {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getNumberFormat()");
    }
    public static final android.icu.text.DateFormat getPatternInstance(String p0) {
        return getInstanceForSkeleton(p0);
    }
    public static final android.icu.text.DateFormat getPatternInstance(String p0, java.util.Locale p1) {
        return getInstanceForSkeleton(p0, p1);
    }
    public static final android.icu.text.DateFormat getPatternInstance(String p0, android.icu.util.ULocale p1) {
        return getInstanceForSkeleton(p0, p1.toLocale());
    }
    public static final android.icu.text.DateFormat getPatternInstance(android.icu.util.Calendar p0, String p1, java.util.Locale p2) {
        return getInstanceForSkeleton(p0, p1, p2);
    }
    public static final android.icu.text.DateFormat getPatternInstance(android.icu.util.Calendar p0, String p1, android.icu.util.ULocale p2) {
        return getInstanceForSkeleton(p0, p1, p2.toLocale());
    }
    public static final android.icu.text.DateFormat getTimeInstance() {
        return of(java.text.DateFormat.getTimeInstance(DEFAULT, java.util.Locale.getDefault(java.util.Locale.Category.FORMAT)));
    }
    public static final android.icu.text.DateFormat getTimeInstance(int p0) {
        return of(java.text.DateFormat.getTimeInstance(style(p0), java.util.Locale.getDefault(java.util.Locale.Category.FORMAT)));
    }
    public static final android.icu.text.DateFormat getTimeInstance(int p0, java.util.Locale p1) {
        return of(java.text.DateFormat.getTimeInstance(style(p0), p1));
    }
    public static final android.icu.text.DateFormat getTimeInstance(int p0, android.icu.util.ULocale p1) {
        return of(java.text.DateFormat.getTimeInstance(style(p0), p1.toLocale()));
    }
    public static final android.icu.text.DateFormat getTimeInstance(android.icu.util.Calendar p0, int p1, java.util.Locale p2) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getTimeInstance(android.icu.util.Calendar,int,java.util.Locale)");
    }
    public static final android.icu.text.DateFormat getTimeInstance(android.icu.util.Calendar p0, int p1, android.icu.util.ULocale p2) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getTimeInstance(android.icu.util.Calendar,int,android.icu.util.ULocale)");
    }
    public static final android.icu.text.DateFormat getTimeInstance(android.icu.util.Calendar p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#getTimeInstance(android.icu.util.Calendar,int)");
    }
    public android.icu.util.TimeZone getTimeZone() {
        return android.icu.util.TimeZone.getTimeZone(
                jdk("getTimeZone()").getTimeZone().getID());
    }
    public boolean isCalendarLenient() {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#isCalendarLenient()");
    }
    public boolean isLenient() {
        return jdk("isLenient()").isLenient();
    }
    public java.util.Date parse(String p0) throws java.text.ParseException {
        java.text.ParsePosition pos = new java.text.ParsePosition(0);
        java.util.Date result = parse(p0, pos);
        if (pos.getIndex() == 0) {
            throw new java.text.ParseException("Unparseable date: \"" + p0 + '"',
                    pos.getErrorIndex());
        }
        return result;
    }
    public abstract void parse(String p0, android.icu.util.Calendar p1, java.text.ParsePosition p2);
    public java.util.Date parse(String p0, java.text.ParsePosition p1) {
        return jdk("parse(String,ParsePosition)").parse(p0, p1);
    }
    public Object parseObject(String p0, java.text.ParsePosition p1) {
        return parse(p0, p1);
    }
    public android.icu.text.DateFormat setBooleanAttribute(android.icu.text.DateFormat.BooleanAttribute p0, boolean p1) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#setBooleanAttribute(android.icu.text.DateFormat.BooleanAttribute,boolean)");
    }
    /** Formats with {@code p0}'s time zone and week rules from now on (ICU keeps the calendar). */
    public void setCalendar(android.icu.util.Calendar p0) {
        java.text.SimpleDateFormat jdk = jdk("setCalendar(Calendar)");
        java.util.Calendar c = (java.util.Calendar) jdk.getCalendar().clone();
        c.setTimeZone(java.util.TimeZone.getTimeZone(p0.getTimeZone().getID()));
        c.setFirstDayOfWeek(p0.getFirstDayOfWeek());
        c.setMinimalDaysInFirstWeek(p0.getMinimalDaysInFirstWeek());
        jdk.setCalendar(c);
        jdk.setTimeZone(c.getTimeZone());
        calendar = p0;
    }
    public void setCalendarLenient(boolean p0) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#setCalendarLenient(boolean)");
    }
    public void setContext(android.icu.text.DisplayContext p0) {
        if (p0.type() == DisplayContext.Type.CAPITALIZATION) {
            mCapitalization = p0;
        }
    }
    public void setLenient(boolean p0) {
        jdk("setLenient(boolean)").setLenient(p0);
    }
    public void setNumberFormat(android.icu.text.NumberFormat p0) {
        throw new droiduin.NotImplemented("android.icu.text.DateFormat#setNumberFormat(android.icu.text.NumberFormat)");
    }
    public void setTimeZone(android.icu.util.TimeZone p0) {
        jdk("setTimeZone(TimeZone)").setTimeZone(java.util.TimeZone.getTimeZone(p0.getID()));
        if (calendar != null) {
            calendar.setTimeZone(p0);
        }
    }
    public enum BooleanAttribute {
        PARSE_ALLOW_NUMERIC, PARSE_ALLOW_WHITESPACE, PARSE_MULTIPLE_PATTERNS_FOR_MATCH, PARSE_PARTIAL_LITERAL_MATCH;
    }
    public static class Field extends java.text.Format.Field {
        public static final android.icu.text.DateFormat.Field AM_PM = null;
        public static final android.icu.text.DateFormat.Field AM_PM_MIDNIGHT_NOON = null;
        public static final android.icu.text.DateFormat.Field DAY_OF_MONTH = null;
        public static final android.icu.text.DateFormat.Field DAY_OF_WEEK = null;
        public static final android.icu.text.DateFormat.Field DAY_OF_WEEK_IN_MONTH = null;
        public static final android.icu.text.DateFormat.Field DAY_OF_YEAR = null;
        public static final android.icu.text.DateFormat.Field DOW_LOCAL = null;
        public static final android.icu.text.DateFormat.Field ERA = null;
        public static final android.icu.text.DateFormat.Field EXTENDED_YEAR = null;
        public static final android.icu.text.DateFormat.Field FLEXIBLE_DAY_PERIOD = null;
        public static final android.icu.text.DateFormat.Field HOUR0 = null;
        public static final android.icu.text.DateFormat.Field HOUR1 = null;
        public static final android.icu.text.DateFormat.Field HOUR_OF_DAY0 = null;
        public static final android.icu.text.DateFormat.Field HOUR_OF_DAY1 = null;
        public static final android.icu.text.DateFormat.Field JULIAN_DAY = null;
        public static final android.icu.text.DateFormat.Field MILLISECOND = null;
        public static final android.icu.text.DateFormat.Field MILLISECONDS_IN_DAY = null;
        public static final android.icu.text.DateFormat.Field MINUTE = null;
        public static final android.icu.text.DateFormat.Field MONTH = null;
        public static final android.icu.text.DateFormat.Field QUARTER = null;
        public static final android.icu.text.DateFormat.Field SECOND = null;
        public static final android.icu.text.DateFormat.Field TIME_ZONE = null;
        public static final android.icu.text.DateFormat.Field WEEK_OF_MONTH = null;
        public static final android.icu.text.DateFormat.Field WEEK_OF_YEAR = null;
        public static final android.icu.text.DateFormat.Field YEAR = null;
        public static final android.icu.text.DateFormat.Field YEAR_WOY = null;
        protected Field(String p0, int p1) {
            super(droiduin.NotImplemented.<String>fail("android.icu.text.DateFormat.Field#<init>(java.lang.String,int)"));
            throw new droiduin.NotImplemented("android.icu.text.DateFormat.Field#<init>(java.lang.String,int)");
        }
        public int getCalendarField() {
            throw new droiduin.NotImplemented("android.icu.text.DateFormat.Field#getCalendarField()");
        }
        public static android.icu.text.DateFormat.Field ofCalendarField(int p0) {
            throw new droiduin.NotImplemented("android.icu.text.DateFormat.Field#ofCalendarField(int)");
        }
    }
    public enum HourCycle {
        HOUR_CYCLE_11, HOUR_CYCLE_12, HOUR_CYCLE_23, HOUR_CYCLE_24;
    }

    /** The JDK format behind this one, or null for formats it did not create. */
    java.text.SimpleDateFormat mJdk;
    private DisplayContext mCapitalization;

    /** {@link #mJdk}, which {@code member} needs. */
    final java.text.SimpleDateFormat jdk(String member) {
        if (mJdk == null) {
            throw new droiduin.NotImplemented("android.icu.text.DateFormat#" + member);
        }
        return mJdk;
    }

    /** ICU's style with its relative flag dropped (relative dates are not implemented). */
    private static int style(int style) {
        return style & ~RELATIVE;
    }

    private static DateFormat of(java.text.DateFormat jdk) {
        return new SimpleDateFormat((java.text.SimpleDateFormat) jdk);
    }

    @Override
    public Object clone() {
        DateFormat other = (DateFormat) super.clone();
        if (mJdk != null) {
            other.mJdk = (java.text.SimpleDateFormat) mJdk.clone();
        }
        return other;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof DateFormat other && getClass() == other.getClass()
                && java.util.Objects.equals(mJdk, other.mJdk)
                && mCapitalization == other.mCapitalization;
    }

    @Override
    public int hashCode() {
        return mJdk == null ? 0 : mJdk.hashCode();
    }
}
