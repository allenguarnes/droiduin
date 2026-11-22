package android.icu.text;

/**
 * ICU's pattern generator over the JDK's CLDR skeleton matching (as
 * {@link android.text.format.DateFormat#getBestDateTimePattern}): best patterns per locale,
 * the default hour cycle and the decimal separator. Adding patterns, skeleton analysis,
 * field replacement, append items and date-time combining patterns are not implemented.
 */
public class DateTimePatternGenerator implements java.lang.Cloneable, android.icu.util.Freezable<android.icu.text.DateTimePatternGenerator> {
    public static final int DAY = 7;
    public static final int DAYPERIOD = 10;
    public static final int DAY_OF_WEEK_IN_MONTH = 9;
    public static final int DAY_OF_YEAR = 8;
    public static final int ERA = 0;
    public static final int FRACTIONAL_SECOND = 14;
    public static final int HOUR = 11;
    public static final int MATCH_ALL_FIELDS_LENGTH = 65535;
    public static final int MATCH_HOUR_FIELD_LENGTH = 2048;
    public static final int MATCH_NO_OPTIONS = 0;
    public static final int MINUTE = 12;
    public static final int MONTH = 3;
    public static final int QUARTER = 2;
    public static final int SECOND = 13;
    public static final int WEEKDAY = 6;
    public static final int WEEK_OF_MONTH = 5;
    public static final int WEEK_OF_YEAR = 4;
    public static final int YEAR = 1;
    public static final int ZONE = 15;
    protected DateTimePatternGenerator() {
        this(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT));
    }

    DateTimePatternGenerator(java.util.Locale locale) {
        mLocale = locale;
    }
    public android.icu.text.DateTimePatternGenerator addPattern(String p0, boolean p1, android.icu.text.DateTimePatternGenerator.PatternInfo p2) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#addPattern(java.lang.String,boolean,android.icu.text.DateTimePatternGenerator.PatternInfo)");
    }
    public Object clone() {
        try {
            DateTimePatternGenerator other = (DateTimePatternGenerator) super.clone();
            other.mFrozen = false;
            return other;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
    public android.icu.text.DateTimePatternGenerator cloneAsThawed() {
        return (DateTimePatternGenerator) clone();
    }
    public android.icu.text.DateTimePatternGenerator freeze() {
        mFrozen = true;
        return this;
    }
    public String getAppendItemFormat(int p0) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#getAppendItemFormat(int)");
    }
    public String getAppendItemName(int p0) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#getAppendItemName(int)");
    }
    public String getBaseSkeleton(String p0) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#getBaseSkeleton(java.lang.String)");
    }
    public java.util.Set<java.lang.String> getBaseSkeletons(java.util.Set<java.lang.String> p0) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#getBaseSkeletons(java.util.Set)");
    }
    public String getBestPattern(String skeleton) {
        return android.text.format.DateFormat.bestIcuPattern(mLocale, skeleton);
    }
    /** As {@link #getBestPattern(String)}: the field-length options are not applied. */
    public String getBestPattern(String skeleton, int options) {
        return getBestPattern(skeleton);
    }
    public String getDateTimeFormat() {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#getDateTimeFormat()");
    }
    public String getDateTimeFormat(int p0) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#getDateTimeFormat(int)");
    }
    public String getDecimal() {
        return String.valueOf(java.text.DecimalFormatSymbols.getInstance(mLocale)
                .getDecimalSeparator());
    }
    /** From the locale's short time pattern (and its {@code hc} keyword, as the JDK). */
    public android.icu.text.DateFormat.HourCycle getDefaultHourCycle() {
        String pattern = java.time.format.DateTimeFormatterBuilder.getLocalizedDateTimePattern(
                null, java.time.format.FormatStyle.SHORT, java.time.chrono.IsoChronology.INSTANCE,
                mLocale);
        boolean quoted = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\'') {
                quoted = !quoted;
            } else if (!quoted) {
                switch (c) {
                    case 'h':
                        return DateFormat.HourCycle.HOUR_CYCLE_12;
                    case 'H':
                        return DateFormat.HourCycle.HOUR_CYCLE_23;
                    case 'K':
                        return DateFormat.HourCycle.HOUR_CYCLE_11;
                    case 'k':
                        return DateFormat.HourCycle.HOUR_CYCLE_24;
                    default:
                        break;
                }
            }
        }
        return DateFormat.HourCycle.HOUR_CYCLE_23;
    }
    public static android.icu.text.DateTimePatternGenerator getEmptyInstance() {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#getEmptyInstance()");
    }
    public String getFieldDisplayName(int p0, android.icu.text.DateTimePatternGenerator.DisplayWidth p1) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#getFieldDisplayName(int,android.icu.text.DateTimePatternGenerator.DisplayWidth)");
    }
    public static android.icu.text.DateTimePatternGenerator getInstance() {
        return new DateTimePatternGenerator(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT));
    }
    public static android.icu.text.DateTimePatternGenerator getInstance(android.icu.util.ULocale p0) {
        return new DateTimePatternGenerator(p0.toLocale());
    }
    public static android.icu.text.DateTimePatternGenerator getInstance(java.util.Locale p0) {
        return new DateTimePatternGenerator(p0);
    }
    public String getSkeleton(String p0) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#getSkeleton(java.lang.String)");
    }
    public java.util.Map<java.lang.String, java.lang.String> getSkeletons(java.util.Map<java.lang.String, java.lang.String> p0) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#getSkeletons(java.util.Map)");
    }
    public boolean isFrozen() {
        return mFrozen;
    }
    public String replaceFieldTypes(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#replaceFieldTypes(java.lang.String,java.lang.String)");
    }
    public String replaceFieldTypes(String p0, String p1, int p2) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#replaceFieldTypes(java.lang.String,java.lang.String,int)");
    }
    public void setAppendItemFormat(int p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#setAppendItemFormat(int,java.lang.String)");
    }
    public void setAppendItemName(int p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#setAppendItemName(int,java.lang.String)");
    }
    public void setDateTimeFormat(String p0) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#setDateTimeFormat(java.lang.String)");
    }
    public void setDateTimeFormat(int p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#setDateTimeFormat(int,java.lang.String)");
    }
    public void setDecimal(String p0) {
        throw new droiduin.NotImplemented("android.icu.text.DateTimePatternGenerator#setDecimal(java.lang.String)");
    }
    public enum DisplayWidth {
        ABBREVIATED, NARROW, WIDE;
    }
    public static final class PatternInfo {
        public static final int BASE_CONFLICT = 1;
        public static final int CONFLICT = 2;
        public static final int OK = 0;
        public String conflictingPattern;
        public int status;
        public PatternInfo() {
        }
    }

    private final java.util.Locale mLocale;
    private boolean mFrozen;
}
