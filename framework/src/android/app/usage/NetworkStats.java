package android.app.usage;

/**
 * Network usage history from {@link NetworkStatsManager}. Droiduin records none, so every
 * result has no buckets.
 */
public final class NetworkStats implements java.lang.AutoCloseable {
    NetworkStats() {
    }
    public void close() {
    }
    public boolean getNextBucket(android.app.usage.NetworkStats.Bucket bucket) {
        return false;
    }
    public boolean hasNextBucket() {
        return false;
    }
    public static class Bucket {
        public static final int DEFAULT_NETWORK_ALL = -1;
        public static final int DEFAULT_NETWORK_NO = 1;
        public static final int DEFAULT_NETWORK_YES = 2;
        public static final int METERED_ALL = -1;
        public static final int METERED_NO = 1;
        public static final int METERED_YES = 2;
        public static final int ROAMING_ALL = -1;
        public static final int ROAMING_NO = 1;
        public static final int ROAMING_YES = 2;
        public static final int STATE_ALL = -1;
        public static final int STATE_DEFAULT = 1;
        public static final int STATE_FOREGROUND = 2;
        public static final int TAG_NONE = 0;
        public static final int UID_ALL = -1;
        public static final int UID_REMOVED = -4;
        public static final int UID_TETHERING = -5;
        private long mStart;
        private long mEnd;

        public Bucket() {
        }

        /** A bucket of no traffic for {@code [start, end)}, all states, networks and uids. */
        static Bucket empty(long start, long end) {
            Bucket b = new Bucket();
            b.mStart = start;
            b.mEnd = end;
            return b;
        }

        public int getDefaultNetworkStatus() {
            return DEFAULT_NETWORK_ALL;
        }
        public long getEndTimeStamp() {
            return mEnd;
        }
        public int getMetered() {
            return METERED_ALL;
        }
        public int getRoaming() {
            return ROAMING_ALL;
        }
        public long getRxBytes() {
            return 0;
        }
        public long getRxPackets() {
            return 0;
        }
        public long getStartTimeStamp() {
            return mStart;
        }
        public int getState() {
            return STATE_ALL;
        }
        public int getTag() {
            return TAG_NONE;
        }
        public long getTxBytes() {
            return 0;
        }
        public long getTxPackets() {
            return 0;
        }
        public int getUid() {
            return UID_ALL;
        }
    }
}
