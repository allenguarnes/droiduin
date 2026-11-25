import android.text.format.Time;

/** android.text.format.Time: wall time in a zone, normalizing, strftime formats, parsing. */
public class TimeTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        Time t = new Time("Europe/Berlin");
        t.set(1_700_000_000_000L); // 2023-11-14 22:13:20 UTC
        check(t.year == 2023 && t.month == 10 && t.monthDay == 14 && t.hour == 23
                && t.minute == 13 && t.weekDay == 2 && t.yearDay == 317 && t.isDst == 0
                && t.gmtoff == 3600, "set(millis): " + t);
        check(t.format("%Y-%m-%d %H:%M:%S %z").equals("2023-11-14 23:13:20 +0100"),
                t.format("%Y-%m-%d %H:%M:%S %z"));
        check(t.toMillis(false) == 1_700_000_000_000L, "toMillis");

        // March 32 normalizes to April 1; summer time is picked up.
        t.set(0, 0, 12, 32, 2, 2024);
        long millis = t.normalize(true);
        check(t.month == 3 && t.monthDay == 1 && t.isDst == 1 && t.gmtoff == 7200
                && millis == 1_711_965_600_000L, "normalize: " + t + " " + millis);

        // The spring-forward gap does not exist when DST is unknown.
        Time gap = new Time("Europe/Berlin");
        gap.set(0, 30, 2, 31, 2, 2024);
        check(gap.toMillis(true) == -1, "gap");

        Time utc = new Time(Time.TIMEZONE_UTC);
        check(utc.parse3339("2024-02-29T10:20:30.000Z") && utc.hour == 10 && utc.monthDay == 29,
                "parse3339");
        check(utc.format2445().equals("20240229T102030Z"), utc.format2445());
        check(utc.format3339(false).equals("2024-02-29T10:20:30.000Z"), utc.format3339(false));
        check(!utc.parse("20240301") && utc.allDay && utc.month == 2, "parse date (not UTC)");
        t.switchTimezone("America/New_York");
        check(t.hour == 6 && t.monthDay == 1 && t.timezone.equals("America/New_York"),
                "switchTimezone: " + t);
        check(Time.getJulianDay(0, 0) == Time.EPOCH_JULIAN_DAY, "julian day");
        System.out.println("ok: TimeTest");
    }
}
