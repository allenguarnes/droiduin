package android.text.format;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.List;

/**
 * Broken-down wall time in a zone (libcore's {@code ZoneInfoData.WallTime}, the C
 * {@code struct tm} behind {@link Time}), over the JDK's time-zone rules: {@link #localtime}
 * fills the fields from seconds since the epoch, {@link #mktime} normalizes out-of-range
 * fields (March 32 is April 1) and returns the seconds they name. Seconds are 32-bit, as
 * Time's always were.
 */
final class WallTime {
    private int mYear;
    private int mMonth;
    private int mMonthDay;
    private int mHour;
    private int mMinute;
    private int mSecond;
    private int mWeekDay;
    private int mYearDay;
    private int mIsDst;
    private int mGmtOffset;

    /** Sets the fields to the wall time {@code seconds} after the epoch in {@code zone}. */
    void localtime(int seconds, ZoneId zone) {
        final Instant instant = Instant.ofEpochSecond(seconds);
        final ZoneRules rules = zone.getRules();
        copyFields(ZonedDateTime.ofInstant(instant, zone), rules.isDaylightSavings(instant));
    }

    /**
     * Normalizes the fields as wall time in {@code zone} and returns its seconds since the
     * epoch, or -1 when the time doesn't exist (in a gap with the DST status unknown) or is
     * outside 32-bit seconds; the fields are then left as they were. A known DST status
     * ({@code isDst >= 0}) picks the offset in an overlap or gap.
     */
    int mktime(ZoneId zone) {
        final LocalDateTime local;
        try {
            local = LocalDateTime.of(mYear, 1, 1, 0, 0)
                    .plusMonths(mMonth).plusDays(mMonthDay - 1L)
                    .plusHours(mHour).plusMinutes(mMinute).plusSeconds(mSecond);
        } catch (java.time.DateTimeException e) {
            return -1;
        }
        final ZoneRules rules = zone.getRules();
        final List<ZoneOffset> offsets = rules.getValidOffsets(local);
        final ZoneOffset offset;
        if (offsets.size() == 1) {
            offset = offsets.get(0);
        } else {
            // Overlap (two offsets) or gap (none): the transition's offset before (standard
            // time when the transition starts DST) or after it, by the DST status asked for.
            final ZoneOffsetTransition t = rules.getTransition(local);
            if (offsets.isEmpty() && mIsDst < 0) {
                return -1;
            }
            final boolean beforeIsDst = rules.isDaylightSavings(t.getInstant().minusSeconds(1));
            offset = mIsDst < 0 || (mIsDst > 0) == beforeIsDst
                    ? t.getOffsetBefore() : t.getOffsetAfter();
        }
        final long seconds = local.toEpochSecond(offset);
        if (seconds != (int) seconds) {
            return -1;
        }
        localtime((int) seconds, zone);
        return (int) seconds;
    }

    private void copyFields(ZonedDateTime t, boolean dst) {
        mYear = t.getYear();
        mMonth = t.getMonthValue() - 1;
        mMonthDay = t.getDayOfMonth();
        mHour = t.getHour();
        mMinute = t.getMinute();
        mSecond = t.getSecond();
        mWeekDay = t.getDayOfWeek().getValue() % 7;
        mYearDay = t.getDayOfYear() - 1;
        mIsDst = dst ? 1 : 0;
        mGmtOffset = t.getOffset().getTotalSeconds();
    }

    int getYear() {
        return mYear;
    }

    int getMonth() {
        return mMonth;
    }

    int getMonthDay() {
        return mMonthDay;
    }

    int getHour() {
        return mHour;
    }

    int getMinute() {
        return mMinute;
    }

    int getSecond() {
        return mSecond;
    }

    int getWeekDay() {
        return mWeekDay;
    }

    int getYearDay() {
        return mYearDay;
    }

    int getIsDst() {
        return mIsDst;
    }

    int getGmtOffset() {
        return mGmtOffset;
    }

    void setYear(int year) {
        mYear = year;
    }

    void setMonth(int month) {
        mMonth = month;
    }

    void setMonthDay(int monthDay) {
        mMonthDay = monthDay;
    }

    void setHour(int hour) {
        mHour = hour;
    }

    void setMinute(int minute) {
        mMinute = minute;
    }

    void setSecond(int second) {
        mSecond = second;
    }

    void setWeekDay(int weekDay) {
        mWeekDay = weekDay;
    }

    void setYearDay(int yearDay) {
        mYearDay = yearDay;
    }

    void setIsDst(int isDst) {
        mIsDst = isDst;
    }

    void setGmtOffset(int gmtOffset) {
        mGmtOffset = gmtOffset;
    }
}
