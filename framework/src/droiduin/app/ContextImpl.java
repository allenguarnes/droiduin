package droiduin.app;

import android.content.Context;
import android.os.Looper;

import java.io.File;

/**
 * The base {@link Context} of an app: package identity, data directories under the app's
 * data dir ({@code ~/.droiduin/data/data/<pkg>/}), main looper and class loader. System
 * services come from one table (see {@link #service}); names it lacks are not available yet
 * ({@link #getSystemService} returns null).
 * Broadcasts and services stay in the process ({@link Broadcasts}, {@link Services}).
 * Resources load lazily on first use and are shared by every context of the app. Members
 * without a body here throw {@link droiduin.NotImplemented}.
 */
public final class ContextImpl extends Context {
    /** AOSP hidden {@code Context.AUTOFILL_MANAGER_SERVICE}. */
    private static final String AUTOFILL_SERVICE = "autofill";
    private final String mPackageName;
    private final String mApkPath;
    private final File mDataDir;
    /** Not final, as AOSP's: Chromium sets it by reflection ({@code BundleUtils}). */
    private ClassLoader mClassLoader;
    private final Looper mMainLooper;
    private final SharedResources mResources;
    private Context mApplication;
    /**
     * The component this context is the base of (AOSP {@code getOuterContext}): services such
     * as the layout inflater are bound to it, so its {@code getResources} override applies.
     */
    private Context mOuterContext = this;
    private int mThemeResource;
    private android.content.res.Resources.Theme mTheme;
    /** The in-process {@link android.content.ContentResolver}; made on first use. */
    private android.content.ContentResolver mContentResolver;
    /** Resources for an override configuration ({@link #createConfigurationContext}). */
    private android.content.res.Resources mResourcesOverride;
    /**
     * The Resources of the window this context shows in, kept at its size as it changes: an
     * Activity's own ({@link #setActivityContext}), which derived contexts keep; null for the
     * app's (the task window's). The display's metrics are theirs.
     */
    private android.content.res.Resources mWindowResources;
    /** Made by {@link #createDeviceProtectedStorageContext}; same data dir (no file encryption). */
    private boolean mDeviceProtected;
    /** An Activity's or window context ({@link #isUiContext}); derived contexts keep it. */
    private boolean mUiContext;
    /** The tag {@link #createAttributionContext} gave this context, else null. */
    private String mAttributionTag;
    /**
     * Preference files by name (AOSP {@code mSharedPrefsPaths}): apps look their preferences
     * up by name on every read (Fossify's configs do), and the path took a string and two
     * {@code File}s each time.
     */
    private final java.util.HashMap<String, File> mSharedPrefsPaths = new java.util.HashMap<>();

    ContextImpl(String packageName, String apkPath, File dataDir, ClassLoader classLoader,
            Looper mainLooper, SharedResources resources) {
        mPackageName = packageName;
        mApkPath = apkPath;
        mDataDir = dataDir;
        mClassLoader = classLoader;
        mMainLooper = mainLooper;
        mResources = resources;
    }

    /**
     * The app's {@link android.content.res.Resources} (framework-res + the APK), loaded
     * on first use: apps that never touch resources skip the load.
     */
    static final class SharedResources {
        private final String mApkPath;
        private final String mFrameworkResPath;
        /** The launch default, until the window reports its own (the app's only). */
        private final android.util.DisplayMetrics mMetrics;
        /** The app's own, whose display these share (another APK's); null for the app's. */
        private final SharedResources mApp;
        private android.content.res.Resources mResources;

        SharedResources(String apkPath, String frameworkResPath,
                android.util.DisplayMetrics metrics) {
            this(apkPath, frameworkResPath, metrics, null);
        }

        private SharedResources(String apkPath, String frameworkResPath,
                android.util.DisplayMetrics metrics, SharedResources app) {
            mApkPath = apkPath;
            mFrameworkResPath = frameworkResPath;
            mMetrics = metrics;
            mApp = app;
        }

        /**
         * The display's metrics now: the app's Resources' (the window's size and density, as
         * the window configures them), or the launch default before those are loaded. As on
         * Android, where every Resources of the process gets the display's.
         */
        private android.util.DisplayMetrics metrics() {
            if (mApp != null) {
                return mApp.metrics();
            }
            synchronized (this) {
                return mResources != null ? mResources.getDisplayMetrics() : mMetrics;
            }
        }

        synchronized android.content.res.Resources get() {
            if (mResources == null) {
                if (mFrameworkResPath == null) {
                    throw new IllegalStateException(
                            "no framework-res.apk: droiduin.framework_res is not set");
                }
                try {
                    mResources = droiduin.res.AppResources.load(mApkPath, mFrameworkResPath,
                            metrics());
                    android.app.ResourcesManager rm = android.app.ResourcesManager.getInstance();
                    rm.addResources(mResources);
                    if (mApp != null) {
                        // Another APK's: they follow the display's configuration changes, as
                        // the window does for the app's own.
                        rm.addResourcesImpl(mResources, null);
                    }
                } catch (java.io.IOException e) {
                    throw new IllegalStateException("loading resources of " + mApkPath, e);
                }
            }
            return mResources;
        }

        /** Resources of another APK ({@code apkPath}) with the same framework and display. */
        SharedResources forApk(String apkPath) {
            return new SharedResources(apkPath, mFrameworkResPath, mMetrics,
                    mApp != null ? mApp : this);
        }

        /** The APK these resources are read from. */
        String apkPath() {
            return mApkPath;
        }

        /** The framework-res APK beneath them. */
        String frameworkResPath() {
            return mFrameworkResPath;
        }

        /**
         * framework-res alone, for {@code Resources.getSystem()}; loaded on each call, with the
         * app's current metrics (the window's density, not the launch default) and the system
         * configuration for them, which {@code Resources.updateSystemConfiguration} then keeps
         * current.
         */
        android.content.res.Resources loadSystem() {
            try {
                return droiduin.res.AppResources.loadSystem(mFrameworkResPath,
                        get().getDisplayMetrics());
            } catch (java.io.IOException e) {
                throw new IllegalStateException("loading " + mFrameworkResPath, e);
            }
        }

        /**
         * Resources for {@code config}, made by applying {@code override} (kept, not copied):
         * the shared ones when it is their configuration, else a separate table set (each
         * AssetManager holds one configuration). Those are shared while held, by every request
         * of the same override for the same configuration, and follow the display's
         * configuration changes with {@code override} on top, as AOSP's for a ResourcesKey.
         */
        synchronized android.content.res.Resources forConfiguration(
                android.content.res.Configuration config,
                android.content.res.Configuration override) {
            android.content.res.Resources base = get();
            if (config.equals(base.getConfiguration())) {
                return base;
            }
            for (int i = mVariants.size() - 1; i >= 0; i--) {
                Variant v = mVariants.get(i);
                android.content.res.Resources r = v.get();
                if (r == null) {
                    mVariants.remove(i);
                } else if (v.override.equals(override)
                        && r.getConfiguration().equals(config)) {
                    return r;
                }
            }
            android.content.res.Resources r;
            try {
                r = droiduin.res.AppResources.load(mApkPath, mFrameworkResPath, metrics(),
                        config);
            } catch (java.io.IOException e) {
                throw new IllegalStateException("loading resources of " + mApkPath, e);
            }
            mVariants.add(new Variant(r, override));
            android.app.ResourcesManager rm = android.app.ResourcesManager.getInstance();
            rm.addResources(r);
            rm.addResourcesImpl(r, override);
            return r;
        }

        /** Resources made for an override configuration ({@link #forConfiguration}), weakly. */
        private static final class Variant
                extends java.lang.ref.WeakReference<android.content.res.Resources> {
            final android.content.res.Configuration override;

            Variant(android.content.res.Resources r, android.content.res.Configuration override) {
                super(r);
                this.override = override;
            }
        }

