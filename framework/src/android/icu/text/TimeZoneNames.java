package android.icu.text;

import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Localized time zone names, over the host JDK's CLDR data.
 *
 * <p>The JDK resolves a zone's metazone (shared names such as "Eastern Time") internally and
 * does not expose metazones, so here every name is a zone's own: {@link
 * #getTimeZoneDisplayName} returns the names ICU would find through the zone's metazone, and
 * the metazone methods have no metazones to report ({@link #getMetaZoneID} null, {@link
 * #getAvailableMetaZoneIDs} empty). {@link #getDisplayName} therefore gives ICU's results. A
 * name the JDK lacks (it substitutes a GMT offset) is null, as in ICU. Exemplar locations
 * follow ICU's default rule (the zone ID's last segment, underscores as spaces) in every
 * locale: the JDK has no exemplar city data. {@link #getTZDBInstance} gives the tz database
 * abbreviations (short names only).
 */
public abstract class TimeZoneNames implements java.io.Serializable {
    private static final ConcurrentHashMap<Locale, TimeZoneNames> sInstances =
            new ConcurrentHashMap<>();
    /** The JDK's tz abbreviations are its US English short names (root has none). */
    private static final TimeZoneNames sTzdb = new Jdk(Locale.US, true);

    TimeZoneNames() {
    }
    public abstract java.util.Set<java.lang.String> getAvailableMetaZoneIDs();
    public abstract java.util.Set<java.lang.String> getAvailableMetaZoneIDs(String p0);
    public final String getDisplayName(String tzID, android.icu.text.TimeZoneNames.NameType type, long date) {
        String name = getTimeZoneDisplayName(tzID, type);
        if (name == null) {
            String mzID = getMetaZoneID(tzID, date);
            name = getMetaZoneDisplayName(mzID, type);
        }
        return name;
    }
    public String getExemplarLocationName(String tzID) {
        if (tzID == null || tzID.isEmpty() || tzID.startsWith("Etc/")
                || tzID.startsWith("SystemV/") || tzID.matches(".*/Riyadh8[7-9]")) {
            return null;
        }
        int sep = tzID.lastIndexOf('/');
        if (sep > 0 && sep + 1 < tzID.length()) {
            return tzID.substring(sep + 1).replace('_', ' ');
        }
        return null;
    }
    public static android.icu.text.TimeZoneNames getInstance(android.icu.util.ULocale locale) {
        return getInstance(locale.toLocale());
    }
    public static android.icu.text.TimeZoneNames getInstance(java.util.Locale locale) {
        return sInstances.computeIfAbsent(locale, l -> new Jdk(l, false));
    }
    public abstract String getMetaZoneDisplayName(String p0, android.icu.text.TimeZoneNames.NameType p1);
    public abstract String getMetaZoneID(String p0, long p1);
    public abstract String getReferenceZoneID(String p0, String p1);
    public static android.icu.text.TimeZoneNames getTZDBInstance(android.icu.util.ULocale locale) {
        return sTzdb;
    }
    public abstract String getTimeZoneDisplayName(String p0, android.icu.text.TimeZoneNames.NameType p1);
    public enum NameType {
        EXEMPLAR_LOCATION, LONG_DAYLIGHT, LONG_GENERIC, LONG_STANDARD, SHORT_DAYLIGHT, SHORT_GENERIC, SHORT_STANDARD;
    }

    /** The JDK's names for one locale; {@code tzdb}: short specific names only. */
    private static final class Jdk extends TimeZoneNames {
        private final Locale mLocale;
        private final boolean mTzdb;
        private transient DateTimeFormatter mLongGeneric;
        private transient DateTimeFormatter mShortGeneric;
        private transient DateTimeFormatter mGmt;

        Jdk(Locale locale, boolean tzdb) {
            mLocale = locale;
            mTzdb = tzdb;
        }

        @Override
        public Set<String> getAvailableMetaZoneIDs() {
            return Collections.emptySet();
        }

        @Override
        public Set<String> getAvailableMetaZoneIDs(String tzID) {
            return Collections.emptySet();
        }

        @Override
        public String getMetaZoneDisplayName(String mzID, NameType type) {
            return null;
        }

        @Override
        public String getMetaZoneID(String tzID, long date) {
            return null;
        }

        @Override
        public String getReferenceZoneID(String mzID, String region) {
            return null;
        }

        @Override
        public String getExemplarLocationName(String tzID) {
            return mTzdb ? null : super.getExemplarLocationName(tzID);
        }

        @Override
        public String getTimeZoneDisplayName(String tzID, NameType type) {
            if (tzID == null || tzID.isEmpty() || type == null) {
                return null;
            }
            ZoneId zone;
            try {
                zone = ZoneId.of(tzID, ZoneId.SHORT_IDS);
            } catch (java.time.DateTimeException e) {
                return null;
            }
            if (mTzdb && type != NameType.SHORT_STANDARD && type != NameType.SHORT_DAYLIGHT) {
                return null;
            }
            java.util.TimeZone tz = java.util.TimeZone.getTimeZone(zone);
            String name;
            int offset;
            switch (type) {
                case LONG_STANDARD, SHORT_STANDARD -> {
                    name = tz.getDisplayName(false, type == NameType.LONG_STANDARD
                            ? java.util.TimeZone.LONG : java.util.TimeZone.SHORT, mLocale);
                    offset = tz.getRawOffset();
                }
                case LONG_DAYLIGHT, SHORT_DAYLIGHT -> {
                    name = tz.getDisplayName(true, type == NameType.LONG_DAYLIGHT
                            ? java.util.TimeZone.LONG : java.util.TimeZone.SHORT, mLocale);
                    offset = tz.getRawOffset() + tz.getDSTSavings();
                }
                case LONG_GENERIC, SHORT_GENERIC -> {
                    ZonedDateTime now = ZonedDateTime.now(zone);
                    name = generic(type == NameType.LONG_GENERIC).format(now);
                    offset = now.getOffset().getTotalSeconds() * 1000;
                }
                default -> {
                    return getExemplarLocationName(tzID);
                }
            }
            // The JDK writes a GMT offset where it has no name: ICU has none there. Its minus
            // sign may be U+2212 where the localized GMT format has '-'.
            return name.replace('\u2212', '-').equals(gmt(offset)) ? null : name;
        }

        private synchronized DateTimeFormatter generic(boolean full) {
            if (full) {
                if (mLongGeneric == null) {
                    mLongGeneric = DateTimeFormatter.ofPattern("vvvv", mLocale);
                }
                return mLongGeneric;
            }
            if (mShortGeneric == null) {
                mShortGeneric = DateTimeFormatter.ofPattern("v", mLocale);
            }
            return mShortGeneric;
        }

        /** The JDK's stand-in for a missing name: the localized GMT format of the offset. */
        private String gmt(int offsetMillis) {
            DateTimeFormatter f;
            synchronized (this) {
                if (mGmt == null) {
                    mGmt = DateTimeFormatter.ofPattern("OOOO", mLocale);
                }
                f = mGmt;
            }
            return f.format(ZonedDateTime.now(ZoneOffset.ofTotalSeconds(offsetMillis / 1000)))
                    .replace('\u2212', '-');
        }
    }
}
