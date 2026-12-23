package droiduin.app;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/**
 * Package-private lifecycle entry points of {@code android.app}, for the {@link Launcher}.
 * {@code android.app.Activity} implements this and installs the instance from its static
 * initializer, the way the JDK hands out internals through {@code SharedSecrets}. This keeps
 * Activity's {@code perform*} methods out of the public API that apps compile against.
 */
public abstract class AppAccess {
    private static AppAccess sInstance;

    protected AppAccess() {}

    /** Installs the implementation; only the first call (from Activity) is accepted. */
    public static synchronized void install(AppAccess access) {
        if (sInstance != null) {
            throw new IllegalStateException("AppAccess already installed");
        }
        sInstance = access;
    }

    /** The implementation, initializing {@code android.app.Activity} to install it. */
    static AppAccess get() {
        try {
            Class.forName("android.app.Activity", true, AppAccess.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new LinkageError("framework.jar has no android.app.Activity", e);
        }
        synchronized (AppAccess.class) {
            return sInstance;
        }
    }

    /** Sets the Application's base context; before {@code Application.onCreate}. */
    public abstract void attachApplication(Application app, Context base);

    /**
     * Gives a new Activity its context, Application, launch Intent and component.
     * {@code finishRequest} runs when the Activity first calls {@code finish()}.
     */
    public abstract void attachActivity(Activity activity, Context base, Application application,
            Intent intent, ComponentName component, Runnable finishRequest);

    /** {@code onCreate}, with the super-call check and lifecycle callbacks. */
    public abstract void performCreate(Activity activity, Bundle icicle);

    /** {@code onStart}, with the super-call check and lifecycle callbacks. */
    public abstract void performStart(Activity activity);

    /** {@code onPostCreate}, with the super-call check. */
    public abstract void performPostCreate(Activity activity, Bundle icicle);

    /** {@code onResume} then {@code onPostResume}, with super-call checks and callbacks. */
    public abstract void performResume(Activity activity);

    /** Whatever of {@code onPause}, {@code onStop}, {@code onDestroy} the state still needs. */
    public abstract void performTeardown(Activity activity);

    /**
     * Before {@code onCreate}: {@code recreateRequest} runs on {@code recreate()}, and
     * {@code getLastNonConfigurationInstance} returns {@code lastNonConfigurationInstance}.
     */
    public abstract void setRelaunchState(Activity activity, Runnable recreateRequest,
            Object lastNonConfigurationInstance);

    /** {@code onRestoreInstanceState}, between {@code onStart} and {@code onPostCreate}. */
    public abstract void performRestoreInstanceState(Activity activity, Bundle state);

    /** {@code onConfigurationChanged}, for changes the manifest's configChanges handles. */
    public abstract void performConfigurationChanged(Activity activity,
            android.content.res.Configuration config);

    /** Pauses and stops an Activity relaunched for {@code changes}; returns its saved state. */
    public abstract Bundle performStopForRelaunch(Activity activity, int changes);

    /**
     * Pauses and stops an Activity that restarts with only its saved state (no configuration
     * change, nothing retained); returns that state. {@link #performTeardown} destroys it.
     */
    public abstract Bundle performStopForRestart(Activity activity);

    /** Destroys a relaunched Activity; returns its {@code onRetainNonConfigurationInstance}. */
    public abstract Object performDestroyForRelaunch(Activity activity);

    /** {@code onPause}, with the super-call check and lifecycle callbacks. */
    public abstract void performPause(Activity activity);

    /**
     * {@code onStop}, with the super-call check and lifecycle callbacks, then (unless the
     * Activity is finishing) {@code onSaveInstanceState}, as from API 28.
     */
    public abstract void performStop(Activity activity);

    /** {@code onRestart} then {@code onStart}, for a stopped Activity coming back. */
    public abstract void performRestart(Activity activity);

    /** {@code onNewIntent}, before the Activity resumes. */
    public abstract void performNewIntent(Activity activity, Intent intent);

    /** {@code onActivityResult}, before the Activity resumes. */
    public abstract void performActivityResult(Activity activity, int requestCode,
            int resultCode, Intent data);

    /** The result {@code setResult} last set: the code, and its data in {@code data[0]}. */
    public abstract int result(Activity activity, Intent[] data);

    /** Marks an Activity the task removes as finishing, without calling {@code finish()}. */
    public abstract void setFinishing(Activity activity);

    /** What {@code getCallingActivity} returns: the Activity that wants a result, or null. */
    public abstract void setCallingActivity(Activity activity, ComponentName caller);

    /** Before {@code onCreate}: the {@code ActivityOptions} bundle it was started with, or null. */
    public abstract void setLaunchOptions(Activity activity, Bundle options);
}