        /**
         * New Resources for one Activity: the same APKs, the application's configuration,
         * metrics and loaders now. As on Android (an Activity's ResourcesKey carries its
         * override configuration), what the app changes in them ({@code updateConfiguration},
         * a configuration edited in place) stays in that Activity: YouTube sets its
         * Activity's night mode to "no" and reads the system's from the application.
         */
        android.content.res.Resources forActivity() {
            android.content.res.Resources base = get();
            android.content.res.Resources r;
            try {
                r = droiduin.res.AppResources.load(mApkPath, mFrameworkResPath,
                        base.getDisplayMetrics(),
                        new android.content.res.Configuration(base.getConfiguration()));
            } catch (java.io.IOException e) {
                throw new IllegalStateException("loading resources of " + mApkPath, e);
            }
            r.addLoadersOf(base);
            return r;
        }

        private android.content.pm.ApplicationInfo mApplicationInfo;

        /** The app's ApplicationInfo, read from its manifest on first use. */
        synchronized android.content.pm.ApplicationInfo applicationInfo(String packageName,
                File dataDir) {
            if (mApplicationInfo == null) {
                mApplicationInfo = ManifestInfo.read(get(), packageName, mApkPath, dataDir);
            }
            return mApplicationInfo;
        }

        private java.util.List<ManifestInfo.ActivityEntry> mActivities;
        private ApplicationPackageManager mPackageManager;
        private java.util.Set<String> mPermissions;

        /**
         * The permissions the app's manifest requests, read on first use, which also records
         * their groups for the hub ({@link Permissions#declare}).
         */
        synchronized java.util.Set<String> requestedPermissions() {
            if (mPermissions == null) {
                mPermissions = ManifestInfo.requestedPermissions(get());
                Permissions.declare(mPermissions);
            }
            return mPermissions;
        }

        /** The app's activities and activity aliases, read from its manifest on first use. */
        synchronized java.util.List<ManifestInfo.ActivityEntry> activities(String packageName,
                File dataDir) {
            if (mActivities == null) {
                mActivities = ManifestInfo.activities(get(),
                        applicationInfo(packageName, dataDir));
            }
            return mActivities;
        }

        /** The app's package manager, shared by all its contexts. */
        synchronized ApplicationPackageManager packageManager(String packageName,
                File dataDir) {
            if (mPackageManager == null) {
                mPackageManager = new ApplicationPackageManager(this, packageName, dataDir);
            }
            return mPackageManager;
        }

        private final java.util.ArrayList<Variant> mVariants = new java.util.ArrayList<>();
    }

    /** A new base context for a component (a service), sharing this app's state. */
    ContextImpl newComponentContext() {
        ContextImpl c = new ContextImpl(mPackageName, mApkPath, mDataDir, mClassLoader,
                mMainLooper, mResources);
        c.mApplication = mApplication;
        return c;
    }

    /** Makes this an Activity's base context: a UI context with the Activity's Resources. */
    void setActivityContext(android.content.res.Resources resources) {
        mUiContext = true;
        mResourcesOverride = resources;
        mWindowResources = resources;
    }

    /** Sets the component wrapping this context, once it is attached (AOSP). */
    void setOuterContext(Context outer) {
        mOuterContext = outer;
    }

    /** What {@link #getApplicationContext} returns, once the Application exists. */
    void setApplication(Context application) {
        mApplication = application;
    }

    /** {@code <data>/shared_prefs/<name>.xml}; a null name is "null", as on Android. */
    private File getSharedPreferencesPath(String name) {
        synchronized (mSharedPrefsPaths) {
            File file = mSharedPrefsPaths.get(name);
            if (file == null) {
                file = new File(new File(mDataDir, "shared_prefs"), name + ".xml");
                mSharedPrefsPaths.put(name, file);
            }
            return file;
        }
    }

    /**
     * {@code <external storage>/Android/<kind>/<package>}, as on Android. The app's
     * {@code data}, {@code obb} and {@code media} dirs always live in the prefix's {@code data/media/0},
     * whatever its storage permission (see {@link android.os.Environment#appStorageDir}).
     */
    private File externalAppDir(String kind) {
        return android.os.Environment.appStorageDir("Android/" + kind, mPackageName);
    }

    /** {@code base/name}; names with a path separator are rejected, as on Android. */
    private static File makeFilename(File base, String name) {
        if (name.indexOf(File.separatorChar) >= 0) {
            throw new IllegalArgumentException("File " + name + " contains a path separator");
        }
        return new File(base, name);
    }

    /** World-readable/writeable modes throw for apps targeting API 24+, as on Android. */
    private void checkMode(int mode) {
        if (getApplicationInfo().targetSdkVersion < android.os.Build.VERSION_CODES.N) {
            return;
        }
        if ((mode & MODE_WORLD_READABLE) != 0) {
            throw new SecurityException("MODE_WORLD_READABLE no longer supported");
        }
        if ((mode & MODE_WORLD_WRITEABLE) != 0) {
            throw new SecurityException("MODE_WORLD_WRITEABLE no longer supported");
        }
    }

