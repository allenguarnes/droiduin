package android.app.job;

import android.content.ClipData;
import android.content.ComponentName;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Bundle;
import android.os.PersistableBundle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * A job description built with {@link Builder}: the {@link JobService} to run, timing (minimum
 * latency, override deadline, period and flex, back-off) and constraints. The in-process
 * scheduler ({@link JobSchedulerImpl}) decides from these when a job runs. Values follow AOSP's
 * defaults and clamps; parceling is not implemented.
 */
public class JobInfo implements android.os.Parcelable {
    public static final int BACKOFF_POLICY_EXPONENTIAL = 1;
    public static final int BACKOFF_POLICY_LINEAR = 0;
    public static final android.os.Parcelable.Creator<android.app.job.JobInfo> CREATOR = null;
    public static final long DEFAULT_INITIAL_BACKOFF_MILLIS = 30000L;
    public static final long MAX_BACKOFF_DELAY_MILLIS = 18000000L;
    public static final int NETWORK_BYTES_UNKNOWN = -1;
    public static final int NETWORK_TYPE_ANY = 1;
    public static final int NETWORK_TYPE_CELLULAR = 4;
    @Deprecated public static final int NETWORK_TYPE_METERED = 4;
    public static final int NETWORK_TYPE_NONE = 0;
    public static final int NETWORK_TYPE_NOT_ROAMING = 3;
    public static final int NETWORK_TYPE_UNMETERED = 2;
    public static final int PRIORITY_DEFAULT = 300;
    public static final int PRIORITY_HIGH = 400;
    public static final int PRIORITY_LOW = 200;
    public static final int PRIORITY_MAX = 500;
    public static final int PRIORITY_MIN = 100;

    private static final long MIN_PERIOD_MILLIS = 15 * 60 * 1000L;
    private static final long MIN_FLEX_MILLIS = 5 * 60 * 1000L;
    /** Flex is at least this percentage of the period (AOSP {@code MIN_FLEX_PERCENTAGE}). */
    private static final long MIN_FLEX_PERCENT = 5;

    private final int mJobId;
    private final ComponentName mService;
    private final PersistableBundle mExtras;
    private final Bundle mTransientExtras;
    private final ClipData mClipData;
    private final int mClipGrantFlags;
    private final int mNetworkType;
    private final NetworkRequest mNetworkRequest;
    private final long mNetworkDownloadBytes;
    private final long mNetworkUploadBytes;
    private final long mMinimumNetworkChunkBytes;
    private final boolean mRequiresCharging;
    private final boolean mRequiresDeviceIdle;
    private final boolean mRequiresBatteryNotLow;
    private final boolean mRequiresStorageNotLow;
    private final TriggerContentUri[] mTriggerContentUris;
    private final long mTriggerContentUpdateDelay;
    private final long mTriggerContentMaxDelay;
    private final long mMinLatencyMillis;
    private final long mMaxExecutionDelayMillis;
    private final boolean mHasLateConstraint;
    private final boolean mPeriodic;
    private final long mIntervalMillis;
    private final long mFlexMillis;
    private final boolean mPersisted;
    private final long mInitialBackoffMillis;
    private final int mBackoffPolicy;
    private final int mPriority;
    private final boolean mExpedited;
    private final boolean mUserInitiated;
    private final boolean mPrefetch;
    private final boolean mImportantWhileForeground;
    private final Set<String> mDebugTags;
    private final String mTraceTag;

    private JobInfo(Builder b) {
        mJobId = b.mJobId;
        mService = b.mService;
        mExtras = b.mExtras;
        mTransientExtras = b.mTransientExtras;
        mClipData = b.mClipData;
        mClipGrantFlags = b.mClipGrantFlags;
        mNetworkType = b.mNetworkType;
        mNetworkRequest = b.mNetworkRequest;
        mNetworkDownloadBytes = b.mNetworkDownloadBytes;
        mNetworkUploadBytes = b.mNetworkUploadBytes;
        mMinimumNetworkChunkBytes = b.mMinimumNetworkChunkBytes;
        mRequiresCharging = b.mRequiresCharging;
        mRequiresDeviceIdle = b.mRequiresDeviceIdle;
        mRequiresBatteryNotLow = b.mRequiresBatteryNotLow;
        mRequiresStorageNotLow = b.mRequiresStorageNotLow;
        mTriggerContentUris = b.mTriggerContentUris.isEmpty() ? null
                : b.mTriggerContentUris.toArray(new TriggerContentUri[0]);
        mTriggerContentUpdateDelay = b.mTriggerContentUpdateDelay;
        mTriggerContentMaxDelay = b.mTriggerContentMaxDelay;
        mMinLatencyMillis = b.mMinLatencyMillis;
        mMaxExecutionDelayMillis = b.mMaxExecutionDelayMillis;
        mHasLateConstraint = b.mHasLateConstraint;
        mPeriodic = b.mPeriodic;
        mIntervalMillis = b.mIntervalMillis;
        mFlexMillis = b.mFlexMillis;
        mPersisted = b.mPersisted;
        mInitialBackoffMillis = b.mInitialBackoffMillis;
        mBackoffPolicy = b.mBackoffPolicy;
        mPriority = b.mPriority;
        mExpedited = b.mExpedited;
        mUserInitiated = b.mUserInitiated;
        mPrefetch = b.mPrefetch;
        mImportantWhileForeground = b.mImportantWhileForeground;
        mDebugTags = Collections.unmodifiableSet(new LinkedHashSet<>(b.mDebugTags));
        mTraceTag = b.mTraceTag;
    }

