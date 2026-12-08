package android.app;

/**
 * Base class for maintaining global application state. Created by {@code droiduin.app.Launcher}
 * before any Activity; dispatches component and activity lifecycle callbacks.
 */
public class Application extends android.content.ContextWrapper implements android.content.ComponentCallbacks2 {
    public Application() {
        super(null);
    }
    public static String getProcessName() {
        return android.os.Process.myProcessName();
    }
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        for (Object c : collectComponentCallbacks()) {
            ((android.content.ComponentCallbacks) c).onConfigurationChanged(newConfig);
        }
    }
    public void onCreate() {
    }
    public void onLowMemory() {
        for (Object c : collectComponentCallbacks()) {
            ((android.content.ComponentCallbacks) c).onLowMemory();
        }
    }
    public void onTerminate() {
    }
    public void onTrimMemory(int level) {
        for (Object c : collectComponentCallbacks()) {
            if (c instanceof android.content.ComponentCallbacks2) {
                ((android.content.ComponentCallbacks2) c).onTrimMemory(level);
            }
        }
    }
    public void registerActivityLifecycleCallbacks(android.app.Application.ActivityLifecycleCallbacks callback) {
        synchronized (mActivityLifecycleCallbacks) {
            mActivityLifecycleCallbacks.add(callback);
        }
    }
    /** Kept as AOSP keeps it; nothing on a desktop asks for assist data. */
    public void registerOnProvideAssistDataListener(android.app.Application.OnProvideAssistDataListener callback) {
        synchronized (mAssistCallbacks) {
            mAssistCallbacks.add(callback);
        }
    }
    public void unregisterActivityLifecycleCallbacks(android.app.Application.ActivityLifecycleCallbacks callback) {
        synchronized (mActivityLifecycleCallbacks) {
            mActivityLifecycleCallbacks.remove(callback);
        }
    }
    public void unregisterOnProvideAssistDataListener(android.app.Application.OnProvideAssistDataListener callback) {
        synchronized (mAssistCallbacks) {
            mAssistCallbacks.remove(callback);
        }
    }
    public static interface ActivityLifecycleCallbacks {
        public void onActivityCreated(android.app.Activity p0, android.os.Bundle p1);
        public void onActivityDestroyed(android.app.Activity p0);
        public void onActivityPaused(android.app.Activity p0);
        public default void onActivityPostCreated(android.app.Activity p0, android.os.Bundle p1) {
        }
        public default void onActivityPostDestroyed(android.app.Activity p0) {
        }
        public default void onActivityPostPaused(android.app.Activity p0) {
        }
        public default void onActivityPostResumed(android.app.Activity p0) {
        }
        public default void onActivityPostSaveInstanceState(android.app.Activity p0, android.os.Bundle p1) {
        }
        public default void onActivityPostStarted(android.app.Activity p0) {
        }
        public default void onActivityPostStopped(android.app.Activity p0) {
        }
        public default void onActivityPreCreated(android.app.Activity p0, android.os.Bundle p1) {
        }
        public default void onActivityPreDestroyed(android.app.Activity p0) {
        }
        public default void onActivityPrePaused(android.app.Activity p0) {
        }
        public default void onActivityPreResumed(android.app.Activity p0) {
        }
        public default void onActivityPreSaveInstanceState(android.app.Activity p0, android.os.Bundle p1) {
        }
        public default void onActivityPreStarted(android.app.Activity p0) {
        }
        public default void onActivityPreStopped(android.app.Activity p0) {
        }
        public void onActivityResumed(android.app.Activity p0);
        public void onActivitySaveInstanceState(android.app.Activity p0, android.os.Bundle p1);
        public void onActivityStarted(android.app.Activity p0);
        public void onActivityStopped(android.app.Activity p0);
    }
    public static interface OnProvideAssistDataListener {
        public void onProvideAssistData(android.app.Activity p0, android.os.Bundle p1);
    }

    // registerComponentCallbacks is inherited from Context in the public API, so the
    // overrides below are not in the generated stub.

    private final java.util.ArrayList<android.content.ComponentCallbacks> mComponentCallbacks =
            new java.util.ArrayList<>();
    private final java.util.ArrayList<ActivityLifecycleCallbacks> mActivityLifecycleCallbacks =
            new java.util.ArrayList<>();
    private final java.util.ArrayList<OnProvideAssistDataListener> mAssistCallbacks =
            new java.util.ArrayList<>();

    @Override
    public void registerComponentCallbacks(android.content.ComponentCallbacks callback) {
        synchronized (mComponentCallbacks) {
            mComponentCallbacks.add(callback);
        }
    }

    @Override
    public void unregisterComponentCallbacks(android.content.ComponentCallbacks callback) {
        synchronized (mComponentCallbacks) {
            mComponentCallbacks.remove(callback);
        }
    }

    /** Sets the base context. Called once by the launcher, before {@link #onCreate}. */
    final void attach(android.content.Context base) {
        attachBaseContext(base);
    }

    private Object[] collectComponentCallbacks() {
        synchronized (mComponentCallbacks) {
            return mComponentCallbacks.toArray();
        }
    }

    /** A snapshot of the registered activity lifecycle callbacks, safe to iterate while they change. */
    final Object[] collectActivityLifecycleCallbacks() {
        synchronized (mActivityLifecycleCallbacks) {
            return mActivityLifecycleCallbacks.toArray();
        }
    }
}
