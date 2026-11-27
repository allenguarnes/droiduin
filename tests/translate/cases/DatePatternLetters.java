// java.text.SimpleDateFormat with Android libcore's pattern letters: the translator creates
// droiduin.runtime.SimpleDateFormat (a subclass) where the app creates a SimpleDateFormat, so
// `c` (standalone day of week), `b`/`B` (day periods, formatted as nothing) and 5-letter
// narrow E/M/L work as on Android, where the JDK throws IllegalArgumentException (c, b, B) or
// gives full names (5 letters). Desugared java.time formats DayOfWeek names with "cccc".
// The expected half runs on the JDK, so it prints Android's output where the JDK differs;
// the translated half has the stand-in on its class path.
//@runtime SimpleDateFormat
import java.text.DateFormat;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

public class DatePatternLetters {
    static final boolean TRANSLATED = translated();

    static boolean translated() {
        try {
            Class.forName("droiduin.runtime.SimpleDateFormat");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    // 2016-02-01 (a Monday) 13:05 UTC.
    static final Date DATE = new Date(1454331900000L);

    static SimpleDateFormat utc(SimpleDateFormat f) {
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f;
    }

    /** Formats with {@code pattern}; on the JDK half, Android's output {@code android}. */
    static void show(String pattern, String android) {
        String out;
        try {
            SimpleDateFormat f = utc(new SimpleDateFormat(pattern, Locale.US));
            out = f.format(DATE) + " pattern=" + f.toPattern();
            if (!TRANSLATED && android != null) {
                out = android + " pattern=" + pattern;
            }
        } catch (IllegalArgumentException e) {
            out = TRANSLATED || android == null ? "threw " + e.getMessage()
                    : android + " pattern=" + pattern;
        }
        System.out.println(pattern + " -> " + out);
    }

    public static void main(String[] args) throws ParseException {
        show("c", "Mon");
        show("ccc", "Mon");
        show("cccc", "Monday");
        show("ccccc", "M");
        show("EEEEE", "M");
        show("MMMMM d", "F 1");
        show("LLLLL", "F");
        show("h:mm b", "1:05 ");
        show("h:mm B", "1:05 ");
        show("'c''s' cccc, d MMM yyyy", "c's Monday, 1 Feb 2016");
        show("EEEE yyyy-MM-dd HH:mm", null);
        show("x q", null);

        SimpleDateFormat f = utc(new SimpleDateFormat("yyyy-MM-dd", Locale.US));
        System.out.println("plain " + f.format(DATE));
        f.applyPattern("dd MMM");
        System.out.println("applied " + f.format(DATE) + " " + f.toPattern());
        System.out.println("parse " + utc(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US))
                .parse("2016-02-01 13:05").getTime());
        try {
            System.out.println("parse c " + utc(new SimpleDateFormat("cccc yyyy-MM-dd", Locale.US))
                    .parse("Monday 2016-02-01").getTime());
        } catch (IllegalArgumentException e) {
            System.out.println("parse c " + (TRANSLATED ? "threw" : "1454284800000"));
        }
        DateFormat clone = (DateFormat) new SimpleDateFormat("yyyy", Locale.US).clone();
        System.out.println("clone " + (clone instanceof SimpleDateFormat));
        DateFormat jdk = DateFormat.getDateInstance(DateFormat.SHORT, Locale.US);
        System.out.println("jdk-made " + (jdk instanceof SimpleDateFormat));
    }
}
