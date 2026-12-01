package android.icu.text;

/**
 * ICU {@link DateFormat} for a pattern, over {@link java.text.SimpleDateFormat}; patterns it
 * rejects (ICU's extra letters, such as {@code V}) go to {@link JavaTimeDateFormat}.
 */
public class SimpleDateFormat extends android.icu.text.DateFormat {
    public SimpleDateFormat() {
        this(new java.text.SimpleDateFormat());
    }
    public SimpleDateFormat(String p0) {
        this(jdk(p0, java.util.Locale.getDefault(java.util.Locale.Category.FORMAT)));
    }
    public SimpleDateFormat(String p0, java.util.Locale p1) {
        this(jdk(p0, p1));
    }
    public SimpleDateFormat(String p0, android.icu.util.ULocale p1) {
        this(jdk(p0, p1.toLocale()));
    }

    /** The JDK format for {@code pattern}: java.text's, else java.time's for ICU-only letters. */
    private static java.text.SimpleDateFormat jdk(String pattern, java.util.Locale locale) {
        try {
            return new java.text.SimpleDateFormat(pattern, locale);
        } catch (IllegalArgumentException e) {
            try {
                return new JavaTimeDateFormat(pattern, locale);
            } catch (IllegalArgumentException again) {
                throw e;
            }
        }
    }
    public SimpleDateFormat(String p0, String p1, android.icu.util.ULocale p2) {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#<init>(java.lang.String,java.lang.String,android.icu.util.ULocale)");
    }
    public SimpleDateFormat(String p0, android.icu.text.DateFormatSymbols p1) {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#<init>(java.lang.String,android.icu.text.DateFormatSymbols)");
    }
    public void applyLocalizedPattern(String p0) {
        mJdk.applyLocalizedPattern(p0);
    }
    /** java.text's applyPattern; a pattern only java.time takes replaces the format (same zone). */
    public void applyPattern(String p0) {
        if (!(mJdk instanceof JavaTimeDateFormat)) {
            try {
                mJdk.applyPattern(p0);
                return;
            } catch (IllegalArgumentException e) {
                // ICU-only letters: below.
            }
        }
        java.util.TimeZone zone = mJdk.getTimeZone();
        mJdk = jdk(p0, java.util.Locale.getDefault(java.util.Locale.Category.FORMAT));
        mJdk.setTimeZone(zone);
    }
    /** As ICU: {@code p0}'s time, in {@code p0}'s time zone. */
    public StringBuffer format(android.icu.util.Calendar p0, StringBuffer p1, java.text.FieldPosition p2) {
        java.util.TimeZone zone = mJdk.getTimeZone();
        mJdk.setTimeZone(java.util.TimeZone.getTimeZone(p0.getTimeZone().getID()));
        try {
            return format(new java.util.Date(p0.getTimeInMillis()), p1, p2);
        } finally {
            mJdk.setTimeZone(zone);
        }
    }
    public java.util.Date get2DigitYearStart() {
        return mJdk.get2DigitYearStart();
    }
    public android.icu.text.DateFormatSymbols getDateFormatSymbols() {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#getDateFormatSymbols()");
    }
    public android.icu.text.NumberFormat getNumberFormat(char p0) {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#getNumberFormat(char)");
    }
    protected android.icu.text.DateFormatSymbols getSymbols() {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#getSymbols()");
    }
    public android.icu.text.TimeZoneFormat getTimeZoneFormat() {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#getTimeZoneFormat()");
    }
    protected int matchQuarterString(String p0, int p1, int p2, String[] p3, android.icu.util.Calendar p4) {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#matchQuarterString(java.lang.String,int,int,java.lang.String[],android.icu.util.Calendar)");
    }
    protected int matchString(String p0, int p1, int p2, String[] p3, android.icu.util.Calendar p4) {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#matchString(java.lang.String,int,int,java.lang.String[],android.icu.util.Calendar)");
    }
    public void parse(String p0, android.icu.util.Calendar p1, java.text.ParsePosition p2) {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#parse(java.lang.String,android.icu.util.Calendar,java.text.ParsePosition)");
    }
    protected android.icu.text.DateFormat.Field patternCharToDateFormatField(char p0) {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#patternCharToDateFormatField(char)");
    }
    public void set2DigitYearStart(java.util.Date p0) {
        mJdk.set2DigitYearStart(p0);
    }
    public void setDateFormatSymbols(android.icu.text.DateFormatSymbols p0) {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#setDateFormatSymbols(android.icu.text.DateFormatSymbols)");
    }
    public void setNumberFormat(String p0, android.icu.text.NumberFormat p1) {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#setNumberFormat(java.lang.String,android.icu.text.NumberFormat)");
    }
    public void setTimeZoneFormat(android.icu.text.TimeZoneFormat p0) {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#setTimeZoneFormat(android.icu.text.TimeZoneFormat)");
    }
    protected String subFormat(char p0, int p1, int p2, java.text.FieldPosition p3, android.icu.text.DateFormatSymbols p4, android.icu.util.Calendar p5) throws java.lang.IllegalArgumentException {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#subFormat(char,int,int,java.text.FieldPosition,android.icu.text.DateFormatSymbols,android.icu.util.Calendar)");
    }
    protected int subParse(String p0, int p1, char p2, int p3, boolean p4, boolean p5, boolean[] p6, android.icu.util.Calendar p7) {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#subParse(java.lang.String,int,char,int,boolean,boolean,boolean[],android.icu.util.Calendar)");
    }
    public String toLocalizedPattern() {
        return mJdk.toLocalizedPattern();
    }
    public String toPattern() {
        return mJdk.toPattern();
    }
    protected String zeroPaddingNumber(long p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.icu.text.SimpleDateFormat#zeroPaddingNumber(long,int,int)");
    }

    SimpleDateFormat(java.text.SimpleDateFormat jdk) {
        mJdk = jdk;
    }
}
