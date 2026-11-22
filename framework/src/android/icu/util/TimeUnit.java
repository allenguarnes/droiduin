package android.icu.util;

/** The duration units of {@link MeasureUnit} ({@code MeasureUnit.DAY} and so on). */
public class TimeUnit extends android.icu.util.MeasureUnit {
    TimeUnit() {
    }

    TimeUnit(String type, String subtype) {
        super(type, subtype);
    }

    public static android.icu.util.TimeUnit[] values() {
        return new TimeUnit[] {SECOND, MINUTE, HOUR, DAY, WEEK, MONTH, YEAR};
    }
}
