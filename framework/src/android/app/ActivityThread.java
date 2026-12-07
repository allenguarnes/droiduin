package android.app;

/**
 * The hidden process-main class ({@code @hide} on Android), which apps compiled against hidden
 * APIs call directly (Instagram's process-name and application lookups) and libraries reach
 * by reflection. There is no ActivityThread here: one instance stands for the app's process,
 * its application is the one the bootstrap attached (null until then, as on Android during
 * {@code attachBaseContext}) and there is no binder package manager. {@code mActivities}
 * holds the process's Activities as on Android, for the libraries that read it by reflection
 * to find the one in front. Not public API.
 */
@droiduin.Internal
public final class ActivityThread {
    private static final ActivityThread CURRENT = new ActivityThread();

    /**
     * The Activities of this process, from attach to the end of destroy, by token; as AOSP's
     * field of the same name and type. Main thread only, as there.
     */
    final android.util.ArrayMap<android.os.IBinder, ActivityClientRecord> mActivities =
            new android.util.ArrayMap<>();

    /**
     * One Activity of the process, with AOSP's field names. {@code paused} and {@code stopped}
     * change when the lifecycle step has returned, so an Activity is still not paused inside
     * its own {@code onPause} and its callbacks, as on Android.
     */
    @droiduin.Internal
    public static final class ActivityClientRecord {
        public final android.os.IBinder token = new android.os.Binder();
        Activity activity;
        boolean paused = true;
        boolean stopped = true;

        ActivityClientRecord(Activity activity) {
            this.activity = activity;
        }
    }

    private ActivityThread() {}

    /** Records a newly attached Activity: created next, so paused and stopped. */
    ActivityClientRecord attached(Activity activity) {
        ActivityClientRecord r = new ActivityClientRecord(activity);
        mActivities.put(r.token, r);
        return r;
    }

    /** The process's instance. */
    public static ActivityThread currentActivityThread() {
        return CURRENT;
    }

    /** The application the bootstrap attached; null before. */
    public static Application currentApplication() {
        return droiduin.app.Services.application();
    }

    /** The process name. */
    public static String currentProcessName() {
        return Application.getProcessName();
    }

    /** The package of the app this process runs; null before the application is attached. */
    public static String currentPackageName() {
        Application app = currentApplication();
        return app != null ? app.getPackageName() : null;
    }

    /** Null: no binder package manager is reachable (callers fall back or skip). */
    public static android.content.pm.IPackageManager getPackageManager() {
        return null;
    }

    /** The application the bootstrap attached; null before. */
    public Application getApplication() {
        return currentApplication();
    }

    /** The process name. */
    public String getProcessName() {
        return currentProcessName();
    }
}
