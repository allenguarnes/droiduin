package android.app.job;

import android.content.Intent;
import android.os.PersistableBundle;

/**
 * A unit of work for {@link JobScheduler#enqueue}: an Intent and/or extras, handed out by
 * {@link JobParameters#dequeueWork}. Parceling is not implemented.
 */
public final class JobWorkItem implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.app.job.JobWorkItem> CREATOR = null;

    private final Intent mIntent;
    private final PersistableBundle mExtras;
    private final long mNetworkDownloadBytes;
    private final long mNetworkUploadBytes;
    private final long mMinimumChunkBytes;
    /** Times {@link JobParameters#dequeueWork} handed this item out. */
    int mDeliveryCount;

    public JobWorkItem(android.content.Intent intent) {
        this(intent, JobInfo.NETWORK_BYTES_UNKNOWN, JobInfo.NETWORK_BYTES_UNKNOWN);
    }
    public JobWorkItem(android.content.Intent intent, long downloadBytes, long uploadBytes) {
        this(intent, downloadBytes, uploadBytes, JobInfo.NETWORK_BYTES_UNKNOWN);
    }
    public JobWorkItem(android.content.Intent intent, long downloadBytes, long uploadBytes, long minimumChunkBytes) {
        this(intent, PersistableBundle.EMPTY, downloadBytes, uploadBytes, minimumChunkBytes);
    }

    private JobWorkItem(Intent intent, PersistableBundle extras, long downloadBytes,
            long uploadBytes, long minimumChunkBytes) {
        if (minimumChunkBytes != JobInfo.NETWORK_BYTES_UNKNOWN && minimumChunkBytes <= 0) {
            throw new IllegalArgumentException("Minimum chunk size must be positive");
        }
        mIntent = intent;
        mExtras = extras;
        mNetworkDownloadBytes = downloadBytes;
        mNetworkUploadBytes = uploadBytes;
        mMinimumChunkBytes = minimumChunkBytes;
    }

    public int describeContents() {
        return 0;
    }
    public int getDeliveryCount() {
        return mDeliveryCount;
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
    public android.content.Intent getIntent() {
        return mIntent;
    }
    public long getMinimumNetworkChunkBytes() {
        return mMinimumChunkBytes;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.app.job.JobWorkItem#writeToParcel(android.os.Parcel,int)");
    }

    @Override
    public String toString() {
        return "JobWorkItem{intent=" + mIntent + " dcount=" + mDeliveryCount + "}";
    }

    public static final class Builder {
        private Intent mIntent;
        private PersistableBundle mExtras = PersistableBundle.EMPTY;
        private long mDownloadBytes = JobInfo.NETWORK_BYTES_UNKNOWN;
        private long mUploadBytes = JobInfo.NETWORK_BYTES_UNKNOWN;
        private long mMinimumChunkBytes = JobInfo.NETWORK_BYTES_UNKNOWN;

        public Builder() {
        }
        public android.app.job.JobWorkItem build() {
            return new JobWorkItem(mIntent, mExtras, mDownloadBytes, mUploadBytes,
                    mMinimumChunkBytes);
        }
        public android.app.job.JobWorkItem.Builder setEstimatedNetworkBytes(long downloadBytes, long uploadBytes) {
            mDownloadBytes = downloadBytes;
            mUploadBytes = uploadBytes;
            return this;
        }
        public android.app.job.JobWorkItem.Builder setExtras(android.os.PersistableBundle extras) {
            mExtras = java.util.Objects.requireNonNull(extras);
            return this;
        }
        public android.app.job.JobWorkItem.Builder setIntent(android.content.Intent intent) {
            mIntent = intent;
            return this;
        }
        public android.app.job.JobWorkItem.Builder setMinimumNetworkChunkBytes(long chunkSizeBytes) {
            mMinimumChunkBytes = chunkSizeBytes;
            return this;
        }
    }
}
