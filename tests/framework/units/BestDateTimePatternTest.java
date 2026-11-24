import android.icu.text.DateTimePatternGenerator;
import android.text.format.DateFormat;
import java.util.Locale;

/**
 * DateFormat.getBestDateTimePattern over skeletons CLDR doesn't list verbatim (two-letter
 * numeric fields, j/C, lone fields, fields no listed skeleton combines): never throws, and
 * matches ICU where the result is fixed.
 */
public class BestDateTimePatternTest {
    static void check(Locale locale, String skeleton, String want) {
        String got = DateFormat.getBestDateTimePattern(locale, skeleton);
        if (!want.equals(got)) {
            throw new AssertionError(locale + " " + skeleton + ": got <" + got + "> want <"
                    + want + ">");
        }
    }

    public static void main(String[] args) {
        Locale us = Locale.US, de = Locale.GERMANY, ja = Locale.JAPAN;
        check(us, "hmm", "h:mm a");
        check(us, "hm", "h:mm a");
        check(us, "HHmm", "HH:mm");
        check(us, "jmm", "h:mm a");
        check(de, "jmm", "HH:mm");
        check(us, "hmmss", "h:mm:ss a");
        check(us, "mmss", "mm:ss");
        check(us, "dd", "dd");
        check(us, "MMdd", "MM/dd");
        check(ja, "MMdd", "MM/dd");
        check(us, "yyMd", "M/d/yy");
        check(us, "MMMd", "MMM d");
        check(us, "yMMMEd", "E, MMM d, y");
        check(us, "Hmz", "HH:mm z");
        check(us, "m", "m");
        check(us, "hmma", "h:mm a");
        String[] skeletons = {"hmm", "hhmm", "Hmm", "jj", "jmm", "Cmm", "hmmss", "mmss", "dd",
            "MMdd", "MMMd", "MMMMd", "yMMMEd", "yMMMMEEEEdjmz", "GGGGy", "w", "Q", "yQQQ",
            "MMMMW", "EEEEd", "Bhm", "hmv", "Hmz", "yyyyMMdd", "LLLL", "ccc", "s", "ms",
            "kk:mm", "KKmm", "yMd", "EEEEMMMMdy", "Ehms", "MMMMddHHmm"};
        for (Locale l : new Locale[] {us, de, ja, Locale.FRANCE, Locale.forLanguageTag("ar-EG"),
                Locale.forLanguageTag("zh-Hans-CN")}) {
            for (String s : skeletons) {
                String p = DateFormat.getBestDateTimePattern(l, s);
                DateTimePatternGenerator.getInstance(android.icu.util.ULocale.forLocale(l))
                        .getBestPattern(s);
                if (p.isEmpty() || p.replaceAll("'[^']*'", "").matches(".*[jC].*")) {
                    throw new AssertionError(l + " " + s + ": got <" + p + ">");
                }
            }
        }
        System.out.println("ok: BestDateTimePatternTest");
    }
}
