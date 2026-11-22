package android.app.usage;

/**
 * The {@code usagestats} service: the desktop records no Android usage history, so every
 * query is empty (as on Android for an app without usage access to other apps' data) and the
 * app is always active (standby bucket {@link #STANDBY_BUCKET_ACTIVE}, never inactive).
 */
public final class UsageStatsManager {
    public static final String EXTRA_EVENT_ACTION = "android.app.usage.extra.EVENT_ACTION";
    public static final String EXTRA_EVENT_CATEGORY = "android.app.usage.extra.EVENT_CATEGORY";
    public static final int INTERVAL_BEST = 4;
    public static final int INTERVAL_DAILY = 0;
    public static final int INTERVAL_MONTHLY = 2;
    public static final int INTERVAL_WEEKLY = 1;
    public static final int INTERVAL_YEARLY = 3;
    public static final int STANDBY_BUCKET_ACTIVE = 10;
    public static final int STANDBY_BUCKET_FREQUENT = 30;
    public static final int STANDBY_BUCKET_RARE = 40;
    public static final int STANDBY_BUCKET_RESTRICTED = 45;
    public static final int STANDBY_BUCKET_WORKING_SET = 20;
    private static final UsageStatsManager INSTANCE = new UsageStatsManager();

    UsageStatsManager() {
    }

    /** The process-wide service. */
    @droiduin.Internal
    public static UsageStatsManager get() {
        return INSTANCE;
    }

    public int getAppStandbyBucket() {
        return STANDBY_BUCKET_ACTIVE;
    }
    public boolean isAppInactive(String p0) {
        return false;
    }
    public java.util.Map<java.lang.String, android.app.usage.UsageStats> queryAndAggregateUsageStats(long p0, long p1) {
        return new java.util.HashMap<>();
    }
    public java.util.List<android.app.usage.ConfigurationStats> queryConfigurations(int p0, long p1, long p2) {
        return new java.util.ArrayList<>();
    }
    public java.util.List<android.app.usage.EventStats> queryEventStats(int p0, long p1, long p2) {
        return new java.util.ArrayList<>();
    }
    public android.app.usage.UsageEvents queryEvents(long p0, long p1) {
        return new UsageEvents();
    }
    public android.app.usage.UsageEvents queryEvents(android.app.usage.UsageEventsQuery p0) {
        return new UsageEvents();
    }
    public android.app.usage.UsageEvents queryEventsForSelf(long p0, long p1) {
        return new UsageEvents();
    }
    public java.util.List<android.app.usage.UsageStats> queryUsageStats(int p0, long p1, long p2) {
        return new java.util.ArrayList<>();
    }
}
