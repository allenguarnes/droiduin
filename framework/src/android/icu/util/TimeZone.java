package android.icu.util;

/**
 * ICU time zone over {@link java.util.TimeZone} (the JDK's tzdata): {@link #getTimeZone}
 * and {@link #getDefault} return zones backed by it; unknown ids give
 * {@link #UNKNOWN_ZONE} as ICU does. Zones made by app subclasses keep only the ID and
 * freezing. The system zone IDs, their regions, canonical and equivalent IDs are ICU's own
 * table ({@link ZoneMeta}). Windows IDs are not implemented.
 */
public abstract class TimeZone implements java.lang.Cloneable, android.icu.util.Freezable<android.icu.util.TimeZone>, java.io.Serializable {
    public static final int GENERIC_LOCATION = 7;
    public static final android.icu.util.TimeZone GMT_ZONE =
            new JdkTimeZone(java.util.TimeZone.getTimeZone("GMT")).freeze();
    public static final int LONG = 1;
    public static final int LONG_GENERIC = 3;
    public static final int LONG_GMT = 5;
    public static final int SHORT = 0;
    public static final int SHORT_COMMONLY_USED = 6;
    public static final int SHORT_GENERIC = 2;
    public static final int SHORT_GMT = 4;
    public static final int TIMEZONE_ICU = 0;
    public static final int TIMEZONE_JDK = 1;
    public static final android.icu.util.TimeZone UNKNOWN_ZONE =
            new JdkTimeZone(new java.util.SimpleTimeZone(0, "Etc/Unknown")).freeze();
    public static final String UNKNOWN_ZONE_ID = "Etc/Unknown";
    public TimeZone() {
    }
    public Object clone() {
        try {
            TimeZone other = (TimeZone) super.clone();
            other.mFrozen = false;
            return other;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
    public android.icu.util.TimeZone cloneAsThawed() {
        return (TimeZone) clone();
    }
    public static int countEquivalentIDs(String p0) {
        return ZoneMeta.countEquivalentIds(p0);
    }
    public android.icu.util.TimeZone freeze() {
        mFrozen = true;
        return this;
    }
    public static java.util.Set<java.lang.String> getAvailableIDs(android.icu.util.TimeZone.SystemTimeZoneType p0, String p1, Integer p2) {
        return ZoneMeta.availableIds(p0, p1, p2);
    }
    public static String[] getAvailableIDs(int p0) {
        return ZoneMeta.availableIds(SystemTimeZoneType.ANY, null, p0).toArray(new String[0]);
    }
    public static String[] getAvailableIDs(String p0) {
        return ZoneMeta.availableIds(SystemTimeZoneType.ANY, p0, null).toArray(new String[0]);
    }
    public static String[] getAvailableIDs() {
        return ZoneMeta.availableIds(SystemTimeZoneType.ANY, null, null).toArray(new String[0]);
    }
    public static String getCanonicalID(String p0) {
        return getCanonicalID(p0, null);
    }
    public static String getCanonicalID(String p0, boolean[] p1) {
        String canonical = null;
        boolean system = false;
        if (p0 != null && !p0.isEmpty()) {
            if (p0.equals(UNKNOWN_ZONE_ID)) {
                // Canonical, but not a system zone.
                canonical = UNKNOWN_ZONE_ID;
            } else {
                canonical = ZoneMeta.canonicalCldrId(p0);
                system = canonical != null;
                if (!system) {
                    canonical = ZoneMeta.customId(p0);
                }
            }
        }
        if (p1 != null) {
            p1[0] = system;
        }
        return canonical;
    }
    public int getDSTSavings() {
        if (useDaylightTime()) {
            return 3600000;
        }
        return 0;
    }
    public static android.icu.util.TimeZone getDefault() {
        return new JdkTimeZone(java.util.TimeZone.getDefault());
    }
    public final String getDisplayName() {
        return getDisplayName(false, LONG, java.util.Locale.getDefault(java.util.Locale.Category.DISPLAY));
    }
    public final String getDisplayName(java.util.Locale p0) {
        return getDisplayName(false, LONG, p0);
    }
    public final String getDisplayName(android.icu.util.ULocale p0) {
        return getDisplayName(false, LONG, p0.toLocale());
    }
    public final String getDisplayName(boolean p0, int p1) {
        return getDisplayName(p0, p1, java.util.Locale.getDefault(java.util.Locale.Category.DISPLAY));
    }
    public String getDisplayName(boolean p0, int p1, java.util.Locale p2) {
        // The JDK has the specific names only: generic and location styles use them too.
        java.util.TimeZone jdk = java.util.TimeZone.getTimeZone(getID());
        return jdk.getDisplayName(p0, p1 == SHORT || p1 == SHORT_GENERIC || p1 == SHORT_GMT
                || p1 == SHORT_COMMONLY_USED ? java.util.TimeZone.SHORT : java.util.TimeZone.LONG,
                p2);
    }
    public String getDisplayName(boolean p0, int p1, android.icu.util.ULocale p2) {
        return getDisplayName(p0, p1, p2.toLocale());
    }
    public static String getEquivalentID(String p0, int p1) {
        return ZoneMeta.equivalentId(p0, p1);
    }
    public static android.icu.util.TimeZone getFrozenTimeZone(String p0) {
        return getTimeZone(p0).freeze();
    }
    public String getID() {
        return mID;
    }
    public static String getIDForWindowsID(String p0, String p1) {
        throw new droiduin.NotImplemented("android.icu.util.TimeZone#getIDForWindowsID(java.lang.String,java.lang.String)");
    }
    public static String getIanaID(String p0) {
        String iana = p0 == null || p0.isEmpty() ? null : ZoneMeta.ianaId(p0);
        return iana == null ? UNKNOWN_ZONE_ID : iana;
    }
    public abstract int getOffset(int p0, int p1, int p2, int p3, int p4, int p5);
    public int getOffset(long p0) {
        int[] offsets = new int[2];
        getOffset(p0, false, offsets);
        return offsets[0] + offsets[1];
    }
    public void getOffset(long p0, boolean p1, int[] p2) {
        // From the rule-based offset of the local wall time (p1: p0 is local, else UTC).
        p2[0] = getRawOffset();
        long local = p1 ? p0 : p0 + p2[0];
        java.util.GregorianCalendar cal = new java.util.GregorianCalendar(
                java.util.TimeZone.getTimeZone("UTC"));
        cal.setTimeInMillis(local);
        p2[1] = getOffset(cal.get(java.util.Calendar.ERA), cal.get(java.util.Calendar.YEAR),
                cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH),
                cal.get(java.util.Calendar.DAY_OF_WEEK),
                (int) Math.floorMod(local, 86400000L)) - p2[0];
    }
    public abstract int getRawOffset();
    public static String getRegion(String p0) {
        // Etc/Unknown is in the table but not a system zone.
        String region = p0.equals(UNKNOWN_ZONE_ID) ? null : ZoneMeta.region(p0);
        if (region == null) {
            throw new IllegalArgumentException("Unknown system zone id: " + p0);
        }
        return region;
    }
    public static String getTZDataVersion() {
        // The version of the rules the zones follow: the JDK's tzdata.
        return java.time.zone.ZoneRulesProvider.getVersions("Etc/UTC").lastKey();
    }
    public static android.icu.util.TimeZone getTimeZone(String p0) {
        return getTimeZone(p0, TIMEZONE_ICU);
    }
    public static android.icu.util.TimeZone getTimeZone(String p0, int p1) {
        if (p0 == null) {
            throw new NullPointerException();
        }
        java.util.TimeZone jdk = java.util.TimeZone.getTimeZone(p0);
        if (jdk.getID().equals("GMT") && !p0.equals("GMT")) {
            // The JDK answers GMT for ids it does not know; ICU the unknown zone.
            return UNKNOWN_ZONE.cloneAsThawed();
        }
        return new JdkTimeZone(jdk);
    }
    public static String getWindowsID(String p0) {
        throw new droiduin.NotImplemented("android.icu.util.TimeZone#getWindowsID(java.lang.String)");
    }
    public boolean hasSameRules(android.icu.util.TimeZone p0) {
        return p0 != null && getRawOffset() == p0.getRawOffset()
                && useDaylightTime() == p0.useDaylightTime();
    }
    public abstract boolean inDaylightTime(java.util.Date p0);
    public boolean isFrozen() {
        return mFrozen;
    }
    public boolean observesDaylightTime() {
        return useDaylightTime();
    }
    public void setID(String p0) {
        if (p0 == null) {
            throw new NullPointerException();
        }
        if (mFrozen) {
            throw new UnsupportedOperationException("Attempt to modify a frozen TimeZone instance.");
        }
        mID = p0;
    }
    public abstract void setRawOffset(int p0);
    public abstract boolean useDaylightTime();
    public enum SystemTimeZoneType {
        ANY, CANONICAL, CANONICAL_LOCATION;
    }

    private String mID = "";
    private boolean mFrozen;

    /** For zones of the given id (package subclasses). */
    TimeZone(String id) {
        mID = id;
    }

    /** Fails on a frozen zone (ICU's mutators). */
    final void checkMutable() {
        if (mFrozen) {
            throw new UnsupportedOperationException("Attempt to modify a frozen TimeZone instance.");
        }
    }

    @Override
    public boolean equals(Object obj) {
        return this == obj || obj != null && getClass() == obj.getClass()
                && mID.equals(((TimeZone) obj).mID);
    }

    @Override
    public int hashCode() {
        return mID.hashCode();
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "[id=" + mID + "]";
    }
}
