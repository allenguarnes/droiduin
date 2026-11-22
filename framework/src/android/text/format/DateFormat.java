package android.text.format;

public class DateFormat {
    public DateFormat() {
        throw new droiduin.NotImplemented("android.text.format.DateFormat#<init>()");
    }
    public static CharSequence format(CharSequence p0, long p1) {
        throw new droiduin.NotImplemented("android.text.format.DateFormat#format(java.lang.CharSequence,long)");
    }
    public static CharSequence format(CharSequence p0, java.util.Date p1) {
        throw new droiduin.NotImplemented("android.text.format.DateFormat#format(java.lang.CharSequence,java.util.Date)");
    }
    public static CharSequence format(CharSequence p0, java.util.Calendar p1) {
        throw new droiduin.NotImplemented("android.text.format.DateFormat#format(java.lang.CharSequence,java.util.Calendar)");
    }
    public static String getBestDateTimePattern(java.util.Locale p0, String p1) {
        throw new droiduin.NotImplemented("android.text.format.DateFormat#getBestDateTimePattern(java.util.Locale,java.lang.String)");
    }
    public static java.text.DateFormat getDateFormat(android.content.Context p0) {
        throw new droiduin.NotImplemented("android.text.format.DateFormat#getDateFormat(android.content.Context)");
    }
    public static char[] getDateFormatOrder(android.content.Context p0) {
        throw new droiduin.NotImplemented("android.text.format.DateFormat#getDateFormatOrder(android.content.Context)");
    }
    public static java.text.DateFormat getLongDateFormat(android.content.Context p0) {
        throw new droiduin.NotImplemented("android.text.format.DateFormat#getLongDateFormat(android.content.Context)");
    }
    public static java.text.DateFormat getMediumDateFormat(android.content.Context p0) {
        throw new droiduin.NotImplemented("android.text.format.DateFormat#getMediumDateFormat(android.content.Context)");
    }
    public static java.text.DateFormat getTimeFormat(android.content.Context p0) {
        throw new droiduin.NotImplemented("android.text.format.DateFormat#getTimeFormat(android.content.Context)");
    }
    public static boolean is24HourFormat(android.content.Context p0) {
        // Settings.System.TIME_12_24, else the locale's short time pattern (AOSP uses ICU's).
        String value = android.provider.Settings.System.getString(null,
                android.provider.Settings.System.TIME_12_24);
        if (value != null) {
            return value.equals("24");
        }
        java.util.Locale locale = p0 != null
                ? p0.getResources().getConfiguration().getLocales().get(0)
                : java.util.Locale.getDefault();
        java.text.DateFormat f = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT,
                locale);
        return f instanceof java.text.SimpleDateFormat
                && ((java.text.SimpleDateFormat) f).toPattern().indexOf('H') >= 0;
    }
}
