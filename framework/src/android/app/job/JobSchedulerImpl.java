package android.app.job;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The {@code jobscheduler} service: an in-process scheduler that runs the app's jobs while the
 * app runs. Jobs live in memory only and are gone when the process exits, persisted or not;
 * nothing runs the app to execute a job.
 *
 * <p>A job runs on the main thread once its minimum latency has passed (periodic jobs: at the
 * start of each flex window). Network, charging, battery-not-low and storage-not-low
 * constraints count as met. Device-idle and content-trigger jobs never become ready: they run
 * only at their override deadline, if they have one. A job that asks for a reschedule waits
 * out its back-off. Each execution creates the {@link JobService}, calls {@code onCreate} and
 * {@link JobService#onStartJob}, and destroys it after {@link JobService#jobFinished} or
 * {@link JobService#onStopJob} (cancel, or scheduling the same id again).
 *
 * <p>A job's notification ({@link JobService#setNotification}) is posted through the app's
 * {@link android.app.NotificationManager}; when the job ends and no other running job uses
 * that id, its end policy keeps or cancels it (a user stop always cancels), as AOSP's
 * {@code JobNotificationCoordinator} does.
 */
@droiduin.Internal
public final class JobSchedulerImpl extends JobScheduler {
    /** Guards the job table and every Job/Execution field below. */
    private static final Object sLock = new Object();
    /** Jobs by namespace (null: the default one), then id. */
    private static final HashMap<String, HashMap<Integer, Job>> sJobs = new HashMap<>();
    private static Context sContext;
    private static Handler sHandler;

    private final String mNamespace;

    private JobSchedulerImpl(String namespace) {
        mNamespace = namespace;
    }

    /** The default-namespace scheduler of the app that {@code context} belongs to. */
    public static JobSchedulerImpl create(Context context) {
        synchronized (sLock) {
            if (sContext == null) {
                sContext = context;
                sHandler = new Handler(context.getMainLooper());
            }
        }
        return new JobSchedulerImpl(null);
    }

    @Override
    public int schedule(JobInfo job) {
        return enqueueJob(job, null);
    }

    @Override
    public int enqueue(JobInfo job, JobWorkItem work) {
        return enqueueJob(job, Objects.requireNonNull(work, "work"));
    }

    @Override
    public void cancel(int jobId) {
        Execution stopped;
        synchronized (sLock) {
            Job job = find(mNamespace, jobId);
            if (job == null) {
                return;
            }
            stopped = remove(job);
        }
        stopExecution(stopped);
    }

    @Override
    public void cancelAll() {
        cancelWhere(false);
    }

    @Override
    public void cancelInAllNamespaces() {
        cancelWhere(true);
    }

    @Override
    public List<JobInfo> getAllPendingJobs() {
        ArrayList<JobInfo> list = new ArrayList<>();
        synchronized (sLock) {
            HashMap<Integer, Job> jobs = sJobs.get(mNamespace);
            if (jobs != null) {
                for (Job job : jobs.values()) {
                    list.add(job.info);
                }
            }
        }
        return list;
    }

    @Override
    public Map<String, List<JobInfo>> getPendingJobsInAllNamespaces() {
        HashMap<String, List<JobInfo>> map = new HashMap<>();
        synchronized (sLock) {
            for (Map.Entry<String, HashMap<Integer, Job>> e : sJobs.entrySet()) {
                if (e.getValue().isEmpty()) {
                    continue;
                }
                ArrayList<JobInfo> list = new ArrayList<>();
                for (Job job : e.getValue().values()) {
                    list.add(job.info);
                }
                map.put(e.getKey(), list);
            }
        }
        return map;
    }

    @Override
    public JobInfo getPendingJob(int jobId) {
        synchronized (sLock) {
            Job job = find(mNamespace, jobId);
            return job != null ? job.info : null;
        }
    }

    @Override
    public JobScheduler forNamespace(String namespace) {
        Objects.requireNonNull(namespace, "namespace cannot be null");
        if (namespace.isEmpty()) {
            throw new IllegalArgumentException("namespace cannot be empty");
        }
        return new JobSchedulerImpl(namespace.intern());
    }

    @Override
    public String getNamespace() {
        return mNamespace;
    }

    @Override
    public int getPendingJobReason(int jobId) {
        synchronized (sLock) {
            Job job = find(mNamespace, jobId);
            if (job == null) {
                return PENDING_JOB_REASON_INVALID_JOB_ID;
            }
            if (job.running != null) {
                return PENDING_JOB_REASON_EXECUTING;
            }
            if (job.info.getTriggerContentUris() != null) {
                return PENDING_JOB_REASON_CONSTRAINT_CONTENT_TRIGGER;
            }
            if (job.info.isRequireDeviceIdle()) {
                return PENDING_JOB_REASON_CONSTRAINT_DEVICE_IDLE;
            }
            if (job.timer != null) {
                return job.failures > 0 ? PENDING_JOB_REASON_UNDEFINED
                        : PENDING_JOB_REASON_CONSTRAINT_MINIMUM_LATENCY;
            }
            return PENDING_JOB_REASON_UNDEFINED;
        }
    }

    @Override
    public int[] getPendingJobReasons(int jobId) {
        return new int[] {getPendingJobReason(jobId)};
    }

    private int enqueueJob(JobInfo info, JobWorkItem work) {
        String ours = sContext.getPackageName();
        if (!ours.equals(info.getService().getPackageName())) {
            throw new IllegalArgumentException("Cannot schedule job in another package: "
                    + info.getService().getPackageName());
        }
        Execution stopped = null;
        synchronized (sLock) {
            HashMap<Integer, Job> jobs = sJobs.computeIfAbsent(mNamespace, k -> new HashMap<>());
            Job old = jobs.get(info.getId());
            if (old != null && work != null) {
                // More work for a job that already exists: queue it on that job.
                old.work.add(work);
                if (old.running == null) {
                    old.info = info;
                }
                return RESULT_SUCCESS;
            }
            if (old != null) {
                stopped = remove(old);
            }
            Job job = new Job(mNamespace, info);
            if (work != null) {
                job.work.add(work);
            }
            jobs.put(info.getId(), job);
            long now = SystemClock.uptimeMillis();
            if (info.isPeriodic()) {
                job.periodEnd = now + info.getIntervalMillis();
                arm(job, job.periodEnd - info.getFlexMillis() - now);
            } else {
                arm(job, info.getMinLatencyMillis());
            }
        }
        stopExecution(stopped);
        return RESULT_SUCCESS;
    }

    private void cancelWhere(boolean allNamespaces) {
        ArrayList<Execution> stopped = new ArrayList<>();
        synchronized (sLock) {
            ArrayList<Job> doomed = new ArrayList<>();
            for (Map.Entry<String, HashMap<Integer, Job>> e : sJobs.entrySet()) {
                if (allNamespaces || Objects.equals(e.getKey(), mNamespace)) {
                    doomed.addAll(e.getValue().values());
                }
            }
            for (Job job : doomed) {
                Execution execution = remove(job);
                if (execution != null) {
                    stopped.add(execution);
                }
            }
        }
        for (Execution execution : stopped) {
            stopExecution(execution);
        }
    }

    private static Job find(String namespace, int jobId) {
        HashMap<Integer, Job> jobs = sJobs.get(namespace);
        return jobs != null ? jobs.get(jobId) : null;
    }

    /** Drops {@code job} from the table and its timer; returns its execution to stop, if any. */
    private static Execution remove(Job job) {
        sJobs.get(job.namespace).remove(job.info.getId());
        disarm(job);
        Execution execution = job.running;
        job.running = null;
        return execution;
    }

    private static void stopExecution(Execution execution) {
        if (execution != null) {
            execution.stop(JobParameters.STOP_REASON_CANCELLED_BY_APP);
        }
    }

    /** Device idle and content changes are never reported, so those jobs never get ready. */
    private static boolean canBecomeReady(JobInfo info) {
        return !info.isRequireDeviceIdle() && info.getTriggerContentUris() == null;
    }

    /** Runs {@code job} after {@code delayMillis}, or at its deadline if it can't get ready. */
    private static void arm(Job job, long delayMillis) {
        disarm(job);
        job.deadlineExpired = false;
        if (!canBecomeReady(job.info)) {
            if (!job.info.hasLateConstraint()) {
                return;
            }
            delayMillis = job.info.getMaxExecutionDelayMillis();
            job.deadlineExpired = true;
        }
        Runnable timer = () -> run(job);
        job.timer = timer;
        sHandler.postDelayed(timer, Math.max(0, delayMillis));
    }

    private static void disarm(Job job) {
        if (job.timer != null) {
            sHandler.removeCallbacks(job.timer);
            job.timer = null;
        }
    }

    private static void run(Job job) {
        Execution execution;
        synchronized (sLock) {
            if (job.timer == null || find(job.namespace, job.info.getId()) != job) {
                return;
            }
            job.timer = null;
            execution = new Execution(job);
            job.running = execution;
        }
        execution.start();
    }

    /** AOSP back-off: linear or exponential in the failure count, capped at 5 hours. */
    private static long backoffMillis(Job job) {
        long initial = job.info.getInitialBackoffMillis();
        long delay = job.info.getBackoffPolicy() == JobInfo.BACKOFF_POLICY_LINEAR
                ? initial * job.failures
                : (long) Math.scalb((double) initial, Math.min(job.failures - 1, 30));
        return Math.min(delay, JobInfo.MAX_BACKOFF_DELAY_MILLIS);
    }

    private static final class Job {
        final String namespace;
        JobInfo info;
        final ArrayDeque<JobWorkItem> work = new ArrayDeque<>();
        /** The pending run, posted on the main handler. */
        Runnable timer;
        Execution running;
        /** Reschedules asked for in a row ({@link JobService#jobFinished}). */
        int failures;
        boolean deadlineExpired;
        /** Periodic jobs: uptime at which the current period's window closes. */
        long periodEnd;

        Job(String namespace, JobInfo info) {
            this.namespace = namespace;
            this.info = info;
        }
    }

    /** One run of a job: its service instance and parameters. */
    static final class Execution {
        private final Job mJob;
        private final JobParameters mParams;
        private final ArrayList<JobWorkItem> mDispatched = new ArrayList<>();
        private android.app.Service mService;
        private JobServiceEngine mEngine;
        private boolean mDone;
        /** dequeueWork returned null: finish once the dispatched work is complete. */
        private boolean mFinishWhenDrained;
        /** {@link JobService#setNotification}: the id posted, if any, and its end policy. */
        private boolean mHasNotification;
        private int mNotificationId;
        private int mNotificationPolicy;

        Execution(Job job) {
            mJob = job;
            mParams = new JobParameters(this, job.info, job.namespace, job.deadlineExpired);
        }

        void start() {
            Context app = sContext.getApplicationContext();
            String name = mJob.info.getService().getClassName();
            try {
                Class<?> cls = Class.forName(name, true, app.getClassLoader());
                mService = (android.app.Service) cls.getDeclaredConstructor().newInstance();
            } catch (InvocationTargetException e) {
                if (e.getCause() instanceof RuntimeException r) {
                    throw r;
                }
                if (e.getCause() instanceof Error err) {
                    throw err;
                }
                throw new RuntimeException("Unable to create job service " + name, e.getCause());
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException("Unable to create job service " + name, e);
            }
            mService.attach(app, (android.app.Application) app);
            mService.onCreate();
            // As the system binds the job service: its binder leads to the engine.
            mEngine = JobServiceEngine.of(mService.onBind(
                    new android.content.Intent().setComponent(mJob.info.getService())));
            if (mEngine == null) {
                throw new IllegalStateException(name + " is not a job service");
            }
            if (!mEngine.onStartJob(mParams)) {
                finish(false);
            }
        }

        /**
         * {@link JobService#jobFinished}: from any thread, always asynchronous as on Android
         * (a caller iterating listeners must not see {@code onDestroy} run inside its call).
         */
        void finish(boolean reschedule) {
            sHandler.post(() -> finishNow(reschedule));
        }

        private void finishNow(boolean reschedule) {
            synchronized (sLock) {
                if (mDone) {
                    return;
                }
                mDone = true;
            }
            releaseNotification(JobParameters.STOP_REASON_UNDEFINED);
            mService.onDestroy();
            synchronized (sLock) {
                Job job = mJob;
                if (job.running != this) {
                    return; // cancelled or replaced meanwhile
                }
                job.running = null;
                // Work handed out but not completed is delivered again.
                for (int i = mDispatched.size() - 1; i >= 0; i--) {
                    job.work.addFirst(mDispatched.get(i));
                }
                long now = SystemClock.uptimeMillis();
                if (reschedule) {
                    job.failures++;
                    arm(job, backoffMillis(job));
                } else if (job.info.isPeriodic()) {
                    job.failures = 0;
                    job.periodEnd = Math.max(now, job.periodEnd) + job.info.getIntervalMillis();
                    arm(job, job.periodEnd - job.info.getFlexMillis() - now);
                } else if (!job.work.isEmpty()) {
                    job.failures = 0;
                    arm(job, 0);
                } else {
                    sJobs.get(job.namespace).remove(job.info.getId());
                }
            }
        }

        /** Cancelled: {@link JobService#onStopJob} on the main thread, then destroy. */
        void stop(int reason) {
            if (Looper.myLooper() != sHandler.getLooper()) {
                sHandler.post(() -> stop(reason));
                return;
            }
            synchronized (sLock) {
                if (mDone) {
                    return;
                }
                mDone = true;
            }
            mParams.mStopReason = reason;
            mEngine.onStopJob(mParams); // a cancelled job is not rescheduled
            releaseNotification(reason);
            mService.onDestroy();
        }

        /** {@link JobServiceEngine#setNotification}: validated and posted on the main thread. */
        void setNotification(int id, android.app.Notification notification, int policy) {
            sHandler.post(() -> {
                if (notification.getSmallIcon() == null) {
                    throw new IllegalArgumentException("small icon required");
                }
                android.app.NotificationManager nm = android.app.NotificationManager.get(sContext);
                if (nm.getNotificationChannel(notification.getChannelId()) == null) {
                    throw new IllegalArgumentException("invalid notification channel");
                }
                if (policy != JobService.JOB_END_NOTIFICATION_POLICY_DETACH
                        && policy != JobService.JOB_END_NOTIFICATION_POLICY_REMOVE) {
                    throw new IllegalArgumentException("invalid job end notification policy");
                }
                synchronized (sLock) {
                    if (mDone) {
                        android.util.Log.e("JobServiceEngine",
                                "setNotification() called for a nonexistent job.");
                        return;
                    }
                }
                if (mHasNotification && mNotificationId != id) {
                    // Switching ids: the old one ends by its own policy.
                    releaseNotification(JobParameters.STOP_REASON_UNDEFINED);
                }
                synchronized (sLock) {
                    mHasNotification = true;
                    mNotificationId = id;
                    mNotificationPolicy = policy;
                }
                nm.notify(id, notification);
            });
        }

        /**
         * Ends this execution's notification: cancelled for the remove policy or a user or
         * background-restriction stop, unless another running job still uses the id.
         */
        private void releaseNotification(int stopReason) {
            int id;
            synchronized (sLock) {
                if (!mHasNotification) {
                    return;
                }
                mHasNotification = false;
                id = mNotificationId;
                boolean remove = mNotificationPolicy == JobService.JOB_END_NOTIFICATION_POLICY_REMOVE
                        || stopReason == JobParameters.STOP_REASON_USER
                        || stopReason == JobParameters.STOP_REASON_BACKGROUND_RESTRICTION;
                if (!remove || notificationInUse(id)) {
                    return;
                }
            }
            android.app.NotificationManager.get(sContext).cancel(id);
        }

        /** Whether a running job other than this one has posted notification {@code id}. */
        private boolean notificationInUse(int id) {
            for (HashMap<Integer, Job> jobs : sJobs.values()) {
                for (Job job : jobs.values()) {
                    Execution other = job.running;
                    if (other != null && other != this && other.mHasNotification
                            && other.mNotificationId == id) {
                        return true;
                    }
                }
            }
            return false;
        }

        JobWorkItem dequeueWork() {
            synchronized (sLock) {
                JobWorkItem work = mJob.work.poll();
                if (work != null) {
                    work.mDeliveryCount++;
                    mDispatched.add(work);
                    return work;
                }
                mFinishWhenDrained = true;
                if (mDispatched.isEmpty()) {
                    sHandler.post(() -> finish(false));
                }
                return null;
            }
        }

        void completeWork(JobWorkItem work) {
            synchronized (sLock) {
                if (!mDispatched.remove(work)) {
                    throw new IllegalArgumentException("Given work is not active: " + work);
                }
                if (mFinishWhenDrained && mDispatched.isEmpty()) {
                    sHandler.post(() -> finish(false));
                }
            }
        }
    }
}
