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

    private final AppAccess mAccess;
    private final String mPackageName;
    private final String mApkPath;
    private final File mDataDir;
    private final ClassLoader mLoader;
    private final Looper mMainLooper;
    private final ContextImpl.SharedResources mResources;
    private final Application mApp;
    private final String mActivityClass;
    private final ComponentName mComponent;
    private final int mTheme;
    private final droiduin.display.Window mWindow;
    private final Handler mMain;
    /** {@code android:configChanges}: changes the Activity handles without a relaunch. */
    private final int mConfigChanges;
    /** The configuration the current Activity was created with or last told about. */
    private final android.content.res.Configuration mConfig =
            new android.content.res.Configuration();
    private Activity mActivity;

    private Launcher(AppAccess access, String packageName, String apkPath, File dataDir,
            ClassLoader loader, Looper mainLooper, ContextImpl.SharedResources resources,
            Application app, String activityClass, int theme, droiduin.display.Window window) {
        mAccess = access;
        mPackageName = packageName;
        mApkPath = apkPath;
        mDataDir = dataDir;
        mLoader = loader;
        mMainLooper = mainLooper;
        mResources = resources;
        mApp = app;
        mActivityClass = activityClass;
        mComponent = new ComponentName(packageName, activityClass);
        mTheme = theme;
        mWindow = window;
        mMain = new Handler(mainLooper);
        mConfigChanges = ManifestInfo.configChanges(resources.get(), packageName, activityClass);
        if (window != null) {
            window.setConfigurationCallback(new Runnable() {
                @Override
                public void run() {
                    onConfigurationChanged(0);
                }
            });
        }
        droiduin.settings.SystemSettings.setListener(
                new droiduin.settings.SystemSettings.Listener() {
            @Override
            public void onSettingsChanged(boolean assets) {
                applySettings(assets);
            }
        });
    }

    /**
     * A setting in the configuration changed (night mode, font scale, locales), or the system
     * palette did ({@code assets}): rebuild the Resources' configuration for the current
     * metrics and pass the change on like a window's.
     */
    private void applySettings(boolean assets) {
        android.content.res.Resources res = mResources.get();
        res.updateConfiguration(droiduin.res.AppResources.configuration(res.getDisplayMetrics()),
                null);
        onConfigurationChanged(assets ? android.content.pm.ActivityInfo.CONFIG_ASSETS_PATHS : 0);
    }

    /**
     * Creates the Activity and drives it to resumed, restoring {@code state} and handing it
     * {@code retained} ({@code getLastNonConfigurationInstance}) when relaunching.
     */
    private void launch(android.os.Bundle state, Object retained)
            throws ReflectiveOperationException {
        ContextImpl activityContext = new ContextImpl(mPackageName, mApkPath, mDataDir, mLoader,
                mMainLooper, mResources);
        activityContext.setApplication(mApp);
        Intent intent = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(mComponent);
        final Activity activity = (Activity) mLoader.loadClass(mActivityClass)
                .getDeclaredConstructor().newInstance();
        mActivity = activity;
        mConfig.setTo(mResources.get().getConfiguration());
        // finish() only requests the teardown; it runs from the loop, after the caller
        // returns. Inner classes, not lambdas: bootstrapping capturing lambdas costs
        // milliseconds at startup.
        final Runnable teardown = new Runnable() {
            @Override
            public void run() {
                mAccess.performTeardown(activity);
                if (mWindow != null) {
                    mWindow.close();
                }
                mMainLooper.quitSafely();
            }
        };
        Runnable finishRequest = new Runnable() {
            @Override
            public void run() {
                mMain.post(teardown);
            }
        };
        Runnable recreateRequest = new Runnable() {
            @Override
            public void run() {
                mMain.post(new Runnable() {
                    @Override
                    public void run() {
                        if (mActivity == activity && !activity.isFinishing()) {
                            relaunch(0);
                        }
                    }
                });
            }
        };

        mAccess.attachActivity(activity, activityContext, mApp, intent, mComponent,
                finishRequest);
        mAccess.setRelaunchState(activity, recreateRequest, retained);
        if (mTheme != 0) {
            activity.setTheme(mTheme);
        }
        mAccess.performCreate(activity, state);
        if (!activity.isFinishing()) {
            mAccess.performStart(activity);
        }
        if (activity.isFinishing()) {
            return;
        }
        if (state != null) {
            mAccess.performRestoreInstanceState(activity, state);
        }
        mAccess.performPostCreate(activity, state);
        mAccess.performResume(activity);
        // Activity.performResume attached the decor to its window root.
        android.view.View decor = activity.getWindow().peekDecorView();
        if (mWindow != null && decor != null
                && decor.getParent() instanceof droiduin.view.ViewRoot) {
            mWindow.attach((droiduin.view.ViewRoot) decor.getParent(), new Runnable() {
                @Override
                public void run() {
                    activity.finish();
                }
            });
        }
    }

    /**
     * The configuration changed (its Resources already updated), plus {@code extra} changes
     * it does not show ({@code CONFIG_ASSETS_PATHS}). As on Android, a change the manifest's
     * {@code configChanges} handles goes to {@code onConfigurationChanged}; an unhandled
     * density, night mode, font scale, locale or assets change relaunches the Activity, and
     * so does an orientation change once the app has used resources with orientation
     * alternatives (a {@code layout-land}). Other unhandled changes (size: every resize) only
     * relayout, unlike Android, which would relaunch for them too.
     */
    private void onConfigurationChanged(int extra) {
        Activity activity = mActivity;
        if (activity == null || activity.isFinishing()) {
            return;
        }
        android.content.res.Configuration config = mResources.get().getConfiguration();
        int diff = mConfig.diff(config) | extra;
        if (diff == 0) {
            return;
        }
        int relaunchFor = android.content.pm.ActivityInfo.CONFIG_DENSITY
                | android.content.pm.ActivityInfo.CONFIG_UI_MODE
                | android.content.pm.ActivityInfo.CONFIG_FONT_SCALE
                | android.content.pm.ActivityInfo.CONFIG_LOCALE
                | android.content.pm.ActivityInfo.CONFIG_LAYOUT_DIRECTION
                | android.content.pm.ActivityInfo.CONFIG_ASSETS_PATHS;
        if ((mResources.get().getAssets().getUsedChangingConfigurations()
                & android.content.pm.ActivityInfo.CONFIG_ORIENTATION) != 0) {
            relaunchFor |= android.content.pm.ActivityInfo.CONFIG_ORIENTATION;
        }
        if ((diff & relaunchFor & ~mConfigChanges) != 0) {
            relaunch(diff);
            return;
        }
        mConfig.setTo(config);
        if ((diff & ~mConfigChanges) == 0) {
            mAccess.performConfigurationChanged(activity, new android.content.res.Configuration(
                    config));
        }
    }

    /** Saves, destroys and recreates the Activity in the same window (AOSP relaunch). */
    private void relaunch(int changes) {
        Activity old = mActivity;
        Log.i(TAG, "Relaunching " + mComponent.flattenToShortString() + " for config changes 0x"
                + Integer.toHexString(changes));
        android.os.Bundle state = mAccess.performStopForRelaunch(old, changes);
        Object retained = mAccess.performDestroyForRelaunch(old);
        try {
            launch(state, retained);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException("Cannot relaunch " + mActivityClass, e);
        }
    }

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
                new File(apkPath), Launcher.class.getClassLoader());
        Thread.currentThread().setContextClassLoader(loader);

        droiduin.settings.SystemSettings.init();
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
        ContextImpl appContext =
                new ContextImpl(packageName, apkPath, dataDir, loader, mainLooper, resources);
        Application app = applicationClass == null ? new Application()
                : (Application) loader.loadClass(applicationClass).getDeclaredConstructor()
                        .newInstance();
        access.attachApplication(app, appContext);
        appContext.setApplication(app);
        app.onCreate();

        Launcher launcher = new Launcher(access, packageName, apkPath, dataDir, loader,
                mainLooper, resources, app, activityClass, theme, window);
        launcher.launch(null, null);
        if (launcher.mActivity != null && !launcher.mActivity.isFinishing()) {
            Log.i(TAG, new StringBuilder("Resumed ")
                    .append(launcher.mComponent.flattenToShortString()).append(" in ")
                    .append((System.nanoTime() - start) / 1_000_000).append(" ms").toString());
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
