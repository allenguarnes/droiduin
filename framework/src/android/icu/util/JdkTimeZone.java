package android.icu.util;

/** An ICU {@link TimeZone} backed by a {@link java.util.TimeZone} of the same id. */
final class JdkTimeZone extends TimeZone {
    private java.util.TimeZone mJdk;

    JdkTimeZone(java.util.TimeZone jdk) {
        super(jdk.getID());
        mJdk = jdk;
    }

    /** A JDK zone with {@code zone}'s rules: a copy of its own, or the JDK's zone of its ID. */
    static java.util.TimeZone toJdk(TimeZone zone) {
        if (zone instanceof JdkTimeZone z) {
            return (java.util.TimeZone) z.mJdk.clone();
        }
        return java.util.TimeZone.getTimeZone(zone.getID());
    }

    @Override
    public int getOffset(int era, int year, int month, int day, int dayOfWeek,
            int milliseconds) {
        return mJdk.getOffset(era, year, month, day, dayOfWeek, milliseconds);
    }

    @Override
    public int getOffset(long date) {
        return mJdk.getOffset(date);
    }

    @Override
    public void getOffset(long date, boolean local, int[] offsets) {
        offsets[0] = mJdk.getRawOffset();
        if (!local) {
            offsets[1] = mJdk.getOffset(date) - offsets[0];
            return;
        }
        // A local wall time: the offset in force at that wall time (earlier one on overlap).
        int dst = mJdk.getOffset(date - offsets[0]) - offsets[0];
        offsets[1] = mJdk.getOffset(date - offsets[0] - dst) - offsets[0];
    }

    @Override
    public int getRawOffset() {
        return mJdk.getRawOffset();
    }

    @Override
    public void setRawOffset(int offsetMillis) {
        checkMutable();
        mJdk = (java.util.TimeZone) mJdk.clone();
        mJdk.setRawOffset(offsetMillis);
    }

    @Override
    public boolean useDaylightTime() {
        return mJdk.useDaylightTime();
    }

    @Override
    public boolean observesDaylightTime() {
        return mJdk.observesDaylightTime();
    }

    @Override
    public boolean inDaylightTime(java.util.Date date) {
        return mJdk.inDaylightTime(date);
    }

    @Override
    public int getDSTSavings() {
        return mJdk.getDSTSavings();
    }

    @Override
    public void setID(String id) {
        super.setID(id);
        mJdk = (java.util.TimeZone) mJdk.clone();
        mJdk.setID(id);
    }

    @Override
    public String getDisplayName(boolean daylight, int style, java.util.Locale locale) {
        return mJdk.getDisplayName(daylight, style == SHORT || style == SHORT_GENERIC
                || style == SHORT_GMT || style == SHORT_COMMONLY_USED
                ? java.util.TimeZone.SHORT : java.util.TimeZone.LONG, locale);
    }

    @Override
    public boolean hasSameRules(TimeZone other) {
        return other instanceof JdkTimeZone z ? mJdk.hasSameRules(z.mJdk)
                : super.hasSameRules(other);
    }

    @Override
    public Object clone() {
        JdkTimeZone other = (JdkTimeZone) super.clone();
        other.mJdk = (java.util.TimeZone) mJdk.clone();
        return other;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof JdkTimeZone z && getID().equals(z.getID())
                && mJdk.hasSameRules(z.mJdk);
    }

    @Override
    public int hashCode() {
        return getID().hashCode();
    }
}
