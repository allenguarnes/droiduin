package android.app.job;

import android.util.Log;

/**
 * Base class of an app's job handlers. {@link JobSchedulerImpl} creates the service for each
 * execution in the app's process, calls {@link #onStartJob} on the main thread, and destroys it
 * once the job finishes ({@link #jobFinished}) or is stopped ({@link #onStopJob}), through the
 * {@link JobServiceEngine} behind {@link #onBind}, as on Android.
 */
public abstract class JobService extends android.app.Service {
    private static final String TAG = "JobService";
    private JobServiceEngine mEngine;
    public static final int JOB_END_NOTIFICATION_POLICY_DETACH = 0;
    public static final int JOB_END_NOTIFICATION_POLICY_REMOVE = 1;
    public static final String PERMISSION_BIND = "android.permission.BIND_JOB_SERVICE";
    public JobService() {
    }


    public final void jobFinished(android.app.job.JobParameters params, boolean wantsReschedule) {
        params.mExecution.finish(wantsReschedule);
    }
    public final android.os.IBinder onBind(android.content.Intent intent) {
        if (mEngine == null) {
            mEngine = new JobServiceEngine(this) {
                @Override
                public boolean onStartJob(JobParameters params) {
                    return JobService.this.onStartJob(params);
                }

                @Override
                public boolean onStopJob(JobParameters params) {
                    return JobService.this.onStopJob(params);
                }

                @Override
                public void onNetworkChanged(JobParameters params) {
                    JobService.this.onNetworkChanged(params);
                }
            };
        }
        return mEngine.getBinder();
    }
    public void onNetworkChanged(android.app.job.JobParameters params) {
        Log.w(TAG, "onNetworkChanged() not implemented in " + getClass().getName()
                + ". Must override in a subclass.");
    }
    public abstract boolean onStartJob(android.app.job.JobParameters params);
    public abstract boolean onStopJob(android.app.job.JobParameters params);
    /**
     * Posts {@code notification} for the running job, as on Android 14: it replaces the job's
     * earlier one (a different id ends that one by its own end policy), and when the job ends
     * {@code jobEndNotificationPolicy} keeps or removes it.
     */
    public final void setNotification(android.app.job.JobParameters params, int notificationId, android.app.Notification notification, int jobEndNotificationPolicy) {
        mEngine.setNotification(params, notificationId, notification, jobEndNotificationPolicy);
    }
    /** Ignored: estimates only steer the system's network scheduling. */
    public final void updateEstimatedNetworkBytes(android.app.job.JobParameters params, long downloadBytes, long uploadBytes) {
    }
    /** Ignored: estimates only steer the system's network scheduling. */
    public final void updateEstimatedNetworkBytes(android.app.job.JobParameters params, android.app.job.JobWorkItem item, long downloadBytes, long uploadBytes) {
    }
    /** Ignored: progress only steers the system's network scheduling. */
    public final void updateTransferredNetworkBytes(android.app.job.JobParameters params, long downloadBytes, long uploadBytes) {
    }
    /** Ignored: progress only steers the system's network scheduling. */
    public final void updateTransferredNetworkBytes(android.app.job.JobParameters params, android.app.job.JobWorkItem item, long downloadBytes, long uploadBytes) {
    }
}
