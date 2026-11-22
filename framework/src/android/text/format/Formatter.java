package android.text.format;

import android.content.Context;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Locale;

/**
 * File size and IPv4 formatting with AOSP's rounding: SI units (1 kB = 1000 B, Android 8+),
 * a new unit once the value passes 900, two fraction digits below 100 (one below 10 and none
 * from 10 up for the short form), half-up rounding, no grouping. Numbers follow the context's
 * locale; unit symbols are the English short ones ICU gives ("B", "kB", "MB", ...) and RTL
 * locales get no bidi wrapping.
 */
public final class Formatter {
    private static final String[] UNITS = {"B", "kB", "MB", "GB", "TB", "PB"};

    public Formatter() {
    }

    public static String formatFileSize(Context context, long sizeBytes) {
        return format(context, sizeBytes, false);
    }

    @Deprecated public static String formatIpAddress(int ipv4Address) {
        return (ipv4Address & 0xff) + "." + ((ipv4Address >> 8) & 0xff) + "."
                + ((ipv4Address >> 16) & 0xff) + "." + ((ipv4Address >>> 24) & 0xff);
    }

    public static String formatShortFileSize(Context context, long sizeBytes) {
        return format(context, sizeBytes, true);
    }

    private static String format(Context context, long sizeBytes, boolean shorter) {
        if (context == null) {
            return "";
        }
        float result = Math.abs((float) sizeBytes);
        int unit = 0;
        while (result > 900 && unit < UNITS.length - 1) {
            result /= 1000;
            unit++;
        }
        int digits;
        if (unit == 0 || result >= 100) {
            digits = 0;
        } else if (result < 1) {
            digits = 2;
        } else if (result < 10) {
            digits = shorter ? 1 : 2;
        } else {
            digits = shorter ? 0 : 2;
        }
        NumberFormat number = NumberFormat.getInstance(locale(context));
        number.setMinimumFractionDigits(digits);
        number.setMaximumFractionDigits(digits);
        number.setGroupingUsed(false);
        number.setRoundingMode(RoundingMode.HALF_UP);
        return number.format(sizeBytes < 0 ? -result : result) + " " + UNITS[unit];
    }

    private static Locale locale(Context context) {
        Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        return locale != null ? locale : Locale.getDefault();
    }
}
