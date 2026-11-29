import android.icu.util.TimeZone;
import android.icu.util.TimeZone.SystemTimeZoneType;
import java.util.Arrays;
import java.util.Set;

/** android.icu.util.TimeZone's system zone table: regions, canonical, IANA and equivalent IDs. */
public class IcuTimeZoneTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static void eq(Object actual, Object expected, String what) {
        check(expected.equals(actual), what + ": " + actual);
    }

    public static void main(String[] args) {
        eq(TimeZone.getRegion("America/New_York"), "US", "region");
        eq(TimeZone.getRegion("Europe/Paris"), "FR", "region");
        eq(TimeZone.getRegion("Asia/Kolkata"), "IN", "region");
        eq(TimeZone.getRegion("US/Eastern"), "US", "region of a link");
        eq(TimeZone.getRegion("Etc/UTC"), "001", "region of Etc/UTC");
        eq(TimeZone.getRegion("CET"), "001", "region of CET");
        for (String unknown : new String[] {"Foo/Bar", "Etc/Unknown", "GMT+05:00"}) {
            try {
                TimeZone.getRegion(unknown);
                throw new AssertionError("region of " + unknown);
            } catch (IllegalArgumentException expected) {
            }
        }

        boolean[] system = new boolean[1];
        eq(TimeZone.getCanonicalID("Asia/Kolkata", system), "Asia/Calcutta", "canonical (CLDR)");
        check(system[0], "system");
        eq(TimeZone.getCanonicalID("US/Eastern"), "America/New_York", "canonical of a link");
        eq(TimeZone.getCanonicalID("UTC"), "Etc/UTC", "canonical of UTC");
        eq(TimeZone.getCanonicalID("gmt+5", system), "GMT+05:00", "custom");
        check(!system[0], "custom is not system");
        eq(TimeZone.getCanonicalID("GMT-0130"), "GMT-01:30", "custom hhmm");
        eq(TimeZone.getCanonicalID("GMT+00:00"), "GMT", "custom zero");
        eq(TimeZone.getCanonicalID("GMT+0"), "Etc/GMT", "GMT+0 is a system zone");
        eq(TimeZone.getCanonicalID("Etc/Unknown", system), "Etc/Unknown", "unknown zone");
        check(!system[0], "Etc/Unknown is not system");
        check(TimeZone.getCanonicalID("Foo/Bar") == null, "unknown id");
        check(TimeZone.getCanonicalID("GMT+24") == null, "custom out of range");

        eq(TimeZone.getIanaID("Asia/Calcutta"), "Asia/Kolkata", "IANA");
        eq(TimeZone.getIanaID("Europe/Paris"), "Europe/Paris", "IANA of canonical");
        eq(TimeZone.getIanaID("Foo/Bar"), "Etc/Unknown", "IANA of unknown");

        int count = TimeZone.countEquivalentIDs("America/New_York");
        String[] equivalent = new String[count];
        for (int i = 0; i < count; i++) {
            equivalent[i] = TimeZone.getEquivalentID("America/New_York", i);
        }
        eq(Arrays.asList(equivalent).toString(), "[America/New_York, US/Eastern]",
                "equivalent IDs");
        eq(TimeZone.countEquivalentIDs("US/Eastern"), count, "equivalents of a link");
        eq(TimeZone.getEquivalentID("America/New_York", count), "", "index past the end");
        eq(TimeZone.countEquivalentIDs("Foo/Bar"), 0, "equivalents of unknown");

        Set<String> fr = TimeZone.getAvailableIDs(SystemTimeZoneType.ANY, "fr", null);
        eq(fr.toString(), "[ECT, Europe/Paris]", "IDs of a region");
        eq(Arrays.asList(TimeZone.getAvailableIDs("FR")).toString(), fr.toString(), "by country");
        Set<String> us = TimeZone.getAvailableIDs(SystemTimeZoneType.CANONICAL_LOCATION, "US",
                -5 * 3600_000);
        check(us.contains("America/New_York") && !us.contains("US/Eastern")
                && !us.contains("America/Chicago"), "canonical location: " + us);
        Set<String> canonical = TimeZone.getAvailableIDs(SystemTimeZoneType.CANONICAL, null, null);
        check(canonical.contains("Etc/UTC") && !canonical.contains("UTC")
                && !canonical.contains("Etc/Unknown"), "canonical IDs");
        check(Arrays.asList(TimeZone.getAvailableIDs()).contains("US/Eastern"), "all IDs");
        check(TimeZone.getTZDataVersion().matches("20\\d\\d[a-z]"), TimeZone.getTZDataVersion());
        System.out.println("ok: IcuTimeZoneTest");
    }
}
