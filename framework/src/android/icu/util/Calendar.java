package android.icu.util;

/**
 * ICU calendar over a {@link java.util.GregorianCalendar} (the JDK's CLDR week data): every
 * instance is a {@link GregorianCalendar} (no locale calendar systems), fields 0..16 map to
 * the JDK's, and the ICU-only fields (extended year, week year, local day of week, Julian day,
 * milliseconds in day, ordinal month) are derived on read. The subclass hooks (handle*,
 * computeFields, resolveFields...) and calendar formats are not implemented.
 */
public abstract class Calendar implements java.lang.Cloneable, java.lang.Comparable<android.icu.util.Calendar>, java.io.Serializable {
    public static final int AM = 0;
    public static final int AM_PM = 9;
    public static final int APRIL = 3;
    public static final int AUGUST = 7;
    public static final int DATE = 5;
    public static final int DAY_OF_MONTH = 5;
    public static final int DAY_OF_WEEK = 7;
    public static final int DAY_OF_WEEK_IN_MONTH = 8;
    public static final int DAY_OF_YEAR = 6;
    public static final int DECEMBER = 11;
    public static final int DOW_LOCAL = 18;
    public static final int DST_OFFSET = 16;
    protected static final int EPOCH_JULIAN_DAY = 2440588;
    public static final int ERA = 0;
    public static final int EXTENDED_YEAR = 19;
    public static final int FEBRUARY = 1;
    public static final int FRIDAY = 6;
    protected static final int GREATEST_MINIMUM = 1;
    public static final int HOUR = 10;
    public static final int HOUR_OF_DAY = 11;
    protected static final int INTERNALLY_SET = 1;
    public static final int IS_LEAP_MONTH = 22;
    public static final int JANUARY = 0;
    protected static final int JAN_1_1_JULIAN_DAY = 1721426;
    public static final int JULIAN_DAY = 20;
    public static final int JULY = 6;
    public static final int JUNE = 5;
    protected static final int LEAST_MAXIMUM = 2;
    public static final int MARCH = 2;
    protected static final int MAXIMUM = 3;
    protected static final java.util.Date MAX_DATE = null;
    @Deprecated protected static final int MAX_FIELD_COUNT = 32;
    protected static final int MAX_JULIAN = 2130706432;
    protected static final long MAX_MILLIS = 183882168921600000L;
    public static final int MAY = 4;
    public static final int MILLISECOND = 14;
    public static final int MILLISECONDS_IN_DAY = 21;
    protected static final int MINIMUM = 0;
    protected static final int MINIMUM_USER_STAMP = 2;
    public static final int MINUTE = 12;
    protected static final java.util.Date MIN_DATE = null;
    protected static final int MIN_JULIAN = -2130706432;
    protected static final long MIN_MILLIS = -184303902528000000L;
    public static final int MONDAY = 2;
    public static final int MONTH = 2;
    public static final int NOVEMBER = 10;
    public static final int OCTOBER = 9;
    protected static final long ONE_DAY = 86400000L;
    protected static final int ONE_HOUR = 3600000;
    protected static final int ONE_MINUTE = 60000;
    protected static final int ONE_SECOND = 1000;
    protected static final long ONE_WEEK = 604800000L;
    public static final int ORDINAL_MONTH = 23;
    public static final int PM = 1;
    protected static final int RESOLVE_REMAP = 32;
    public static final int SATURDAY = 7;
    public static final int SECOND = 13;
    public static final int SEPTEMBER = 8;
    public static final int SUNDAY = 1;
    public static final int THURSDAY = 5;
    public static final int TUESDAY = 3;
    public static final int UNDECIMBER = 12;
    protected static final int UNSET = 0;
    public static final int WALLTIME_FIRST = 1;
    public static final int WALLTIME_LAST = 0;
    public static final int WALLTIME_NEXT_VALID = 2;
    public static final int WEDNESDAY = 4;
    public static final int WEEK_OF_MONTH = 4;
    public static final int WEEK_OF_YEAR = 3;
    public static final int YEAR = 1;
    public static final int YEAR_WOY = 17;
    public static final int ZONE_OFFSET = 15;
    protected Calendar() {
        this(TimeZone.getDefault(), java.util.Locale.getDefault(java.util.Locale.Category.FORMAT));
    }
    protected Calendar(android.icu.util.TimeZone zone, java.util.Locale locale) {
        mZone = zone;
        mJdk = new java.util.GregorianCalendar(JdkTimeZone.toJdk(zone), locale);
    }
    protected Calendar(android.icu.util.TimeZone zone, android.icu.util.ULocale locale) {
        this(zone, locale.toLocale());
    }
    public void add(int field, int amount) {
        mJdk.add(jdkField(field), amount);
    }
    public boolean after(Object when) {
        return when instanceof Calendar c && getTimeInMillis() > c.getTimeInMillis();
    }
    public boolean before(Object when) {
        return when instanceof Calendar c && getTimeInMillis() < c.getTimeInMillis();
    }
    public final void clear() {
        mJdk.clear();
    }
    public final void clear(int field) {
        mJdk.clear(jdkField(field));
    }
    public Object clone() {
        try {
            Calendar other = (Calendar) super.clone();
            other.mJdk = (java.util.Calendar) mJdk.clone();
            return other;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
    public int compareTo(android.icu.util.Calendar that) {
        return Long.compare(getTimeInMillis(), that.getTimeInMillis());
    }
    protected void complete() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#complete()");
    }
    protected void computeFields() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#computeFields()");
    }
    protected final void computeGregorianFields(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#computeGregorianFields(int)");
    }
    protected int computeGregorianMonthStart(int p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#computeGregorianMonthStart(int,int)");
    }
    protected int computeJulianDay() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#computeJulianDay()");
    }
    @Deprecated protected int computeMillisInDay() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#computeMillisInDay()");
    }
    protected void computeTime() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#computeTime()");
    }
    @Deprecated protected int computeZoneOffset(long p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#computeZoneOffset(long,int)");
    }
    public int fieldDifference(java.util.Date p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#fieldDifference(java.util.Date,int)");
    }
    protected String fieldName(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#fieldName(int)");
    }
    protected static final long floorDivide(long p0, long p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#floorDivide(long,long)");
    }
    protected static final int floorDivide(int p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#floorDivide(int,int)");
    }
    protected static final int floorDivide(int p0, int p1, int[] p2) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#floorDivide(int,int,int[])");
    }
    protected static final int floorDivide(long p0, int p1, int[] p2) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#floorDivide(long,int,int[])");
    }
    public final int get(int field) {
        switch (field) {
            case EXTENDED_YEAR: {
                int year = mJdk.get(java.util.Calendar.YEAR);
                return mJdk.get(java.util.Calendar.ERA) == java.util.GregorianCalendar.AD
                        ? year : 1 - year;
            }
            case YEAR_WOY:
                return mJdk.getWeekYear();
            case DOW_LOCAL:
                return (mJdk.get(java.util.Calendar.DAY_OF_WEEK) - mJdk.getFirstDayOfWeek() + 7)
                        % 7 + 1;
            case JULIAN_DAY:
                return (int) Math.floorDiv(localMillis(), ONE_DAY) + EPOCH_JULIAN_DAY;
            case MILLISECONDS_IN_DAY:
                return (int) Math.floorMod(localMillis(), ONE_DAY);
            case IS_LEAP_MONTH:
                return 0;
            case ORDINAL_MONTH:
                return mJdk.get(java.util.Calendar.MONTH);
            default:
                return mJdk.get(jdkField(field));
        }
    }
    public int getActualMaximum(int field) {
        return mJdk.getActualMaximum(jdkField(field));
    }
    public int getActualMinimum(int field) {
        return mJdk.getActualMinimum(jdkField(field));
    }
    public static java.util.Locale[] getAvailableLocales() {
        return java.util.Calendar.getAvailableLocales();
    }
    public android.icu.text.DateFormat getDateTimeFormat(int p0, int p1, java.util.Locale p2) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getDateTimeFormat(int,int,java.util.Locale)");
    }
    public android.icu.text.DateFormat getDateTimeFormat(int p0, int p1, android.icu.util.ULocale p2) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getDateTimeFormat(int,int,android.icu.util.ULocale)");
    }
    public String getDisplayName(java.util.Locale p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getDisplayName(java.util.Locale)");
    }
    public String getDisplayName(android.icu.util.ULocale p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getDisplayName(android.icu.util.ULocale)");
    }
    public final int getFieldCount() {
        return ORDINAL_MONTH + 1;
    }
    protected int[][][] getFieldResolutionTable() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getFieldResolutionTable()");
    }
    public int getFirstDayOfWeek() {
        return mJdk.getFirstDayOfWeek();
    }
    public final int getGreatestMinimum(int field) {
        return mJdk.getGreatestMinimum(jdkField(field));
    }
    protected final int getGregorianDayOfMonth() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getGregorianDayOfMonth()");
    }
    protected final int getGregorianDayOfYear() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getGregorianDayOfYear()");
    }
    protected final int getGregorianMonth() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getGregorianMonth()");
    }
    protected final int getGregorianYear() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getGregorianYear()");
    }
    public static android.icu.util.Calendar getInstance() {
        return new GregorianCalendar(TimeZone.getDefault(), java.util.Locale.getDefault(java.util.Locale.Category.FORMAT));
    }
    public static android.icu.util.Calendar getInstance(android.icu.util.TimeZone p0) {
        return new GregorianCalendar(p0, java.util.Locale.getDefault(java.util.Locale.Category.FORMAT));
    }
    public static android.icu.util.Calendar getInstance(java.util.Locale p0) {
        return new GregorianCalendar(TimeZone.getDefault(), p0);
    }
    public static android.icu.util.Calendar getInstance(android.icu.util.ULocale p0) {
        return new GregorianCalendar(TimeZone.getDefault(), p0);
    }
    public static android.icu.util.Calendar getInstance(android.icu.util.TimeZone p0, java.util.Locale p1) {
        return new GregorianCalendar(p0, p1);
    }
    public static android.icu.util.Calendar getInstance(android.icu.util.TimeZone p0, android.icu.util.ULocale p1) {
        return new GregorianCalendar(p0, p1);
    }
    public static final String[] getKeywordValuesForLocale(String p0, android.icu.util.ULocale p1, boolean p2) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getKeywordValuesForLocale(java.lang.String,android.icu.util.ULocale,boolean)");
    }
    public final int getLeastMaximum(int field) {
        return mJdk.getLeastMaximum(jdkField(field));
    }
    protected int getLimit(int p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getLimit(int,int)");
    }
    public final int getMaximum(int field) {
        return mJdk.getMaximum(jdkField(field));
    }
    public int getMinimalDaysInFirstWeek() {
        return mJdk.getMinimalDaysInFirstWeek();
    }
    public final int getMinimum(int field) {
        return mJdk.getMinimum(jdkField(field));
    }
    public int getRepeatedWallTimeOption() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getRepeatedWallTimeOption()");
    }
    public int getSkippedWallTimeOption() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getSkippedWallTimeOption()");
    }
    protected final int getStamp(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getStamp(int)");
    }
    public String getTemporalMonthCode() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#getTemporalMonthCode()");
    }
    public final java.util.Date getTime() {
        return mJdk.getTime();
    }
    public long getTimeInMillis() {
        return mJdk.getTimeInMillis();
    }
    public android.icu.util.TimeZone getTimeZone() {
        return mZone;
    }
    public String getType() {
        return this instanceof GregorianCalendar ? "gregorian" : "unknown";
    }
    public android.icu.util.Calendar.WeekData getWeekData() {
        return new WeekData(getFirstDayOfWeek(), getMinimalDaysInFirstWeek(), SATURDAY, 0,
                SUNDAY, (int) ONE_DAY);
    }
    public static android.icu.util.Calendar.WeekData getWeekDataForRegion(String region) {
        java.util.Calendar c = java.util.Calendar.getInstance(
                new java.util.Locale.Builder().setRegion(region).build());
        return new WeekData(c.getFirstDayOfWeek(), c.getMinimalDaysInFirstWeek(), SATURDAY, 0,
                SUNDAY, (int) ONE_DAY);
    }
    protected static final int gregorianMonthLength(int p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#gregorianMonthLength(int,int)");
    }
    protected static final int gregorianPreviousMonthLength(int p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#gregorianPreviousMonthLength(int,int)");
    }
    protected void handleComputeFields(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#handleComputeFields(int)");
    }
    protected int handleComputeJulianDay(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#handleComputeJulianDay(int)");
    }
    protected abstract int handleComputeMonthStart(int p0, int p1, boolean p2);
    protected int[] handleCreateFields() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#handleCreateFields()");
    }
    protected android.icu.text.DateFormat handleGetDateFormat(String p0, java.util.Locale p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#handleGetDateFormat(java.lang.String,java.util.Locale)");
    }
    protected android.icu.text.DateFormat handleGetDateFormat(String p0, String p1, java.util.Locale p2) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#handleGetDateFormat(java.lang.String,java.lang.String,java.util.Locale)");
    }
    protected android.icu.text.DateFormat handleGetDateFormat(String p0, android.icu.util.ULocale p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#handleGetDateFormat(java.lang.String,android.icu.util.ULocale)");
    }
    protected abstract int handleGetExtendedYear();
    protected abstract int handleGetLimit(int p0, int p1);
    protected int handleGetMonthLength(int p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#handleGetMonthLength(int,int)");
    }
    protected int handleGetYearLength(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#handleGetYearLength(int)");
    }
    public boolean inTemporalLeapYear() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#inTemporalLeapYear()");
    }
    protected final int internalGet(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#internalGet(int)");
    }
    protected final int internalGet(int p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#internalGet(int,int)");
    }
    protected final long internalGetTimeInMillis() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#internalGetTimeInMillis()");
    }
    protected final void internalSet(int p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#internalSet(int,int)");
    }
    public boolean isEquivalentTo(android.icu.util.Calendar other) {
        return other != null && getClass() == other.getClass() && isLenient() == other.isLenient()
                && getFirstDayOfWeek() == other.getFirstDayOfWeek()
                && getMinimalDaysInFirstWeek() == other.getMinimalDaysInFirstWeek()
                && getTimeZone().equals(other.getTimeZone());
    }
    protected static final boolean isGregorianLeapYear(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#isGregorianLeapYear(int)");
    }
    public boolean isLenient() {
        return mJdk.isLenient();
    }
    public final boolean isSet(int field) {
        return mJdk.isSet(jdkField(field));
    }
    public boolean isWeekend(java.util.Date p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#isWeekend(java.util.Date)");
    }
    public boolean isWeekend() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#isWeekend()");
    }
    protected static final int julianDayToDayOfWeek(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#julianDayToDayOfWeek(int)");
    }
    protected static final long julianDayToMillis(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#julianDayToMillis(int)");
    }
    protected static final int millisToJulianDay(long p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#millisToJulianDay(long)");
    }
    protected int newerField(int p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#newerField(int,int)");
    }
    protected int newestStamp(int p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#newestStamp(int,int,int)");
    }
    protected void pinField(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#pinField(int)");
    }
    protected void prepareGetActual(int p0, boolean p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#prepareGetActual(int,boolean)");
    }
    protected int resolveFields(int[][][] p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#resolveFields(int[][][])");
    }
    public final void roll(int field, boolean up) {
        mJdk.roll(jdkField(field), up);
    }
    public void roll(int field, int amount) {
        mJdk.roll(jdkField(field), amount);
    }
    public final void set(int field, int value) {
        if (field == EXTENDED_YEAR) {
            mJdk.set(java.util.Calendar.ERA, value > 0 ? java.util.GregorianCalendar.AD
                    : java.util.GregorianCalendar.BC);
            mJdk.set(java.util.Calendar.YEAR, value > 0 ? value : 1 - value);
            return;
        }
        mJdk.set(jdkField(field), value);
    }
    public final void set(int year, int month, int date) {
        mJdk.set(year, month, date);
    }
    public final void set(int year, int month, int date, int hour, int minute) {
        mJdk.set(year, month, date, hour, minute);
    }
    public final void set(int year, int month, int date, int hour, int minute, int second) {
        mJdk.set(year, month, date, hour, minute, second);
    }
    public void setFirstDayOfWeek(int value) {
        mJdk.setFirstDayOfWeek(value);
    }
    public void setLenient(boolean lenient) {
        mJdk.setLenient(lenient);
    }
    public void setMinimalDaysInFirstWeek(int value) {
        mJdk.setMinimalDaysInFirstWeek(value);
    }
    public void setRepeatedWallTimeOption(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#setRepeatedWallTimeOption(int)");
    }
    public void setSkippedWallTimeOption(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#setSkippedWallTimeOption(int)");
    }
    public void setTemporalMonthCode(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#setTemporalMonthCode(java.lang.String)");
    }
    public final void setTime(java.util.Date date) {
        mJdk.setTime(date);
    }
    public void setTimeInMillis(long millis) {
        mJdk.setTimeInMillis(millis);
    }
    public void setTimeZone(android.icu.util.TimeZone value) {
        mZone = value;
        mJdk.setTimeZone(JdkTimeZone.toJdk(value));
    }
    public android.icu.util.Calendar setWeekData(android.icu.util.Calendar.WeekData wdata) {
        setFirstDayOfWeek(wdata.firstDayOfWeek);
        setMinimalDaysInFirstWeek(wdata.minimalDaysInFirstWeek);
        return this;
    }
    protected void validateField(int p0) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#validateField(int)");
    }
    protected final void validateField(int p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#validateField(int,int,int)");
    }
    protected void validateFields() {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#validateFields()");
    }
    protected int weekNumber(int p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#weekNumber(int,int,int)");
    }
    protected final int weekNumber(int p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.util.Calendar#weekNumber(int,int)");
    }
    public static final class WeekData {
        public final int firstDayOfWeek;
        public final int minimalDaysInFirstWeek;
        public final int weekendCease;
        public final int weekendCeaseMillis;
        public final int weekendOnset;
        public final int weekendOnsetMillis;
        public WeekData(int fdow, int mdifw, int weekendOnset, int weekendOnsetMillis,
                int weekendCease, int weekendCeaseMillis) {
            this.firstDayOfWeek = fdow;
            this.minimalDaysInFirstWeek = mdifw;
            this.weekendOnset = weekendOnset;
            this.weekendOnsetMillis = weekendOnsetMillis;
            this.weekendCease = weekendCease;
            this.weekendCeaseMillis = weekendCeaseMillis;
        }
    }

    /** The fields and time; every ICU field below {@link #YEAR_WOY} is the JDK's. */
    java.util.Calendar mJdk;
    private TimeZone mZone;

    /** {@code field} as a {@link java.util.Calendar} field. */
    private static int jdkField(int field) {
        if (field == ORDINAL_MONTH) {
            return java.util.Calendar.MONTH;
        }
        if (field < 0 || field >= YEAR_WOY) {
            throw new IllegalArgumentException("Unsupported calendar field " + field);
        }
        return field;
    }

    /** The time in milliseconds of local wall time. */
    private long localMillis() {
        return mJdk.getTimeInMillis() + mJdk.get(java.util.Calendar.ZONE_OFFSET)
                + mJdk.get(java.util.Calendar.DST_OFFSET);
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Calendar c && isEquivalentTo(c)
                && getTimeInMillis() == c.getTimeInMillis();
    }

    @Override
    public int hashCode() {
        return (isLenient() ? 1 : 0) | getFirstDayOfWeek() << 1
                | getMinimalDaysInFirstWeek() << 4 | getTimeZone().hashCode() << 7;
    }

    @Override
    public String toString() {
        return getClass().getName() + "[time=" + getTimeInMillis() + ",zone=" + mZone.getID()
                + "]";
    }
}
