package android.app.usage;

/**
 * The {@code netstats} service. Droiduin keeps no network usage history: detail and summary
 * queries return no buckets, the device and user summaries no traffic over the asked period,
 * and usage callbacks never reach their threshold.
 */
public class NetworkStatsManager {
    private static final NetworkStatsManager INSTANCE = new NetworkStatsManager();

    NetworkStatsManager() {
    }

    /** The process-wide service. */
    @droiduin.Internal
    public static NetworkStatsManager get() {
        return INSTANCE;
    }

    public android.app.usage.NetworkStats queryDetails(int networkType, String subscriberId, long startTime, long endTime) throws android.os.RemoteException, java.lang.SecurityException {
        return new NetworkStats();
    }
    public android.app.usage.NetworkStats queryDetailsForUid(int networkType, String subscriberId, long startTime, long endTime, int uid) throws java.lang.SecurityException {
        return new NetworkStats();
    }
    public android.app.usage.NetworkStats queryDetailsForUidTag(int networkType, String subscriberId, long startTime, long endTime, int uid, int tag) throws java.lang.SecurityException {
        return new NetworkStats();
    }
    public android.app.usage.NetworkStats queryDetailsForUidTagState(int networkType, String subscriberId, long startTime, long endTime, int uid, int tag, int state) throws java.lang.SecurityException {
        return new NetworkStats();
    }
    public android.app.usage.NetworkStats querySummary(int networkType, String subscriberId, long startTime, long endTime) throws android.os.RemoteException, java.lang.SecurityException {
        return new NetworkStats();
    }
    public android.app.usage.NetworkStats.Bucket querySummaryForDevice(int networkType, String subscriberId, long startTime, long endTime) throws android.os.RemoteException, java.lang.SecurityException {
        return NetworkStats.Bucket.empty(startTime, endTime);
    }
    public android.app.usage.NetworkStats.Bucket querySummaryForUser(int networkType, String subscriberId, long startTime, long endTime) throws android.os.RemoteException, java.lang.SecurityException {
        return NetworkStats.Bucket.empty(startTime, endTime);
    }
    public void registerUsageCallback(int networkType, String subscriberId, long thresholdBytes, android.app.usage.NetworkStatsManager.UsageCallback callback) {
    }
    public void registerUsageCallback(int networkType, String subscriberId, long thresholdBytes, android.app.usage.NetworkStatsManager.UsageCallback callback, android.os.Handler handler) {
    }
    public void unregisterUsageCallback(android.app.usage.NetworkStatsManager.UsageCallback callback) {
    }
    public abstract static class UsageCallback {
        public UsageCallback() {
        }
        public abstract void onThresholdReached(int networkType, String subscriberId);
    }
}