    public int describeContents() {
        return 0;
    }
    public int getBackoffPolicy() {
        return mBackoffPolicy;
    }
    public android.content.ClipData getClipData() {
        return mClipData;
    }
    public int getClipGrantFlags() {
        return mClipGrantFlags;
    }
    public java.util.Set<java.lang.String> getDebugTags() {
        return mDebugTags;
    }
    public long getEstimatedNetworkDownloadBytes() {
        return mNetworkDownloadBytes;
    }
    public long getEstimatedNetworkUploadBytes() {
        return mNetworkUploadBytes;
    }
    public android.os.PersistableBundle getExtras() {
        return mExtras;
    }
    public long getFlexMillis() {
        return mFlexMillis;
    }
    public int getId() {
        return mJobId;
    }
    public long getInitialBackoffMillis() {
        return mInitialBackoffMillis;
    }
    public long getIntervalMillis() {
        return mIntervalMillis;
    }
    public long getMaxExecutionDelayMillis() {
        return mMaxExecutionDelayMillis;
    }
    public static final long getMinFlexMillis() {
        return MIN_FLEX_MILLIS;
    }
    public long getMinLatencyMillis() {
        return mMinLatencyMillis;
    }
    /** Whether {@link Builder#setOverrideDeadline} was called. */
    boolean hasLateConstraint() {
        return mHasLateConstraint;
    }
    public static final long getMinPeriodMillis() {
        return MIN_PERIOD_MILLIS;
    }
    public long getMinimumNetworkChunkBytes() {
        return mMinimumNetworkChunkBytes;
    }
    @Deprecated public int getNetworkType() {
        return mNetworkType;
    }
    public int getPriority() {
        return mPriority;
    }
    /** The request given to {@link Builder#setRequiredNetwork}; null for a network type only. */
    public android.net.NetworkRequest getRequiredNetwork() {
        return mNetworkRequest;
    }
    public android.content.ComponentName getService() {
        return mService;
    }
    public String getTraceTag() {
        return mTraceTag;
    }
    public android.os.Bundle getTransientExtras() {
        return mTransientExtras;
    }
    public long getTriggerContentMaxDelay() {
        return mTriggerContentMaxDelay;
    }
    public long getTriggerContentUpdateDelay() {
        return mTriggerContentUpdateDelay;
    }
    public android.app.job.JobInfo.TriggerContentUri[] getTriggerContentUris() {
        return mTriggerContentUris;
    }
    public boolean isExpedited() {
        return mExpedited;
    }
    @Deprecated public boolean isImportantWhileForeground() {
        return mImportantWhileForeground;
    }
    public boolean isPeriodic() {
        return mPeriodic;
    }
    public boolean isPersisted() {
        return mPersisted;
    }
    public boolean isPrefetch() {
        return mPrefetch;
    }
    public boolean isRequireBatteryNotLow() {
        return mRequiresBatteryNotLow;
    }
    public boolean isRequireCharging() {
        return mRequiresCharging;
    }
    public boolean isRequireDeviceIdle() {
        return mRequiresDeviceIdle;
    }
    public boolean isRequireStorageNotLow() {
        return mRequiresStorageNotLow;
    }
    public boolean isUserInitiated() {
        return mUserInitiated;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.app.job.JobInfo#writeToParcel(android.os.Parcel,int)");
    }

    @Override
    public String toString() {
        return "(job:" + mJobId + "/" + mService.flattenToShortString() + ")";
    }

