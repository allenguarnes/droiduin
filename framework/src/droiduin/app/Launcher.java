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
 * <apk-path> <data-dir> <application-class> <theme> <label> <classes-jar>}: class names fully
 * qualified, the application class empty when the manifest names none, the theme a style
 * resource id (0 for none), the label {@code @<id>} for a string resource, else literal text
 * (empty for none), and the app's translated classes, which load through an
 * {@link AppClassLoader}.
 *
 * <p>The Activity gets a Wayland window ({@link droiduin.display.Window}) unless
 * {@code -Ddroiduin.headless=1} is set or there is no {@code WAYLAND_DISPLAY}; then nothing is
 * shown, and frames are drawn only for {@code -Ddroiduin.snapshot=<png>}.
 */
public final class Launcher {
    private static final String TAG = "Launcher";

    private Launcher() {}

    public static void main(String[] args)
            throws ReflectiveOperationException, java.io.IOException {
        if (args.length != 8) {
            throw new IllegalArgumentException("usage: Launcher <package> <activity> <apk> "
                    + "<data-dir> <application-class|''> <theme> <label> <classes-jar>");
        }
        final long start = System.nanoTime();
        final String packageName = args[0];
        android.os.Process.setProcessName(packageName);
        final String activityClass = args[1];
        final String apkPath = args[2];
        final File dataDir = new File(args[3]);
        // dataDir is <prefix>/data/data/<package>.
        android.os.Environment.setDataDirectory(dataDir.getAbsoluteFile().getParentFile()
                .getParentFile());
        final String applicationClass = args[4].isEmpty() ? null : args[4];
        final int theme = Integer.decode(args[5]);
        final String label = args[6];

        // The main looper must be quittable so the process can end when the last Activity
        // finishes; prepareMainLooper() would forbid that.
        Looper.prepare();
        Looper.setMainLooperForTest(Looper.myLooper());
        final Looper mainLooper = Looper.myLooper();
        final AppAccess access = AppAccess.get();
        final ClassLoader loader = new AppClassLoader(packageName, new File(args[7]),
                Launcher.class.getClassLoader());
        Thread.currentThread().setContextClassLoader(loader);

        ContextImpl.SharedResources resources = new ContextImpl.SharedResources(apkPath,
                System.getProperty("droiduin.framework_res"), defaultMetrics());
        android.content.res.Resources.setSystemLoader(
                new java.util.function.Supplier<android.content.res.Resources>() {
                    @Override
                    public android.content.res.Resources get() {
                        return resources.loadSystem();
                    }
                });
        // The window comes first: its configure sets the density that inflation uses.
        final boolean headless = "1".equals(System.getProperty("droiduin.headless"))
                || System.getenv("WAYLAND_DISPLAY") == null;
        droiduin.display.Window window = headless ? null
                : droiduin.display.Window.open(title(label, packageName, resources),
                        packageName, resources.get());
        if (window == null && System.getProperty("droiduin.snapshot") != null) {
            window = droiduin.display.Window.headless(resources.get());
        }
        final droiduin.display.Window activityWindow = window;
        ContextImpl appContext =
                new ContextImpl(packageName, apkPath, dataDir, loader, mainLooper, resources);
        Application app = applicationClass == null ? new Application()
                : (Application) loader.loadClass(applicationClass).getDeclaredConstructor()
                        .newInstance();
        access.attachApplication(app, appContext);
        appContext.setApplication(app);
        app.onCreate();

        ContextImpl activityContext =
                new ContextImpl(packageName, apkPath, dataDir, loader, mainLooper, resources);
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
                if (activityWindow != null) {
                    activityWindow.close();
                }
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
        if (theme != 0) {
            activity.setTheme(theme);
        }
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
            // Activity.performResume attached the decor to its window root.
            android.view.View decor = activity.getWindow().peekDecorView();
            if (window != null && decor != null
                    && decor.getParent() instanceof droiduin.view.ViewRoot) {
                window.attach((droiduin.view.ViewRoot) decor.getParent(), new Runnable() {
                    @Override
                    public void run() {
                        activity.finish();
                    }
                });
            }
        }
        Looper.loop();
    }

    /** The window title: the label (resolving {@code @<id>}), else the package name. */
    private static String title(String label, String packageName,
            ContextImpl.SharedResources resources) {
        return label.startsWith("@") ? resolveLabel(label, packageName, resources.get())
                : label.isEmpty() ? packageName : label;
    }

    /**
     * {@code label} as {@link #main} takes it, resolved through {@code res}: the string
     * resource's text for {@code @<id>}, else the literal text, else the package name.
     */
    static String resolveLabel(String label, String packageName,
            android.content.res.Resources res) {
        if (label.startsWith("@")) {
            try {
                return res.getText(Integer.decode(label.substring(1))).toString();
            } catch (RuntimeException e) {
                Log.w(TAG, "Cannot resolve the label " + label + ": " + e);
                return packageName;
            }
        }
        return label.isEmpty() ? packageName : label;
    }

    /**
     * Display metrics until a window reports its real size: a phone-sized 420x900 dp
     * window at density {@code droiduin.density} (default 1.0, i.e. 160 dpi).
     */
    private static android.util.DisplayMetrics defaultMetrics() {
        float density = Float.parseFloat(System.getProperty("droiduin.density", "1.0"));
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        m.density = density;
        m.scaledDensity = density;
        m.densityDpi = Math.round(160 * density);
        m.xdpi = m.ydpi = 160 * density;
        m.widthPixels = Math.round(420 * density);
        m.heightPixels = Math.round(900 * density);
        return m;
    }
}
