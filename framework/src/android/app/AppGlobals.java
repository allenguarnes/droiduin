package android.app;

/**
 * The hidden process globals ({@code @hide} on Android) that libraries reach by reflection
 * for a context when none is passed in (logback-android's AndroidContextUtil, in F-Droid,
 * Markor and Amaze). Answers come from {@link ActivityThread}. Not public API.
 */
@droiduin.Internal
public final class AppGlobals {
    private AppGlobals() {}

    /** The application the bootstrap attached; null before. */
    public static Application getInitialApplication() {
        return ActivityThread.currentApplication();
    }

    /** The package of the app this process runs; null before the application is attached. */
    public static String getInitialPackage() {
        return ActivityThread.currentPackageName();
    }

    /** As {@link ActivityThread#getPackageManager}. */
    public static android.content.pm.IPackageManager getPackageManager() {
        return ActivityThread.getPackageManager();
    }
}
