package droiduin.app;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;

/**
 * Runs one app in this process: the main thread becomes the main Looper, then the Application
 * and the launcher Activity are created and driven to resumed, and the loop runs until the
 * Activity finishes. There is no ActivityThread or system server: this class is both.
 *
 * <p>Called by {@code droiduin run} with the arguments {@code <package> <activity-class>
 * <apk-path> <data-dir> <application-class>}, class names fully qualified, the application
 * class empty when the manifest names none.
 */
public final class Launcher {
    private static final String TAG = "Launcher";

    private Launcher() {}

    public static void main(String[] args) throws ReflectiveOperationException {
        if (args.length != 5) {
            throw new IllegalArgumentException(
                    "usage: Launcher <package> <activity> <apk> <data-dir> <application-class|''>");
        }
        final long start = System.nanoTime();
        final String packageName = args[0];
        final String activityClass = args[1];
        final String apkPath = args[2];
        final File dataDir = new File(args[3]);
        final String applicationClass = args[4].isEmpty() ? null : args[4];

        // The main looper must be quittable so the process can end when the last Activity
        // finishes; prepareMainLooper() would forbid that.
        Looper.prepare();
        Looper.setMainLooperForTest(Looper.myLooper());
        final Looper mainLooper = Looper.myLooper();
        final AppAccess access = AppAccess.get();
        final ClassLoader loader = Launcher.class.getClassLoader();

        ContextImpl appContext = new ContextImpl(packageName, apkPath, dataDir, loader, mainLooper);
        Application app = applicationClass == null ? new Application()
                : (Application) loader.loadClass(applicationClass).getDeclaredConstructor()
                        .newInstance();
        access.attachApplication(app, appContext);
        appContext.setApplication(app);
        app.onCreate();

        ContextImpl activityContext =
                new ContextImpl(packageName, apkPath, dataDir, loader, mainLooper);
        activityContext.setApplication(app);
        ComponentName component = new ComponentName(packageName, activityClass);
        Intent intent = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(component);
        final Activity activity = (Activity) loader.loadClass(activityClass)
                .getDeclaredConstructor().newInstance();
        final Handler main = new Handler(mainLooper);
        // finish() only requests the teardown; it runs from the loop, after the caller
        // returns. Inner classes, not lambdas: bootstrapping capturing lambdas costs
        // milliseconds at startup.
        final Runnable teardown = new Runnable() {
            @Override
            public void run() {
                access.performTeardown(activity);
                mainLooper.quitSafely();
            }
        };
        Runnable finishRequest = new Runnable() {
            @Override
            public void run() {
                main.post(teardown);
            }
        };

        access.attachActivity(activity, activityContext, app, intent, component, finishRequest);
        access.performCreate(activity, null);
        if (!activity.isFinishing()) {
            access.performStart(activity);
        }
        if (!activity.isFinishing()) {
            access.performPostCreate(activity, null);
            access.performResume(activity);
            Log.i(TAG, new StringBuilder("Resumed ").append(component.flattenToShortString())
                    .append(" in ").append((System.nanoTime() - start) / 1_000_000).append(" ms")
                    .toString());
        }
        Looper.loop();
    }
}
