package android.icu.util;

/**
 * The Gregorian calendar over {@link java.util.GregorianCalendar} (see {@link Calendar}); the
 * ICU subclass hooks are not implemented.
 */
public class GregorianCalendar extends android.icu.util.Calendar {
    public static final int AD = 1;
    public static final int BC = 0;
    protected transient boolean invertGregorian;
    protected transient boolean isGregorian;
    public GregorianCalendar() {
        super();
    }
    public GregorianCalendar(android.icu.util.TimeZone p0) {
        super(p0, java.util.Locale.getDefault(java.util.Locale.Category.FORMAT));
    }
    public GregorianCalendar(java.util.Locale p0) {
        super(TimeZone.getDefault(), p0);
    }
    public GregorianCalendar(android.icu.util.ULocale p0) {
        super(TimeZone.getDefault(), p0);
    }
    public GregorianCalendar(android.icu.util.TimeZone p0, java.util.Locale p1) {
        super(p0, p1);
    }
    public GregorianCalendar(android.icu.util.TimeZone p0, android.icu.util.ULocale p1) {
        super(p0, p1);
    }
    public GregorianCalendar(int year, int month, int date) {
        this();
        clear();
        set(year, month, date);
    }
    public GregorianCalendar(int year, int month, int date, int hour, int minute) {
        this();
        clear();
        set(year, month, date, hour, minute);
    }
    public GregorianCalendar(int year, int month, int date, int hour, int minute, int second) {
        this();
        clear();
        set(year, month, date, hour, minute, second);
    }
    public final java.util.Date getGregorianChange() {
        return ((java.util.GregorianCalendar) mJdk).getGregorianChange();
    }
    protected int handleComputeMonthStart(int p0, int p1, boolean p2) {
        throw new droiduin.NotImplemented("android.icu.util.GregorianCalendar#handleComputeMonthStart(int,int,boolean)");
    }
    protected int handleGetExtendedYear() {
        throw new droiduin.NotImplemented("android.icu.util.GregorianCalendar#handleGetExtendedYear()");
    }
    protected int handleGetLimit(int p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.util.GregorianCalendar#handleGetLimit(int,int)");
    }
    public boolean isLeapYear(int year) {
        return ((java.util.GregorianCalendar) mJdk).isLeapYear(year);
    }
    public void setGregorianChange(java.util.Date date) {
        ((java.util.GregorianCalendar) mJdk).setGregorianChange(date);
    }
}
