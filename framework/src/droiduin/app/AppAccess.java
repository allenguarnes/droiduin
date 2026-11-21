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
}
