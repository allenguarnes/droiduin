package android.app;

/**
 * The hidden process-main class ({@code @hide} on Android), which apps compiled against hidden
 * APIs call directly (Instagram's process-name and application lookups) and libraries reach
 * by reflection. There is no ActivityThread here: one instance stands for the app's process,
 * its application is the one the bootstrap attached (null until then, as on Android during
 * {@code attachBaseContext}) and there is no binder package manager. Not public API.
 */
@droiduin.Internal
public final class ActivityThread {
    private static final ActivityThread CURRENT = new ActivityThread();

    private ActivityThread() {}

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
