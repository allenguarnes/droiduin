import android.icu.text.DisplayContext;
import android.icu.text.RelativeDateTimeFormatter;
import android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit;
import android.icu.text.RelativeDateTimeFormatter.Direction;
import android.icu.text.RelativeDateTimeFormatter.RelativeDateTimeUnit;
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit;
import android.icu.text.RelativeDateTimeFormatter.Style;
import android.icu.util.ULocale;
import android.text.format.DateUtils;
import java.util.Locale;
import java.util.TimeZone;

/**
 * ICU's RelativeDateTimeFormatter over the CLDR fields (English, French, Russian plurals,
 * Japanese, short style, capitalization) and DateUtils' relative spans and date ranges.
 */
public class RelativeTimeTest {
    static void check(String got, String want) {
        if (!want.equals(got)) {
            throw new AssertionError("got <" + got + "> want <" + want + ">");
        }
    }

    public static void main(String[] args) {
        RelativeDateTimeFormatter en = RelativeDateTimeFormatter.getInstance(Locale.US);
        check(en.format(3, Direction.LAST, RelativeUnit.HOURS), "3 hours ago");
        check(en.format(1, Direction.NEXT, RelativeUnit.DAYS), "in 1 day");
        check(en.format(1.5, Direction.NEXT, RelativeUnit.HOURS), "in 1.5 hours");
        check(en.format(Direction.LAST, AbsoluteUnit.DAY), "yesterday");
        check(en.format(Direction.NEXT, AbsoluteUnit.TUESDAY), "next Tuesday");
        check(en.format(Direction.PLAIN, AbsoluteUnit.NOW), "now");
        check(en.format(Direction.PLAIN, AbsoluteUnit.MONDAY), "Monday");
        check(en.format(-1, RelativeDateTimeUnit.DAY), "yesterday");
        check(en.format(5, RelativeDateTimeUnit.MINUTE), "in 5 minutes");
        check(en.format(0, RelativeDateTimeUnit.SECOND), "now");
        check(en.formatNumeric(-2, RelativeDateTimeUnit.YEAR), "2 years ago");
        check(en.combineDateAndTime("today", "3:00 PM"), "today, 3:00 PM");
        RelativeDateTimeFormatter shortEn = RelativeDateTimeFormatter.getInstance(
                ULocale.US, null, Style.SHORT, DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE);
        check(shortEn.format(3, Direction.LAST, RelativeUnit.MINUTES), "3 min. ago");
        check(shortEn.format(Direction.NEXT, AbsoluteUnit.DAY), "Tomorrow");
        check(RelativeDateTimeFormatter.getInstance(Locale.FRANCE)
                .format(2, Direction.LAST, RelativeUnit.DAYS), "il y a 2 jours");
        RelativeDateTimeFormatter ru = RelativeDateTimeFormatter.getInstance(new Locale("ru"));
        check(ru.format(1, Direction.LAST, RelativeUnit.HOURS), "1 час назад");
        check(ru.format(3, Direction.LAST, RelativeUnit.HOURS), "3 часа назад");
        check(ru.format(5, Direction.LAST, RelativeUnit.HOURS), "5 часов назад");
        check(RelativeDateTimeFormatter.getInstance(Locale.JAPAN)
                .format(Direction.LAST, AbsoluteUnit.DAY), "昨日");
        check(RelativeDateTimeFormatter.getInstance(new Locale("sw"))
                .format(Direction.NEXT, AbsoluteUnit.DAY), "tomorrow");

        Locale.setDefault(Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        long now = 1_700_000_000_000L; // 2023-11-14 22:13:20 UTC
        check(DateUtils.getRelativeTimeSpanString(now - 3 * DateUtils.HOUR_IN_MILLIS, now,
                DateUtils.MINUTE_IN_MILLIS).toString(), "3 hours ago");
        check(DateUtils.getRelativeTimeSpanString(now - DateUtils.DAY_IN_MILLIS, now,
                DateUtils.DAY_IN_MILLIS).toString(), "Yesterday");
        check(DateUtils.getRelativeTimeSpanString(now + 10 * DateUtils.MINUTE_IN_MILLIS, now,
                DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString(),
                "In 10 min.");
        check(DateUtils.getRelativeTimeSpanString(now - 40 * DateUtils.DAY_IN_MILLIS, now,
                DateUtils.DAY_IN_MILLIS).toString(), "Oct 5, 2023");
        long jan3 = 1_704_240_000_000L; // 2024-01-03 00:00 UTC
        check(DateUtils.formatDateRange(null, jan3, jan3 + 2 * DateUtils.DAY_IN_MILLIS,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_UTC),
                "January 3, 2024\u2009\u2013\u2009January 4, 2024");
        check(DateUtils.getDayOfWeekString(java.util.Calendar.MONDAY, DateUtils.LENGTH_LONG)
                + DateUtils.getMonthString(java.util.Calendar.MARCH, DateUtils.LENGTH_MEDIUM)
                + DateUtils.getAMPMString(java.util.Calendar.PM), "MondayMarPM");
        System.out.println("ok: RelativeTimeTest");
    }
}