    /** {@code dir}, created if missing (as Android creates app directories on first use). */
    private static File ensureDir(File dir) {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            android.util.Log.w("ContextImpl", "Unable to create directory " + dir);
            return null;
        }
        return dir;
    }

    @Override
    public boolean bindService(android.content.Intent p0, android.content.ServiceConnection p1, int p2) {
        return Services.bind(p0, p1, p2, null);
    }

    @Override
    public boolean bindService(android.content.Intent p0, int p1,
            java.util.concurrent.Executor p2, android.content.ServiceConnection p3) {
        if (p2 == null) throw new NullPointerException("executor is null");
        return Services.bind(p0, p3, p1, p2);
    }

    /**
     * Binds an {@code android:isolatedProcess} service in the isolated process of instance
     * {@code p2}, one per instance name ({@link Services}).
     */
    @Override
    public boolean bindIsolatedService(android.content.Intent p0, int p1, String p2,
            java.util.concurrent.Executor p3, android.content.ServiceConnection p4) {
        if (p2 == null) throw new NullPointerException("null instanceName");
        if (p3 == null) throw new NullPointerException("null executor");
        return Services.bind(p0, p4, p1, p3, p2);
    }

    /**
     * The group and importance only guide which processes the system kills first under memory
     * pressure; nothing here kills app processes, so a bound connection's are accepted and kept
     * nowhere.
     */
    @Override
    public void updateServiceGroup(android.content.ServiceConnection p0, int p1, int p2) {
        if (p0 == null) {
            throw new IllegalArgumentException("connection is null");
        }
        if (!Services.isBound(p0)) {
            throw new IllegalArgumentException("ServiceConnection not currently bound: " + p0);
        }
    }

    /** One user: binding as the app's own user is a plain bind; another user's is refused. */
    @Override
    public boolean bindServiceAsUser(android.content.Intent p0, android.content.ServiceConnection p1, int p2, android.os.UserHandle p3) {
        checkOwnUser(p3);
        return bindService(p0, p1, p2);
    }

    @Override
    public boolean bindServiceAsUser(android.content.Intent p0, android.content.ServiceConnection p1, android.content.Context.BindServiceFlags p2, android.os.UserHandle p3) {
        return bindServiceAsUser(p0, p1, (int) p2.getValue(), p3);
    }

    /** AOSP's answer to an app without INTERACT_ACROSS_USERS acting for another user. */
    private static void checkOwnUser(android.os.UserHandle user) {
        if (user == null) throw new NullPointerException("user");
        if (!user.equals(android.os.Process.myUserHandle())) {
            throw new SecurityException("Permission Denial: acting as user "
                    + user.getIdentifier() + " requires INTERACT_ACROSS_USERS");
        }
    }

    private int ownUid() {
        return getApplicationInfo().uid;
    }

    /** AOSP ContextImpl.enforce: SecurityException unless granted. */
    private static void enforce(String permission, int result, boolean selfToo, int uid,
            String message) {
        if (result != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException((message != null ? (message + ": ") : "")
                    + (selfToo ? "Neither user " + uid + " nor current process has "
                            : "uid " + uid + " does not have ")
                    + permission + ".");
        }
    }

    @Override
    public int checkCallingOrSelfPermission(String p0) {
        // Outside an incoming call the calling identity is this process's own.
        return checkPermission(p0, android.os.Binder.getCallingPid(),
                android.os.Binder.getCallingUid());
    }

    @Override
    public int checkCallingOrSelfUriPermission(android.net.Uri p0, int p1) {
        return HostDocuments.allowed(p0, p1) ? android.content.pm.PackageManager.PERMISSION_GRANTED
                : android.content.pm.PackageManager.PERMISSION_DENIED;
    }

    @Override
    public int checkCallingPermission(String p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("permission is null");
        }
        // AOSP: denied outside an incoming IPC call (the calling identity is this process's).
        int uid = android.os.Binder.getCallingUid();
        int pid = android.os.Binder.getCallingPid();
        if (uid == ownUid() && pid == android.os.Process.myPid()) {
            return android.content.pm.PackageManager.PERMISSION_DENIED;
        }
        return checkPermission(p0, pid, uid);
    }

    @Override
    public int checkCallingUriPermission(android.net.Uri p0, int p1) {
        return HostDocuments.allowed(p0, p1) ? android.content.pm.PackageManager.PERMISSION_GRANTED
                : android.content.pm.PackageManager.PERMISSION_DENIED;
    }

    @Override
    public int checkPermission(String p0, int p1, int p2) {
        if (p0 == null) {
            throw new IllegalArgumentException("permission is null");
        }
        // The app's uid holds what its runtime permissions grant ({@link Permissions}).
        // Another app's uid holds what droiduin-system says (its requested permissions and
        // signatures); asked only on an open connection: an app that never talked to
        // another one has no other callers. The pid never decides: pids of other apps'
        // processes (in their own sandboxes) may equal this process's.
        if (p2 == ownUid()) {
            return Permissions.check(p0, getApplicationInfo().targetSdkVersion);
        }
        if (p2 == AmClient.SYSTEM_UID) {
            return android.content.pm.PackageManager.PERMISSION_GRANTED;
        }
        if (android.os.ServiceManager.isConnected() && AmClient.checkPermission(p0, p2)) {
            return android.content.pm.PackageManager.PERMISSION_GRANTED;
        }
        return android.content.pm.PackageManager.PERMISSION_DENIED;
    }

    @Override
    public int checkSelfPermission(String p0) {
        return checkPermission(p0, android.os.Process.myPid(), ownUid());
    }

    @Override
    public int checkUriPermission(android.net.Uri p0, int p1, int p2, int p3) {
        return HostDocuments.allowed(p0, p3) ? android.content.pm.PackageManager.PERMISSION_GRANTED
                : android.content.pm.PackageManager.PERMISSION_DENIED;
    }

    @Override
    public int checkUriPermission(android.net.Uri p0, String p1, String p2, int p3, int p4, int p5) {
        throw new droiduin.NotImplemented("android.content.Context#checkUriPermission(android.net.Uri,java.lang.String,java.lang.String,int,int,int)");
    }

    @Override
    @Deprecated
    public void clearWallpaper() throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.Context#clearWallpaper()");
    }

    @Override
    public android.content.Context createConfigurationContext(android.content.res.Configuration p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("overrideConfiguration must not be null");
        }
        android.content.res.Configuration config =
                new android.content.res.Configuration(getResources().getConfiguration());
        config.updateFrom(p0);
        ContextImpl c = new ContextImpl(mPackageName, mApkPath, mDataDir, mClassLoader,
                mMainLooper, mResources);
        c.mApplication = mApplication;
        // AOSP's ResourcesKey keeps the override alone, applied to each global configuration.
        c.mResourcesOverride = mResources.forConfiguration(config,
                new android.content.res.Configuration(p0));
        c.mWindowResources = mWindowResources;
        c.mUiContext = mUiContext;
        c.mAttributionTag = mAttributionTag;
        return c;
    }

    /**
     * A context whose class loader is split {@code p0}'s when the app's splits are isolated
     * ({@link SplitLoaders}; the base's for {@code null}), else this context: every installed
     * split's code is then in the app's one class loader (crates/droiduin/src/translate.rs), as
     * for non-isolated splits on Android, whose ContextImpl returns itself here for any name.
     * Resources are the app's, which hold every installed split's
     * ({@code AppResources.splitApks}).
     */
    @Override
    public android.content.Context createContextForSplit(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        if (!SplitLoaders.isolated(mPackageName)) {
            return this;
        }
        ContextImpl c = new ContextImpl(mPackageName, mApkPath, mDataDir,
                SplitLoaders.loader(p0), mMainLooper, mResources);
        c.mApplication = mApplication;
        c.mResourcesOverride = mResourcesOverride;
        c.mWindowResources = mWindowResources;
        c.mDeviceProtected = mDeviceProtected;
        c.mUiContext = mUiContext;
        c.mAttributionTag = mAttributionTag;
        return c;
    }

    /**
     * A context over the same data directory: there is no file-based encryption, so device and
     * credential protected storage are one place (as on a device without FBE).
     */
    @Override
    public android.content.Context createDeviceProtectedStorageContext() {
        ContextImpl c = new ContextImpl(mPackageName, mApkPath, mDataDir, mClassLoader,
                mMainLooper, mResources);
        c.mApplication = mApplication;
        c.mResourcesOverride = mResourcesOverride;
        c.mWindowResources = mWindowResources;
        c.mThemeResource = mThemeResource;
        c.mDeviceProtected = true;
        c.mUiContext = mUiContext;
        c.mAttributionTag = mAttributionTag;
        return c;
    }

    /** A context for the one display: same resources, not a UI context (AOSP). */
    @Override
    public android.content.Context createDisplayContext(android.view.Display p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("display must not be null");
        }
        return derived(false);
    }

    /** A UI context for windows of {@code p0}; its window manager is its own. */
    @Override
    public android.content.Context createWindowContext(int p0, android.os.Bundle p1) {
        return derived(true);
    }

    @Override
    public android.content.Context createWindowContext(android.view.Display p0, int p1, android.os.Bundle p2) {
        if (p0 == null) {
            throw new IllegalArgumentException("Display must not be null");
        }
        return derived(true);
    }

    /** A context sharing this one's app state, resources and theme. */
    private ContextImpl derived(boolean ui) {
        ContextImpl c = new ContextImpl(mPackageName, mApkPath, mDataDir, mClassLoader,
                mMainLooper, mResources);
        c.mApplication = mApplication;
        c.mResourcesOverride = mResourcesOverride;
        c.mWindowResources = mWindowResources;
        c.mThemeResource = mThemeResource;
        c.mDeviceProtected = mDeviceProtected;
        c.mUiContext = ui;
        c.mAttributionTag = mAttributionTag;
        return c;
    }

    /** A context like this one whose app ops and attribution source carry {@code p0}. */
    @Override
    public android.content.Context createAttributionContext(String p0) {
        ContextImpl c = derived(mUiContext);
        c.mAttributionTag = p0;
        return c;
    }

    @Override
    public String getAttributionTag() {
        return mAttributionTag;
    }

    /**
     * A context for device {@code p0}. Only the default device exists (no virtual devices), so
     * any other id is refused with AOSP's IllegalArgumentException.
     */
    @Override
    public android.content.Context createDeviceContext(int p0) {
        if (p0 != DEVICE_ID_DEFAULT) {
            throw new IllegalArgumentException(
                    "Not a valid ID of the default device or any virtual device: " + p0);
        }
        return derived(mUiContext);
    }

    /** The one (default) device: no virtual devices here. */
    @Override
    public int getDeviceId() {
        return DEVICE_ID_DEFAULT;
    }

    /** Accepted (AOSP's argument checks); the device never changes, so it is never called. */
    @Override
    public void registerDeviceIdChangeListener(java.util.concurrent.Executor p0, java.util.function.IntConsumer p1) {
        java.util.Objects.requireNonNull(p0, "executor cannot be null");
        java.util.Objects.requireNonNull(p1, "listener cannot be null");
    }

    @Override
    public void unregisterDeviceIdChangeListener(java.util.function.IntConsumer p0) {
        java.util.Objects.requireNonNull(p0, "listener cannot be null");
    }

    @Override
    public boolean isUiContext() {
        return mUiContext;
    }

    @Override
    public android.content.Context createPackageContext(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        // AOSP answers NameNotFoundException for a package that isn't installed (apps probe
        // WebView providers this way) or that the app doesn't see.
        if (getPackageName().equals(p0)) {
            return this;
        }
        if ("android".equals(p0)) {
            // The framework package: its resources are the system ones.
            return new android.content.ContextWrapper(this) {
                @Override
                public String getPackageName() {
                    return "android";
                }

                @Override
                public android.content.res.Resources getResources() {
                    return android.content.res.Resources.getSystem();
                }

                @Override
                public android.content.res.AssetManager getAssets() {
                    return android.content.res.Resources.getSystem().getAssets();
                }
            };
        }
        // Another installed package the app sees: its resources and, with
        // CONTEXT_INCLUDE_CODE (which needs CONTEXT_IGNORE_SECURITY, as on Android for another
        // uid), a loader of its code under the framework.
        PackageRecord r = mResources.packageManager(mPackageName, mDataDir).record(p0);
        // A package whose APK can't be read has no resources: Android throws so then too.
        if (r == null || r.manifest() == null) {
            throw new android.content.pm.PackageManager.NameNotFoundException(p0);
        }
        ClassLoader loader = ContextImpl.class.getClassLoader();
        if ((p1 & CONTEXT_INCLUDE_CODE) != 0) {
            if ((p1 & CONTEXT_IGNORE_SECURITY) == 0) {
                throw new SecurityException("Requesting code from " + p0
                        + " to be run in process " + mPackageName);
            }
            loader = r.codeLoader();
        }
        ContextImpl c = new ContextImpl(p0, r.resources.apkPath(), r.dataDir(), loader,
                mMainLooper, r.resources);
        c.mApplication = c;
        return c;
    }

    @Override
    public String[] databaseList() {
        String[] names = getDatabasesDir().list();
        return names != null ? names : new String[0];
    }

    @Override
    public boolean deleteDatabase(String name) {
        try {
            return android.database.sqlite.SQLiteDatabase.deleteDatabase(getDatabasePath(name));
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public boolean deleteFile(String name) {
        return makeFilename(getFilesDir(), name).delete();
    }

    @Override
    public boolean deleteSharedPreferences(String name) {
        return SharedPreferencesImpl.delete(getSharedPreferencesPath(name));
    }

    @Override
    public void enforceCallingOrSelfPermission(String p0, String p1) {
        enforce(p0, checkCallingOrSelfPermission(p0), true, ownUid(), p1);
    }

    @Override
    public void enforceCallingOrSelfUriPermission(android.net.Uri p0, int p1, String p2) {
        if (!HostDocuments.allowed(p0, p1)) {
            throw new SecurityException(p2 + ": no access to " + p0);
        }
    }

    @Override
    public void enforceCallingPermission(String p0, String p1) {
        enforce(p0, checkCallingPermission(p0), false, ownUid(), p1);
    }

    @Override
    public void enforceCallingUriPermission(android.net.Uri p0, int p1, String p2) {
        enforceCallingOrSelfUriPermission(p0, p1, p2);
    }

    @Override
    public void enforcePermission(String p0, int p1, int p2, String p3) {
        enforce(p0, checkPermission(p0, p1, p2), false, p2, p3);
    }

    @Override
    public void enforceUriPermission(android.net.Uri p0, int p1, int p2, int p3, String p4) {
        throw new droiduin.NotImplemented("android.content.Context#enforceUriPermission(android.net.Uri,int,int,int,java.lang.String)");
    }

    @Override
    public void enforceUriPermission(android.net.Uri p0, String p1, String p2, int p3, int p4, int p5, String p6) {
        throw new droiduin.NotImplemented("android.content.Context#enforceUriPermission(android.net.Uri,java.lang.String,java.lang.String,int,int,int,java.lang.String)");
    }

    @Override
    public String[] fileList() {
        String[] names = getFilesDir().list();
        return names != null ? names : new String[0];
    }

    @Override
    public android.content.Context getApplicationContext() {
        if (mApplication != null) {
            return mApplication;
        }
        // AOSP asks the package's LoadedApk each time, so a context derived before the
        // Application existed (Firefox's locale wrapper in attachBaseContext) gets it once it
        // does. Another package's context keeps its own (createPackageContext sets it).
        android.app.Application app = android.app.ActivityThread.currentApplication();
        if (app != null && mPackageName.equals(app.getPackageName())) {
            mApplication = app;
        }
        return mApplication;
    }

    @Override
    public android.content.pm.ApplicationInfo getApplicationInfo() {
        return mResources.applicationInfo(mPackageName, mDataDir);
    }

    @Override
    public android.content.res.AssetManager getAssets() {
        return getResources().getAssets();
    }

    @Override
    public java.io.File getCacheDir() {
        return ensureDir(new java.io.File(mDataDir, "cache"));
    }

    @Override
    public ClassLoader getClassLoader() {
        return mClassLoader;
    }

    @Override
    public java.io.File getCodeCacheDir() {
        return ensureDir(new java.io.File(mDataDir, "code_cache"));
    }

    @Override
    public android.content.ContentResolver getContentResolver() {
        if (mContentResolver == null) {
            mContentResolver = new android.content.ContentResolver(this) {};
        }
        return mContentResolver;
    }

    @Override
    public java.io.File getDataDir() {
        return mDataDir;
    }

    /** {@code <data>/databases}, created if missing. */
    private File getDatabasesDir() {
        File dir = new File(mDataDir, "databases");
        ensureDir(dir);
        return dir;
    }

    /**
     * {@code <data>/databases/<name>}; an absolute name is used as is (its directory is
     * created), as on Android.
     */
    @Override
    public java.io.File getDatabasePath(String name) {
        if (name.charAt(0) == File.separatorChar) {
            File f = new File(name);
            File dir = f.getParentFile();
            if (dir != null && !dir.isDirectory()) {
                dir.mkdir();
            }
            return f;
        }
        if (name.indexOf(File.separatorChar) >= 0) {
            throw new IllegalArgumentException("File " + name + " contains a path separator");
        }
        return new File(getDatabasesDir(), name);
    }

    @Override
    public java.io.File getDir(String name, int mode) {
        checkMode(mode);
        File dir = makeFilename(mDataDir, "app_" + name);
        if (!dir.exists()) {
            dir.mkdir();
        }
        return dir;
    }

    @Override
    public java.io.File getExternalCacheDir() {
        return ensureDir(new File(externalAppDir("data"), "cache"));
    }

    @Override
    public java.io.File[] getExternalCacheDirs() {
        return new File[] {getExternalCacheDir()};
    }

    @Override
    public java.io.File getExternalFilesDir(String p0) {
        File files = new File(externalAppDir("data"), "files");
        return ensureDir(p0 == null ? files : new File(files, p0));
    }

    @Override
    public java.io.File[] getExternalFilesDirs(String p0) {
        return new File[] {getExternalFilesDir(p0)};
    }

    @Override
    @Deprecated
    public java.io.File[] getExternalMediaDirs() {
        return new File[] {ensureDir(externalAppDir("media"))};
    }

    @Override
    public java.io.File getFileStreamPath(String name) {
        return makeFilename(getFilesDir(), name);
    }

    @Override
    public java.io.File getFilesDir() {
        return ensureDir(new java.io.File(mDataDir, "files"));
    }

    @Override
    public android.os.Looper getMainLooper() {
        return mMainLooper;
    }

    @Override
    public java.io.File getNoBackupFilesDir() {
        return ensureDir(new java.io.File(mDataDir, "no_backup"));
    }

    @Override
    public java.io.File getObbDir() {
        return ensureDir(externalAppDir("obb"));
    }

    @Override
    public java.io.File[] getObbDirs() {
        return new File[] {getObbDir()};
    }

    @Override
    public String getPackageCodePath() {
        return mApkPath;
    }

    @Override
    public android.content.pm.PackageManager getPackageManager() {
        return mResources.packageManager(mPackageName, mDataDir);
    }

    @Override
    public String getPackageName() {
        return mPackageName;
    }

    /** App ops are attributed to the app's own package. */
    @Override
    public String getOpPackageName() {
        return mPackageName;
    }

    @Override
    public String getPackageResourcePath() {
        return mApkPath;
    }

    @Override
    public android.content.res.Resources getResources() {
        return mResourcesOverride != null ? mResourcesOverride : mResources.get();
    }

    /**
     * The display of the window this context shows in, whose metrics follow that window's size
     * (AOSP: the display adjusted to the window's bounds). Not those of a configuration
     * context's Resources, made at the size of their time, nor of what an app's
     * {@code getResources} override returns (Instagram's own copy, which it updates without
     * metrics).
     */
    @Override
    public android.view.Display getDisplay() {
        android.content.res.Resources window =
                mWindowResources != null ? mWindowResources : mResources.get();
        return android.view.Display.forWindow(window.getDisplayMetrics());
    }

    @Override
    public android.content.SharedPreferences getSharedPreferences(String name, int mode) {
        return SharedPreferencesImpl.get(getSharedPreferencesPath(name));
    }

    /**
     * The service name of each service class's name, for {@link #getSystemServiceName}, and
     * whether each service is made once per context (and kept) or is process-wide (its maker
     * returns the one instance). Keyed by names, and made by {@link #makeService}, so that no
     * service class loads before an app asks for it (AOSP's zygote preloads them all; here every
     * class loaded at startup costs each app's AOT cache).
     */
    private static final java.util.HashMap<String, String> SERVICE_NAMES =
            new java.util.HashMap<>(128);
    private static final java.util.HashMap<String, Boolean> PER_CONTEXT =
            new java.util.HashMap<>(128);

    private static void service(String name, String type, boolean perContext) {
        PER_CONTEXT.put(name, perContext);
        SERVICE_NAMES.put(type, name);
    }

    static {
        service(LAYOUT_INFLATER_SERVICE, "android.view.LayoutInflater", true);
        service(WINDOW_SERVICE, "android.view.WindowManager", true);
        service(ACCESSIBILITY_SERVICE, "android.view.accessibility.AccessibilityManager", false);
        service(CLIPBOARD_SERVICE, "android.content.ClipboardManager", true);
        service(TEXT_CLASSIFICATION_SERVICE,
                "android.view.textclassifier.TextClassificationManager", true);
        service(JOB_SCHEDULER_SERVICE, "android.app.job.JobScheduler", true);
        service(WIFI_SERVICE, "android.net.wifi.WifiManager", true);
        service(NSD_SERVICE, "android.net.nsd.NsdManager", false);
        service(BLUETOOTH_SERVICE, "android.bluetooth.BluetoothManager", false);
        service(SHORTCUT_SERVICE, "android.content.pm.ShortcutManager", false);
        service(ACTIVITY_SERVICE, "android.app.ActivityManager", true);
        service(APP_OPS_SERVICE, "android.app.AppOpsManager", true);
        service(USAGE_STATS_SERVICE, "android.app.usage.UsageStatsManager", false);
        service(NETWORK_STATS_SERVICE, "android.app.usage.NetworkStatsManager", false);
        service(ALARM_SERVICE, "android.app.AlarmManager", false);
        service(CONNECTIVITY_SERVICE, "android.net.ConnectivityManager", false);
        service(NOTIFICATION_SERVICE, "android.app.NotificationManager", false);
        service(AUDIO_SERVICE, "android.media.AudioManager", false);
        service(APPWIDGET_SERVICE, "android.appwidget.AppWidgetManager", false);
        service(TELEPHONY_SERVICE, "android.telephony.TelephonyManager", false);
        service(TELEPHONY_SUBSCRIPTION_SERVICE, "android.telephony.SubscriptionManager", false);
        service(TELECOM_SERVICE, "android.telecom.TelecomManager", false);
        service(SYSTEM_HEALTH_SERVICE, "android.os.health.SystemHealthManager", false);
        service(PERFORMANCE_HINT_SERVICE, "android.os.PerformanceHintManager", false);
        service(DEVICE_POLICY_SERVICE, "android.app.admin.DevicePolicyManager", false);
        service(USER_SERVICE, "android.os.UserManager", false);
        service(RESTRICTIONS_SERVICE, "android.content.RestrictionsManager", true);
        service(AUTOFILL_SERVICE, "android.view.autofill.AutofillManager", false);
        service(CREDENTIAL_SERVICE, "android.credentials.CredentialManager", true);
        service(INPUT_METHOD_SERVICE, "android.view.inputmethod.InputMethodManager", false);
        service(MEDIA_METRICS_SERVICE, "android.media.metrics.MediaMetricsManager", false);
        service(MEDIA_ROUTER_SERVICE, "android.media.MediaRouter", false);
        service(MEDIA_SESSION_SERVICE, "android.media.session.MediaSessionManager", true);
        service(MEDIA_PROJECTION_SERVICE, "android.media.projection.MediaProjectionManager", false);
        service(DROPBOX_SERVICE, "android.os.DropBoxManager", true);
        service(TEXT_SERVICES_MANAGER_SERVICE,
                "android.view.textservice.TextServicesManager", false);
        service(VIRTUAL_DEVICE_SERVICE, "android.companion.virtual.VirtualDeviceManager", false);
        service(GAME_SERVICE, "android.app.GameManager", true);
        service(FINGERPRINT_SERVICE, "android.hardware.fingerprint.FingerprintManager", true);
        service(LAUNCHER_APPS_SERVICE, "android.content.pm.LauncherApps", true);
        service(CROSS_PROFILE_APPS_SERVICE, "android.content.pm.CrossProfileApps", false);
        service(DISPLAY_SERVICE, "android.hardware.display.DisplayManager", true);
        service(STORAGE_SERVICE, "android.os.storage.StorageManager", false);
        service(SENSOR_SERVICE, "android.hardware.SensorManager", false);
        service(BATTERY_SERVICE, "android.os.BatteryManager", false);
        service(VIBRATOR_SERVICE, "android.os.Vibrator", false);
        service(VIBRATOR_MANAGER_SERVICE, "android.os.VibratorManager", false);
        service(CAMERA_SERVICE, "android.hardware.camera2.CameraManager", false);
        service(WALLPAPER_SERVICE, "android.app.WallpaperManager", false);
        service(STORAGE_STATS_SERVICE, "android.app.usage.StorageStatsManager", true);
        service(LOCATION_SERVICE, "android.location.LocationManager", true);
        service(POWER_SERVICE, "android.os.PowerManager", false);
        service(UI_MODE_SERVICE, "android.app.UiModeManager", false);
        service(INPUT_SERVICE, "android.hardware.input.InputManager", false);
        service(SEARCH_SERVICE, "android.app.SearchManager", false);
        service(DOWNLOAD_SERVICE, "android.app.DownloadManager", false);
        service(KEYGUARD_SERVICE, "android.app.KeyguardManager", false);
        service(STATUS_BAR_SERVICE, "android.app.StatusBarManager", true);
        service(ACCOUNT_SERVICE, "android.accounts.AccountManager", false);
        service(ROLE_SERVICE, "android.app.role.RoleManager", false);
        service(GRAMMATICAL_INFLECTION_SERVICE, "android.app.GrammaticalInflectionManager", false);
        service(LOCALE_SERVICE, "android.app.LocaleManager", true);
        service(BIOMETRIC_SERVICE, "android.hardware.biometrics.BiometricManager", false);
        service(PRINT_SERVICE, "android.print.PrintManager", false);
        service(CAPTIONING_SERVICE, "android.view.accessibility.CaptioningManager", true);
        service(USB_SERVICE, "android.hardware.usb.UsbManager", true);
        service(NFC_SERVICE, "android.nfc.NfcManager", false);
        service(DOMAIN_VERIFICATION_SERVICE,
                "android.content.pm.verify.domain.DomainVerificationManager", false);
    }

    /** A new service {@code name} (registered above), or its process-wide instance. */
    private Object makeService(String name) {
        switch (name) {
            case LAYOUT_INFLATER_SERVICE:
                return new droiduin.view.PhoneLayoutInflater(mOuterContext);
            case WINDOW_SERVICE:
                // A process without an Activity window (a service's) inflates its overlay
                // views after asking for the window manager: at the density they open at.
                droiduin.display.SubWindow.prepareOverlayDisplay(getResources());
                return new android.view.WindowManagerImpl(this);
            case ACCESSIBILITY_SERVICE:
                return android.view.accessibility.AccessibilityManager.getInstance();
            case CLIPBOARD_SERVICE: return new android.content.ClipboardManager(this);
            case TEXT_CLASSIFICATION_SERVICE:
                return android.view.textclassifier.TextClassificationManager.create(this);
            case JOB_SCHEDULER_SERVICE: return android.app.job.JobSchedulerImpl.create(this);
            case WIFI_SERVICE: return android.net.wifi.WifiManager.create(this);
            case NSD_SERVICE: return android.net.nsd.NsdManager.getInstance();
            case BLUETOOTH_SERVICE: return android.bluetooth.BluetoothManager.get();
            case SHORTCUT_SERVICE: return android.content.pm.ShortcutManager.get(this);
            case ACTIVITY_SERVICE: return android.app.ActivityManager.create(this);
            case APP_OPS_SERVICE: return android.app.AppOpsManager.create(this);
            case USAGE_STATS_SERVICE: return android.app.usage.UsageStatsManager.get();
            case NETWORK_STATS_SERVICE: return android.app.usage.NetworkStatsManager.get();
            case ALARM_SERVICE: return android.app.AlarmManager.get(this);
            case CONNECTIVITY_SERVICE: return android.net.ConnectivityManager.get();
            case NOTIFICATION_SERVICE: return android.app.NotificationManager.get(this);
            case AUDIO_SERVICE: return android.media.AudioManager.get();
            case APPWIDGET_SERVICE: return android.appwidget.AppWidgetManager.getInstance(this);
            case TELEPHONY_SERVICE: return android.telephony.TelephonyManager.get();
            case TELEPHONY_SUBSCRIPTION_SERVICE: return android.telephony.SubscriptionManager.get();
            case TELECOM_SERVICE: return android.telecom.TelecomManager.get();
            case SYSTEM_HEALTH_SERVICE: return android.os.health.SystemHealthManager.get();
            case PERFORMANCE_HINT_SERVICE: return android.os.PerformanceHintManager.get();
            case DEVICE_POLICY_SERVICE: return android.app.admin.DevicePolicyManager.get();
            case USER_SERVICE: return android.os.UserManager.get();
            case RESTRICTIONS_SERVICE:
                return android.content.RestrictionsManager.create(mOuterContext);
            case AUTOFILL_SERVICE: return android.view.autofill.AutofillManager.get();
            case CREDENTIAL_SERVICE:
                return new android.credentials.CredentialManager(mOuterContext);
            case INPUT_METHOD_SERVICE: return android.view.inputmethod.InputMethodManager.get();
            case MEDIA_METRICS_SERVICE: return android.media.metrics.MediaMetricsManager.get();
            case MEDIA_ROUTER_SERVICE: return android.media.MediaRouter.get();
            case MEDIA_SESSION_SERVICE:
                return android.media.session.MediaSessionManager.create(mOuterContext);
            case MEDIA_PROJECTION_SERVICE:
                return android.media.projection.MediaProjectionManager.get();
            case DROPBOX_SERVICE: return android.os.DropBoxManager.create(mOuterContext);
            case TEXT_SERVICES_MANAGER_SERVICE:
                return android.view.textservice.TextServicesManager.get();
            case VIRTUAL_DEVICE_SERVICE:
                return android.companion.virtual.VirtualDeviceManager.get();
            case GAME_SERVICE: return android.app.GameManager.create(mOuterContext);
            // Null for apps targeting O or later, as AOSP without FEATURE_FINGERPRINT.
            case FINGERPRINT_SERVICE:
                return android.hardware.fingerprint.FingerprintManager.forTarget(
                        getApplicationInfo().targetSdkVersion);
            case LAUNCHER_APPS_SERVICE: return new android.content.pm.LauncherApps(this);
            case CROSS_PROFILE_APPS_SERVICE: return android.content.pm.CrossProfileApps.get();
            case DISPLAY_SERVICE: return new android.hardware.display.DisplayManager(this);
            case STORAGE_SERVICE: return android.os.storage.StorageManager.get();
            case SENSOR_SERVICE: return android.hardware.SensorManager.get();
            case BATTERY_SERVICE: return android.os.BatteryManager.get();
            case VIBRATOR_SERVICE: return android.os.VibratorManager.defaultVibrator();
            case VIBRATOR_MANAGER_SERVICE: return android.os.VibratorManager.get();
            case CAMERA_SERVICE: return android.hardware.camera2.CameraManager.get();
            case WALLPAPER_SERVICE: return android.app.WallpaperManager.getInstance(this);
            case STORAGE_STATS_SERVICE: return android.app.usage.StorageStatsManager.create(this);
            case LOCATION_SERVICE: return android.location.LocationManager.create(this);
            case POWER_SERVICE: return android.os.PowerManager.get();
            case UI_MODE_SERVICE: return android.app.UiModeManager.get();
            case INPUT_SERVICE: return android.hardware.input.InputManager.get();
            case SEARCH_SERVICE: return android.app.SearchManager.get();
            case DOWNLOAD_SERVICE: return android.app.DownloadManager.create(this);
            case KEYGUARD_SERVICE: return android.app.KeyguardManager.get();
            case STATUS_BAR_SERVICE: return android.app.StatusBarManager.create(this);
            case ACCOUNT_SERVICE: return android.accounts.AccountManager.get(this);
            case ROLE_SERVICE: return android.app.role.RoleManager.get();
            case GRAMMATICAL_INFLECTION_SERVICE:
                return android.app.GrammaticalInflectionManager.get();
            case LOCALE_SERVICE: return android.app.LocaleManager.create(this);
            case BIOMETRIC_SERVICE: return android.hardware.biometrics.BiometricManager.get();
            case PRINT_SERVICE: return android.print.PrintManager.get();
            case CAPTIONING_SERVICE: return new android.view.accessibility.CaptioningManager(this);
            case USB_SERVICE: return android.hardware.usb.UsbManager.create(this);
            case NFC_SERVICE: return android.nfc.NfcManager.get();
            case DOMAIN_VERIFICATION_SERVICE:
                return android.content.pm.verify.domain.DomainVerificationManager.create(
                        mPackageName, this::webHosts, InstalledPackages::linkStates);
            default:
                throw new IllegalStateException("No maker for registered service " + name);
        }
    }

    /**
     * The hosts of the app's web links: the http and https authorities of its activities'
     * browsable, default VIEW filters, lower case (AOSP
     * DomainVerificationCollector.collectAllWebDomains).
     */
    private java.util.Set<String> webHosts() {
        java.util.LinkedHashSet<String> hosts = new java.util.LinkedHashSet<>();
        for (ManifestInfo.ActivityEntry a : mResources.activities(mPackageName, mDataDir)) {
            for (android.content.IntentFilter f : a.filters) {
                if (!f.hasAction(android.content.Intent.ACTION_VIEW)
                        || !f.hasCategory(android.content.Intent.CATEGORY_BROWSABLE)
                        || !f.hasCategory(android.content.Intent.CATEGORY_DEFAULT)
                        || !(f.hasDataScheme("http") || f.hasDataScheme("https"))) {
                    continue;
                }
                for (int i = 0; i < f.countDataAuthorities(); i++) {
                    hosts.add(f.getDataAuthority(i).getHost()
                            .toLowerCase(java.util.Locale.ROOT));
                }
            }
        }
        return hosts;
    }

    /** This context's per-context services, made on first use. */
    private final java.util.HashMap<String, Object> mServices = new java.util.HashMap<>();

    @Override
    public Object getSystemService(String name) {
        final Boolean perContext = PER_CONTEXT.get(name);
        if (perContext == null) {
            return null;
        }
        if (!perContext) {
            return makeService(name);
        }
        // Not computeIfAbsent: a factory may ask this context for another service.
        Object instance = mServices.get(name);
        if (instance == null) {
            instance = makeService(name);
            mServices.put(name, instance);
        }
        return instance;
    }

    @Override
    public String getSystemServiceName(Class<?> serviceClass) {
        return serviceClass == null ? null : SERVICE_NAMES.get(serviceClass.getName());
    }

    @Override
    public int getThemeResId() {
        return mThemeResource;
    }

    @Override
    public android.content.res.Resources.Theme getTheme() {
        if (mTheme == null) {
            // As AOSP: the manifest's theme, else Android's default for the targetSdk.
            mThemeResource = android.content.res.Resources.selectDefaultTheme(mThemeResource,
                    mOuterContext.getApplicationInfo().targetSdkVersion);
            mTheme = getResources().newTheme();
            mTheme.applyStyle(mThemeResource, true);
        }
        return mTheme;
    }

    @Override
    @Deprecated
    public android.graphics.drawable.Drawable getWallpaper() {
        throw new droiduin.NotImplemented("android.content.Context#getWallpaper()");
    }

    @Override
    @Deprecated
    public int getWallpaperDesiredMinimumHeight() {
        throw new droiduin.NotImplemented("android.content.Context#getWallpaperDesiredMinimumHeight()");
    }

    @Override
    @Deprecated
    public int getWallpaperDesiredMinimumWidth() {
        throw new droiduin.NotImplemented("android.content.Context#getWallpaperDesiredMinimumWidth()");
    }

    @Override
    public void grantUriPermission(String p0, android.net.Uri p1, int p2) {
        if (p0 == null || p1 == null || p0.equals(getPackageName())) {
            return;
        }
        if (!AmClient.grantUri(p0, p1, p2)) {
            throw new SecurityException("Not allowed to grant " + p1 + " to " + p0);
        }
    }

    @Override
    public boolean isDeviceProtectedStorage() {
        return mDeviceProtected;
    }

    /** As {@link #moveSharedPreferencesFrom}: the database is already in place. */
    @Override
    public boolean moveDatabaseFrom(android.content.Context p0, String p1) {
        if (p0.getDatabasePath(p1).getAbsoluteFile().equals(
                getDatabasePath(p1).getAbsoluteFile())) {
            return true;
        }
        throw new droiduin.NotImplemented("android.content.Context#moveDatabaseFrom(android.content.Context,java.lang.String)");
    }

    /**
     * Storage contexts of this app share one data dir, so moving between them finds the file
     * already in place.
     */
    @Override
    public boolean moveSharedPreferencesFrom(android.content.Context sourceContext, String name) {
        File source = new File(new File(sourceContext.getDataDir(), "shared_prefs"), name + ".xml");
        File target = getSharedPreferencesPath(name);
        if (source.getAbsoluteFile().equals(target.getAbsoluteFile())) {
            return true;
        }
        throw new droiduin.NotImplemented("android.content.Context#moveSharedPreferencesFrom(android.content.Context,java.lang.String)");
    }

    @Override
    public java.io.FileInputStream openFileInput(String name) throws java.io.FileNotFoundException {
        return new java.io.FileInputStream(makeFilename(getFilesDir(), name));
    }

    /** Permission bits from the mode are ignored: the data dir belongs to the user. */
    @Override
    public java.io.FileOutputStream openFileOutput(String name, int mode) throws java.io.FileNotFoundException {
        checkMode(mode);
        return new java.io.FileOutputStream(makeFilename(getFilesDir(), name),
                (mode & MODE_APPEND) != 0);
    }

    @Override
    public android.database.sqlite.SQLiteDatabase openOrCreateDatabase(String name, int mode,
            android.database.sqlite.SQLiteDatabase.CursorFactory factory) {
        return openOrCreateDatabase(name, mode, factory, null);
    }

    @Override
    public android.database.sqlite.SQLiteDatabase openOrCreateDatabase(String name, int mode,
            android.database.sqlite.SQLiteDatabase.CursorFactory factory,
            android.database.DatabaseErrorHandler errorHandler) {
        int flags = android.database.sqlite.SQLiteDatabase.CREATE_IF_NECESSARY;
        if ((mode & MODE_ENABLE_WRITE_AHEAD_LOGGING) != 0) {
            flags |= android.database.sqlite.SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING;
        }
        if ((mode & MODE_NO_LOCALIZED_COLLATORS) != 0) {
            flags |= android.database.sqlite.SQLiteDatabase.NO_LOCALIZED_COLLATORS;
        }
        return android.database.sqlite.SQLiteDatabase.openDatabase(
                getDatabasePath(name).getPath(), factory, flags, errorHandler);
    }

    @Override
    @Deprecated
    public android.graphics.drawable.Drawable peekWallpaper() {
        throw new droiduin.NotImplemented("android.content.Context#peekWallpaper()");
    }

    @Override
    public android.content.Intent registerReceiver(android.content.BroadcastReceiver p0, android.content.IntentFilter p1) {
        return registerReceiver(p0, p1, null, null, 0);
    }

    @Override
    public android.content.Intent registerReceiver(android.content.BroadcastReceiver p0, android.content.IntentFilter p1, int p2) {
        return registerReceiver(p0, p1, null, null, p2);
    }

    @Override
    public android.content.Intent registerReceiver(android.content.BroadcastReceiver p0, android.content.IntentFilter p1, String p2, android.os.Handler p3) {
        return registerReceiver(p0, p1, p2, p3, 0);
    }

    @Override
    public android.content.Intent registerReceiver(android.content.BroadcastReceiver p0, android.content.IntentFilter p1, String p2, android.os.Handler p3, int p4) {
        // Receivers other apps may reach are also registered with droiduin-system
        // ({@link RemoteBroadcasts}). The host's network changes are sent (sticky) by the services that watch it: start
        // them, which publishes their current state, as the audio service does the ringer mode. The
        // battery isn't watched: its sticky intent is read now.
        if (p1.hasAction(android.net.ConnectivityManager.CONNECTIVITY_ACTION)) {
            android.net.ConnectivityManager.get();
        }
        if (p1.hasAction(android.net.wifi.WifiManager.WIFI_STATE_CHANGED_ACTION)
                || p1.hasAction(android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION)) {
            android.net.wifi.WifiManager.create(this);
        }
        if (p1.hasAction(android.content.Intent.ACTION_BATTERY_CHANGED)) {
            Broadcasts.stick(android.os.BatteryManager.changedIntent());
        }
        if (p1.hasAction(android.media.AudioManager.RINGER_MODE_CHANGED_ACTION)) {
            android.media.AudioManager.get(); // publishes the sticky ringer mode
        }
        android.content.Intent sticky = Broadcasts.register(this, p0, p1, p3);
        RemoteBroadcasts.register(this, p0, p1, p2, p3, p4);
        return sticky;
    }

    @Override
    @Deprecated
    public void removeStickyBroadcast(android.content.Intent p0) {
        Broadcasts.unstick(p0);
    }

    @Override
    @Deprecated
    public void removeStickyBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1) {
        throw new droiduin.NotImplemented("android.content.Context#removeStickyBroadcastAsUser(android.content.Intent,android.os.UserHandle)");
    }

    @Override
    public void revokeUriPermission(android.net.Uri p0, int p1) {
        if (android.os.ServiceManager.isConnected()) {
            AmClient.revokeUri(p0, p1, null);
        }
    }

    @Override
    public void revokeUriPermission(String p0, android.net.Uri p1, int p2) {
        if (p0 != null && android.os.ServiceManager.isConnected()) {
            AmClient.revokeUri(p1, p2, p0);
        }
    }

    @Override
    public void sendBroadcast(android.content.Intent p0) {
        sendBroadcast(p0, (String) null);
    }

    @Override
    public void sendBroadcast(android.content.Intent p0, String p1) {
        // The launcher's receiver: Droiduin's dialog asks to pin it (PinnedShortcuts).
        if (PinnedShortcuts.ACTION_INSTALL_SHORTCUT.equals(p0.getAction())) {
            PinnedShortcuts.installLegacy(this, p0);
        }
        Broadcasts.send(p0);
        if (RemoteBroadcasts.mayBeRemote(p0, getPackageName())) {
            RemoteBroadcasts.send(p0, p1);
        }
    }

    /** The options ({@code BroadcastOptions}) change nothing. */
    @Override
    public void sendBroadcast(android.content.Intent p0, String p1, android.os.Bundle p2) {
        sendBroadcast(p0, p1);
    }

    @Override
    public void sendBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1) {
        throw new droiduin.NotImplemented("android.content.Context#sendBroadcastAsUser(android.content.Intent,android.os.UserHandle)");
    }

    @Override
    public void sendBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, String p2) {
        throw new droiduin.NotImplemented("android.content.Context#sendBroadcastAsUser(android.content.Intent,android.os.UserHandle,java.lang.String)");
    }

    @Override
    public void sendOrderedBroadcast(android.content.Intent p0, String p1) {
        sendOrderedBroadcast(p0, p1, (android.content.BroadcastReceiver) null, null, 0, null,
                null);
    }

    @Override
    public void sendOrderedBroadcast(android.content.Intent p0, String p1, android.content.BroadcastReceiver p2, android.os.Handler p3, int p4, String p5, android.os.Bundle p6) {
        Broadcasts.sendOrdered(this, p0, p2, p3, p4, p5, p6,
                RemoteBroadcasts.mayBeRemote(p0, getPackageName()), p1);
    }

    /** The options ({@code BroadcastOptions}) change nothing for the app's own receivers. */
    @Override
    public void sendOrderedBroadcast(android.content.Intent p0, String p1, android.os.Bundle p2) {
        sendOrderedBroadcast(p0, p1);
    }

    @Override
    public void sendOrderedBroadcast(android.content.Intent p0, String p1, android.os.Bundle p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, String p6, android.os.Bundle p7) {
        sendOrderedBroadcast(p0, p1, p3, p4, p5, p6, p7);
    }

    /** App ops never deny. */
    @Override
    public void sendOrderedBroadcast(android.content.Intent p0, String p1, String p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, String p6, android.os.Bundle p7) {
        sendOrderedBroadcast(p0, p1, p3, p4, p5, p6, p7);
    }

    @Override
    public void sendOrderedBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, String p2, android.content.BroadcastReceiver p3, android.os.Handler p4, int p5, String p6, android.os.Bundle p7) {
        throw new droiduin.NotImplemented("android.content.Context#sendOrderedBroadcastAsUser(android.content.Intent,android.os.UserHandle,java.lang.String,android.content.BroadcastReceiver,android.os.Handler,int,java.lang.String,android.os.Bundle)");
    }

    @Override
    @Deprecated
    public void sendStickyBroadcast(android.content.Intent p0) {
        Broadcasts.stickForSend(p0);
        Broadcasts.send(p0);
    }

    @Override
    @Deprecated
    public void sendStickyBroadcast(android.content.Intent p0, android.os.Bundle p1) {
        sendStickyBroadcast(p0);
    }

    @Override
    @Deprecated
    public void sendStickyBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1) {
        throw new droiduin.NotImplemented("android.content.Context#sendStickyBroadcastAsUser(android.content.Intent,android.os.UserHandle)");
    }

    @Override
    @Deprecated
    public void sendStickyOrderedBroadcast(android.content.Intent p0, android.content.BroadcastReceiver p1, android.os.Handler p2, int p3, String p4, android.os.Bundle p5) {
        Broadcasts.stickForSend(p0);
        Broadcasts.sendOrdered(this, p0, p1, p2, p3, p4, p5);
    }

    @Override
    @Deprecated
    public void sendStickyOrderedBroadcastAsUser(android.content.Intent p0, android.os.UserHandle p1, android.content.BroadcastReceiver p2, android.os.Handler p3, int p4, String p5, android.os.Bundle p6) {
        throw new droiduin.NotImplemented("android.content.Context#sendStickyOrderedBroadcastAsUser(android.content.Intent,android.os.UserHandle,android.content.BroadcastReceiver,android.os.Handler,int,java.lang.String,android.os.Bundle)");
    }

    @Override
    public void setTheme(int resid) {
        if (resid != mThemeResource) {
            mThemeResource = resid;
            mTheme = null;
        }
    }

    @Override
    @Deprecated
    public void setWallpaper(android.graphics.Bitmap p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.Context#setWallpaper(android.graphics.Bitmap)");
    }

    @Override
    @Deprecated
    public void setWallpaper(java.io.InputStream p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.Context#setWallpaper(java.io.InputStream)");
    }

    @Override
    public void startActivities(android.content.Intent[] p0) {
        startActivities(p0, null);
    }

    @Override
    public void startActivities(android.content.Intent[] p0, android.os.Bundle p1) {
        // Android asks a non-Activity context for FLAG_ACTIVITY_NEW_TASK; there is one task.
        ActivityTask.startActivities(null, p0, -1);
    }

    @Override
    public void startActivity(android.content.Intent p0) {
        startActivity(p0, null);
    }

    @Override
    public void startActivity(android.content.Intent p0, android.os.Bundle p1) {
        startActivities(new android.content.Intent[] {p0}, p1);
    }

    @Override
    public android.content.ComponentName startForegroundService(android.content.Intent p0) {
        return Services.startFromApp(p0);
    }

    @Override
    public boolean startInstrumentation(android.content.ComponentName p0, String p1, android.os.Bundle p2) {
        throw new droiduin.NotImplemented("android.content.Context#startInstrumentation(android.content.ComponentName,java.lang.String,android.os.Bundle)");
    }

    @Override
    public void startIntentSender(android.content.IntentSender p0, android.content.Intent p1, int p2, int p3, int p4) throws android.content.IntentSender.SendIntentException {
        throw new droiduin.NotImplemented("android.content.Context#startIntentSender(android.content.IntentSender,android.content.Intent,int,int,int)");
    }

    @Override
    public void startIntentSender(android.content.IntentSender p0, android.content.Intent p1, int p2, int p3, int p4, android.os.Bundle p5) throws android.content.IntentSender.SendIntentException {
        throw new droiduin.NotImplemented("android.content.Context#startIntentSender(android.content.IntentSender,android.content.Intent,int,int,int,android.os.Bundle)");
    }

    @Override
    public android.content.ComponentName startService(android.content.Intent p0) {
        return Services.startFromApp(p0);
    }

    @Override
    public boolean stopService(android.content.Intent p0) {
        return Services.stop(p0);
    }

    @Override
    public void unbindService(android.content.ServiceConnection p0) {
        Services.unbind(p0);
    }

    @Override
    public void unregisterReceiver(android.content.BroadcastReceiver p0) {
        RemoteBroadcasts.unregister(p0);
        Broadcasts.unregister(p0);
    }
}