    public static final class Builder {
        private final int mJobId;
        private final ComponentName mService;
        private PersistableBundle mExtras = PersistableBundle.EMPTY;
        private Bundle mTransientExtras = Bundle.EMPTY;
        private ClipData mClipData;
        private int mClipGrantFlags;
        private int mNetworkType = NETWORK_TYPE_NONE;
        private NetworkRequest mNetworkRequest;
        private long mNetworkDownloadBytes = NETWORK_BYTES_UNKNOWN;
        private long mNetworkUploadBytes = NETWORK_BYTES_UNKNOWN;
        private long mMinimumNetworkChunkBytes = NETWORK_BYTES_UNKNOWN;
        private boolean mRequiresCharging;
        private boolean mRequiresDeviceIdle;
        private boolean mRequiresBatteryNotLow;
        private boolean mRequiresStorageNotLow;
        private final ArrayList<TriggerContentUri> mTriggerContentUris = new ArrayList<>();
        private long mTriggerContentUpdateDelay = -1;
        private long mTriggerContentMaxDelay = -1;
        private long mMinLatencyMillis;
        private long mMaxExecutionDelayMillis;
        private boolean mHasEarlyConstraint;
        private boolean mHasLateConstraint;
        private boolean mPeriodic;
        private long mIntervalMillis;
        private long mFlexMillis;
        private boolean mPersisted;
        private long mInitialBackoffMillis = DEFAULT_INITIAL_BACKOFF_MILLIS;
        private int mBackoffPolicy = BACKOFF_POLICY_EXPONENTIAL;
        private boolean mBackoffPolicySet;
        private int mPriority = PRIORITY_DEFAULT;
        private boolean mExpedited;
        private boolean mUserInitiated;
        private boolean mPrefetch;
        private boolean mImportantWhileForeground;
        private final LinkedHashSet<String> mDebugTags = new LinkedHashSet<>();
        private String mTraceTag;

