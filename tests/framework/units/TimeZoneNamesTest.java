import android.icu.text.TimeZoneNames;
import android.icu.text.TimeZoneNames.NameType;
import android.icu.util.ULocale;

import java.util.Locale;

/** ICU time zone names over the JDK's CLDR data, and ICU's exemplar location rule. */
public class TimeZoneNamesTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        TimeZoneNames en = TimeZoneNames.getInstance(Locale.US);
        check(en == TimeZoneNames.getInstance(ULocale.forLocale(Locale.US)), "cached per locale");
        // DeskClock names the local zone's city with this, falling back to the same rule.
        check("Sao Paulo".equals(en.getExemplarLocationName("America/Sao_Paulo"))
                && "Ho Chi Minh".equals(en.getExemplarLocationName("Asia/Ho_Chi_Minh"))
                && "Indianapolis".equals(en.getExemplarLocationName("America/Indiana/Indianapolis"))
                && en.getExemplarLocationName("Etc/GMT+5") == null
                && en.getExemplarLocationName("UTC") == null
                && en.getExemplarLocationName("") == null, "exemplar locations");
        long now = System.currentTimeMillis();
        String ny = "America/New_York";
        check("Eastern Standard Time".equals(en.getDisplayName(ny, NameType.LONG_STANDARD, now))
                && "Eastern Daylight Time".equals(en.getDisplayName(ny, NameType.LONG_DAYLIGHT, now))
                && "Eastern Time".equals(en.getDisplayName(ny, NameType.LONG_GENERIC, now))
                && "EST".equals(en.getDisplayName(ny, NameType.SHORT_STANDARD, now))
                && "ET".equals(en.getDisplayName(ny, NameType.SHORT_GENERIC, now))
                && "New York".equals(en.getDisplayName(ny, NameType.EXEMPLAR_LOCATION, now)),
                "new york: " + en.getDisplayName(ny, NameType.LONG_STANDARD, now));
        check("Mitteleuropäische Normalzeit".equals(TimeZoneNames.getInstance(Locale.GERMANY)
                .getDisplayName("Europe/Vienna", NameType.LONG_STANDARD, now)), "localized");
        // Names the JDK lacks (it writes a GMT offset there) are null, as in ICU.
        check(en.getTimeZoneDisplayName("America/Sao_Paulo", NameType.SHORT_STANDARD) == null
                && TimeZoneNames.getInstance(Locale.FRANCE)
                        .getTimeZoneDisplayName("America/Sao_Paulo", NameType.SHORT_STANDARD) == null,
                "no short name");
        check(en.getTimeZoneDisplayName("Not/AZone", NameType.LONG_STANDARD) == null
                && en.getMetaZoneID(ny, now) == null && en.getAvailableMetaZoneIDs().isEmpty(),
                "unknown zone, no metazones");
        TimeZoneNames tzdb = TimeZoneNames.getTZDBInstance(ULocale.US);
        check("EST".equals(tzdb.getDisplayName(ny, NameType.SHORT_STANDARD, now))
                && "EDT".equals(tzdb.getDisplayName(ny, NameType.SHORT_DAYLIGHT, now))
                && tzdb.getDisplayName(ny, NameType.LONG_STANDARD, now) == null, "tzdb");
        System.out.println("ok: TimeZoneNames");
    }
}
