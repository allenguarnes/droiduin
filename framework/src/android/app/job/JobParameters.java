package android.app.job;

/**
 * What a running job's {@link JobService} gets: the job's id, namespace and extras, why it was
 * stopped, and its queue of {@link JobWorkItem}s (from {@link JobScheduler#enqueue}). Made by
 * {@link JobSchedulerImpl} for each execution. There is no network object (no connectivity
 * service yet) and parceling is not implemented.
 */
public class JobParameters implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.app.job.JobParameters> CREATOR = null;
    public static final int STOP_REASON_APP_STANDBY = 12;
    public static final int STOP_REASON_BACKGROUND_RESTRICTION = 11;
    public static final int STOP_REASON_CANCELLED_BY_APP = 1;
    public static final int STOP_REASON_CONSTRAINT_BATTERY_NOT_LOW = 5;
    public static final int STOP_REASON_CONSTRAINT_CHARGING = 6;
    public static final int STOP_REASON_CONSTRAINT_CONNECTIVITY = 7;
    public static final int STOP_REASON_CONSTRAINT_DEVICE_IDLE = 8;
    public static final int STOP_REASON_CONSTRAINT_STORAGE_NOT_LOW = 9;
    public static final int STOP_REASON_DEVICE_STATE = 4;
    public static final int STOP_REASON_ESTIMATED_APP_LAUNCH_TIME_CHANGED = 15;
    public static final int STOP_REASON_PREEMPT = 2;
    public static final int STOP_REASON_QUOTA = 10;
    public static final int STOP_REASON_SYSTEM_PROCESSING = 14;
    public static final int STOP_REASON_TIMEOUT = 3;
    public static final int STOP_REASON_TIMEOUT_ABANDONED = 16;
    public static final int STOP_REASON_UNDEFINED = 0;
    public static final int STOP_REASON_USER = 13;

    /** The execution this belongs to; {@link JobService#jobFinished} reports to it. */
    final JobSchedulerImpl.Execution mExecution;
    private final JobInfo mInfo;
    private final String mNamespace;
    private final boolean mOverrideDeadlineExpired;
    int mStopReason = STOP_REASON_UNDEFINED;

    JobParameters(JobSchedulerImpl.Execution execution, JobInfo info, String namespace,
            boolean overrideDeadlineExpired) {
        mExecution = execution;
        mInfo = info;
        mNamespace = namespace;
        mOverrideDeadlineExpired = overrideDeadlineExpired;
    }

    public void completeWork(android.app.job.JobWorkItem work) {
        mExecution.completeWork(work);
    }
    public android.app.job.JobWorkItem dequeueWork() {
        return mExecution.dequeueWork();
    }
    public int describeContents() {
        return 0;
    }
    public android.content.ClipData getClipData() {
        return mInfo.getClipData();
    }
    public int getClipGrantFlags() {
        return mInfo.getClipGrantFlags();
    }
    public android.os.PersistableBundle getExtras() {
        return mInfo.getExtras();
    }
    public int getJobId() {
        return mInfo.getId();
    }
    public String getJobNamespace() {
        return mNamespace;
    }
    /** Always null: there is no connectivity service yet. */
    public android.net.Network getNetwork() {
        return null;
    }
    public int getStopReason() {
        return mStopReason;
    }
    public android.os.Bundle getTransientExtras() {
        return mInfo.getTransientExtras();
    }
    /** Always null: content-trigger jobs never run (no content observers yet). */
    public String[] getTriggeredContentAuthorities() {
        return null;
    }
    /** Always null: content-trigger jobs never run (no content observers yet). */
    public android.net.Uri[] getTriggeredContentUris() {
        return null;
    }
    public boolean isExpeditedJob() {
        return mInfo.isExpedited();
    }
    public boolean isOverrideDeadlineExpired() {
        return mOverrideDeadlineExpired;
    }
    public boolean isUserInitiatedJob() {
        return mInfo.isUserInitiated();
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.app.job.JobParameters#writeToParcel(android.os.Parcel,int)");
    }
}