        public Builder(int jobId, android.content.ComponentName jobService) {
            mJobId = jobId;
            mService = jobService;
        }
        public android.app.job.JobInfo.Builder addDebugTag(String tag) {
            mDebugTags.add(Objects.requireNonNull(tag).trim());
            return this;
        }
        public android.app.job.JobInfo.Builder addTriggerContentUri(android.app.job.JobInfo.TriggerContentUri uri) {
            mTriggerContentUris.add(Objects.requireNonNull(uri));
            return this;
        }
        public android.app.job.JobInfo build() {
            if (mService == null) {
                throw new IllegalArgumentException("No service given");
            }
            if (mPeriodic) {
                if (mHasEarlyConstraint) {
                    throw new IllegalArgumentException(
                            "Can't call setMinimumLatency() on a periodic job");
                }
                if (mHasLateConstraint) {
                    throw new IllegalArgumentException(
                            "Can't call setOverrideDeadline() on a periodic job.");
                }
                if (!mTriggerContentUris.isEmpty()) {
                    throw new IllegalArgumentException(
                            "Can't call addTriggerContentUri() on a periodic job");
                }
            }
            if (mPersisted && !mTriggerContentUris.isEmpty()) {
                throw new IllegalArgumentException(
                        "Can't call addTriggerContentUri() on a persisted job");
            }
            if (mBackoffPolicySet && mRequiresDeviceIdle) {
                throw new IllegalArgumentException("An idle mode job will not respect any"
                        + " back-off policy, so calling setBackoffCriteria with"
                        + " setRequiresDeviceIdle is an error.");
            }
            if (mExpedited && mPriority == PRIORITY_DEFAULT) {
                mPriority = PRIORITY_MAX;
            }
            return new JobInfo(this);
        }
        public android.app.job.JobInfo.Builder removeDebugTag(String tag) {
            mDebugTags.remove(tag);
            return this;
        }
        public android.app.job.JobInfo.Builder setBackoffCriteria(long initialBackoffMillis, int backoffPolicy) {
            // AOSP raises a back-off below 10 s to 10 s.
            mInitialBackoffMillis = Math.max(10_000L, initialBackoffMillis);
            mBackoffPolicy = backoffPolicy;
            mBackoffPolicySet = true;
            return this;
        }
        public android.app.job.JobInfo.Builder setClipData(android.content.ClipData clip, int grantFlags) {
            mClipData = clip;
            mClipGrantFlags = grantFlags;
            return this;
        }
        public android.app.job.JobInfo.Builder setEstimatedNetworkBytes(long downloadBytes, long uploadBytes) {
            mNetworkDownloadBytes = downloadBytes;
            mNetworkUploadBytes = uploadBytes;
            return this;
        }
        public android.app.job.JobInfo.Builder setExpedited(boolean expedited) {
            mExpedited = expedited;
            return this;
        }
        public android.app.job.JobInfo.Builder setExtras(android.os.PersistableBundle extras) {
            mExtras = extras;
            return this;
        }
        @Deprecated public android.app.job.JobInfo.Builder setImportantWhileForeground(boolean importantWhileForeground) {
            mImportantWhileForeground = importantWhileForeground;
            return this;
        }
        public android.app.job.JobInfo.Builder setMinimumLatency(long minLatencyMillis) {
            mMinLatencyMillis = minLatencyMillis;
            mHasEarlyConstraint = true;
            return this;
        }
        public android.app.job.JobInfo.Builder setMinimumNetworkChunkBytes(long chunkSizeBytes) {
            mMinimumNetworkChunkBytes = chunkSizeBytes;
            return this;
        }
        public android.app.job.JobInfo.Builder setOverrideDeadline(long maxExecutionDelayMillis) {
            mMaxExecutionDelayMillis = maxExecutionDelayMillis;
            mHasLateConstraint = true;
            return this;
        }
        public android.app.job.JobInfo.Builder setPeriodic(long intervalMillis) {
            return setPeriodic(intervalMillis, intervalMillis);
        }
        public android.app.job.JobInfo.Builder setPeriodic(long intervalMillis, long flexMillis) {
            long interval = Math.max(intervalMillis, MIN_PERIOD_MILLIS);
            long minFlex = Math.max(MIN_FLEX_MILLIS, interval * MIN_FLEX_PERCENT / 100);
            mPeriodic = true;
            mIntervalMillis = interval;
            mFlexMillis = Math.min(Math.max(flexMillis, minFlex), interval);
            return this;
        }
        public android.app.job.JobInfo.Builder setPersisted(boolean isPersisted) {
            mPersisted = isPersisted;
            return this;
        }
        public android.app.job.JobInfo.Builder setPrefetch(boolean prefetch) {
            mPrefetch = prefetch;
            return this;
        }
        public android.app.job.JobInfo.Builder setPriority(int priority) {
            mPriority = priority;
            return this;
        }
        public android.app.job.JobInfo.Builder setRequiredNetwork(android.net.NetworkRequest networkRequest) {
            mNetworkRequest = networkRequest;
            mNetworkType = networkRequest != null ? NETWORK_TYPE_ANY : NETWORK_TYPE_NONE;
            return this;
        }
        public android.app.job.JobInfo.Builder setRequiredNetworkType(int networkType) {
            mNetworkType = networkType;
            mNetworkRequest = null;
            return this;
        }
        public android.app.job.JobInfo.Builder setRequiresBatteryNotLow(boolean batteryNotLow) {
            mRequiresBatteryNotLow = batteryNotLow;
            return this;
        }
        public android.app.job.JobInfo.Builder setRequiresCharging(boolean requiresCharging) {
            mRequiresCharging = requiresCharging;
            return this;
        }
        public android.app.job.JobInfo.Builder setRequiresDeviceIdle(boolean requiresDeviceIdle) {
            mRequiresDeviceIdle = requiresDeviceIdle;
            return this;
        }
        public android.app.job.JobInfo.Builder setRequiresStorageNotLow(boolean storageNotLow) {
            mRequiresStorageNotLow = storageNotLow;
            return this;
        }
        public android.app.job.JobInfo.Builder setTraceTag(String traceTag) {
            mTraceTag = traceTag;
            return this;
        }
        public android.app.job.JobInfo.Builder setTransientExtras(android.os.Bundle extras) {
            mTransientExtras = extras;
            return this;
        }
        public android.app.job.JobInfo.Builder setTriggerContentMaxDelay(long durationMs) {
            mTriggerContentMaxDelay = durationMs;
            return this;
        }
        public android.app.job.JobInfo.Builder setTriggerContentUpdateDelay(long durationMs) {
            mTriggerContentUpdateDelay = durationMs;
            return this;
        }
        public android.app.job.JobInfo.Builder setUserInitiated(boolean userInitiated) {
            mUserInitiated = userInitiated;
            return this;
        }
    }

    public static final class TriggerContentUri implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.app.job.JobInfo.TriggerContentUri> CREATOR = null;
        public static final int FLAG_NOTIFY_FOR_DESCENDANTS = 1;

        private final Uri mUri;
        private final int mFlags;

        public TriggerContentUri(android.net.Uri uri, int flags) {
            mUri = Objects.requireNonNull(uri);
            mFlags = flags;
        }
        public int describeContents() {
            return 0;
        }
        public int getFlags() {
            return mFlags;
        }
        public android.net.Uri getUri() {
            return mUri;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.app.job.JobInfo.TriggerContentUri#writeToParcel(android.os.Parcel,int)");
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof TriggerContentUri t && mUri.equals(t.mUri) && mFlags == t.mFlags;
        }

        @Override
        public int hashCode() {
            return mUri.hashCode() ^ mFlags;
        }
    }
}
