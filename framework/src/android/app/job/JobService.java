package android.app.job;

import android.util.Log;

/**
 * Base class of an app's job handlers. {@link JobSchedulerImpl} creates the service for each
 * execution in the app's process, calls {@link #onStartJob} on the main thread, and destroys it
 * once the job finishes ({@link #jobFinished}) or is stopped ({@link #onStopJob}). There is no
 * binder: {@link #onBind} returns null.
 */
public abstract class JobService extends android.app.Service {
    private static final String TAG = "JobService";
    public static final int JOB_END_NOTIFICATION_POLICY_DETACH = 0;
    public static final int JOB_END_NOTIFICATION_POLICY_REMOVE = 1;
    public static final String PERMISSION_BIND = "android.permission.BIND_JOB_SERVICE";
    public JobService() {
    }

    /** Gives the scheduler-created service its base context (AOSP: Service.attach). */
    final void attach(android.content.Context base) {
        attachBaseContext(base);
    }

    public final void jobFinished(android.app.job.JobParameters params, boolean wantsReschedule) {
        params.mExecution.finish(wantsReschedule);
    }
    public final android.os.IBinder onBind(android.content.Intent intent) {
        return null;
    }
    public void onNetworkChanged(android.app.job.JobParameters params) {
        Log.w(TAG, "onNetworkChanged() not implemented in " + getClass().getName()
                + ". Must override in a subclass.");
    }
    public abstract boolean onStartJob(android.app.job.JobParameters params);
    public abstract boolean onStopJob(android.app.job.JobParameters params);
    public final void setNotification(android.app.job.JobParameters p0, int p1, android.app.Notification p2, int p3) {
        throw new droiduin.NotImplemented("android.app.job.JobService#setNotification(android.app.job.JobParameters,int,android.app.Notification,int)");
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
