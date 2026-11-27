package android.app.job;

import android.util.Log;

/**
 * The job entry points of a service: {@link JobService} uses one, and a plain service (such as
 * a {@code JobIntentService}) returns one's {@link #getBinder} from {@code onBind}.
 * {@link JobSchedulerImpl} binds the job's service in process and calls the engine behind that
 * binder on the main thread.
 */
public abstract class JobServiceEngine {
    private static final String TAG = "JobServiceEngine";
    private final android.os.IBinder mBinder = new Token(this);

    public JobServiceEngine(android.app.Service p0) {
    }
    public final android.os.IBinder getBinder() {
        return mBinder;
    }
    public void jobFinished(android.app.job.JobParameters p0, boolean p1) {
        if (p0 == null) {
            throw new NullPointerException("params");
        }
        p0.mExecution.finish(p1);
    }
    public void onNetworkChanged(android.app.job.JobParameters p0) {
        Log.w(TAG, "onNetworkChanged() not implemented. Must override in a subclass.");
    }
    public abstract boolean onStartJob(android.app.job.JobParameters p0);
    public abstract boolean onStopJob(android.app.job.JobParameters p0);
    /** Posted to the main thread as on Android, where the scheduler validates and posts it. */
    public void setNotification(android.app.job.JobParameters p0, int p1, android.app.Notification p2, int p3) {
        if (p0 == null) {
            throw new NullPointerException("params");
        }
        if (p2 == null) {
            throw new NullPointerException("notification");
        }
        p0.mExecution.setNotification(p1, p2, p3);
    }
    /** Ignored: estimates only steer the system's network scheduling. */
    public void updateEstimatedNetworkBytes(android.app.job.JobParameters p0, android.app.job.JobWorkItem p1, long p2, long p3) {
    }
    /** Ignored: progress only steers the system's network scheduling. */
    public void updateTransferredNetworkBytes(android.app.job.JobParameters p0, android.app.job.JobWorkItem p1, long p2, long p3) {
    }

    /** The engine behind a service's binder, or null if it is not a job binder. */
    static JobServiceEngine of(android.os.IBinder binder) {
        return binder instanceof Token t ? t.mEngine : null;
    }

    private static final class Token extends android.os.Binder {
        final JobServiceEngine mEngine;

        Token(JobServiceEngine engine) {
            mEngine = engine;
        }
    }
}
