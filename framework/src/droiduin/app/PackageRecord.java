package droiduin.app;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * One package as the app's {@link ApplicationPackageManager} reports it: the app itself,
 * another installed package it sees ({@link InstalledPackages}), or an APK file
 * ({@code getPackageArchiveInfo}), the platform package {@code android}
 * ({@link #platform}), the desktop's browser ({@link #browser}) or its input method
 * ({@link #inputMethod}). Its manifest is read through its resources, its parts on first use;
 * its signer certificates come from the install, or from the file for an APK file.
 *
 * <p>The app's and other installed packages' components carry the enabled states the app
 * set at runtime over their manifest's ({@link #state}): the app dir's
 * {@code component-states}, which droiduin-system writes when the app sets one
 * (crates/system/src/component_states.rs), read again whenever it changes, so a provider
 * another app enables reaches this app as on Android.
 */
final class PackageRecord {
    enum Kind {
        SELF, INSTALLED, ARCHIVE, PLATFORM, BROWSER, IME;

        /** Whether it is part of the system: framework-res, system uid, platform-signed. */
        boolean system() {
            return this == PLATFORM || this == BROWSER || this == IME;
        }
    }

    /** The platform package's name (AOSP {@code PLATFORM_PACKAGE_NAME}). */
    static final String PLATFORM_PACKAGE = "android";

    final String packageName;
    final Kind kind;
    final ContextImpl.SharedResources resources;
    /** The APK's modification time when this was made: a newer one is an update. */
    final long apkModified;
    private final File mDataDir;
    private ApplicationInfo mApp;
    private List<ManifestInfo.ComponentEntry> mProviders;
    private List<ManifestInfo.ComponentEntry> mServices;
    private List<ManifestInfo.ComponentEntry> mReceivers;
    private PackageSigners mSigners;
    /** Guarded by {@link #mCodeLoaderLock}. */
    private ClassLoader mCodeLoader;
    private final Object mCodeLoaderLock = new Object();
    private android.os.Bundle mMetaData;
    private boolean mMetaDataRead;
    private List<ManifestInfo.PropertyEntry> mProperties;
    private boolean mUnreadableLogged;
    /** The enabled states set at runtime, by class name; guarded by {@code this}. */
    private final java.util.HashMap<String, Integer> mStates = new java.util.HashMap<>();
    /** The manifest's {@code enabled} of components whose state was applied, by class name. */
    private final java.util.HashMap<String, Boolean> mManifestEnabled = new java.util.HashMap<>();
    /** The states file's modification time when {@link #mStates} was read; -1 before. */
    private long mStatesModified = -1;

    /** The states file's name in the app dir (crates/system/src/component_states.rs). */
    private static final String STATES_FILE = "component-states";
    private static final String STATES_MAGIC = "droiduin-component-states 1";
    /** Where versions before droiduin-system kept the app's states: its data dir. */
    private static final String OLD_STATES_FILE = ".droiduin_components";

    PackageRecord(String packageName, Kind kind, ContextImpl.SharedResources resources,
            File dataDir) {
        this.packageName = packageName;
        this.kind = kind;
        this.resources = resources;
        apkModified = new File(resources.apkPath()).lastModified();
        mDataDir = dataDir;
    }

    /**
     * The record of APK file {@code apk} (installed package {@code packageName}, or an
     * uninstalled file when that is null), with {@code base}'s framework and display; null
     * when the file has no readable manifest.
     */
    static PackageRecord of(ContextImpl.SharedResources base, String apk, String packageName) {
        ContextImpl.SharedResources res = base.forApk(apk);
        String name = packageName;
        try {
            if (name == null) {
                name = ManifestInfo.packageName(res.get());
            }
        } catch (RuntimeException e) {
            android.util.Log.w("PackageManager", "Cannot read " + apk + ": " + e);
            return null;
        }
        if (name == null) {
            return null;
        }
        File dataDir = android.os.Environment.appDataDirectory(name);
        return new PackageRecord(name, packageName != null ? Kind.INSTALLED : Kind.ARCHIVE,
                res, dataDir);
    }

    /**
     * The platform package {@code android} as AOSP reports it: framework-res (with
     * {@code base}'s framework), a persistent system package of the system uid that runs in
     * process {@code system}, versioned as the platform (SDK level and release), signed with
     * the platform certificate ({@link PackageSigners#platform}). It declares no components.
     */
    static PackageRecord platform(ContextImpl.SharedResources base) {
        return new PackageRecord(PLATFORM_PACKAGE, Kind.PLATFORM,
                base.forApk(base.frameworkResPath()),
                new File(android.os.Environment.getDataDirectory(), "system"));
    }

    /**
     * The desktop's browser ({@link HostBrowser}): a system package with framework-res as
     * its code, of the system uid, versioned and signed as the platform. Its activity is
     * reported by intent queries only.
     */
    static PackageRecord browser(ContextImpl.SharedResources base) {
        return new PackageRecord(HostBrowser.PACKAGE, Kind.BROWSER,
                base.forApk(base.frameworkResPath()),
                android.os.Environment.appDataDirectory(HostBrowser.PACKAGE));
    }

    /**
     * The desktop's input method ({@link HostInputMethod}): a system package like the
     * browser, whose one service its {@link #services} lists.
     */
    static PackageRecord inputMethod(ContextImpl.SharedResources base) {
        return new PackageRecord(HostInputMethod.PACKAGE, Kind.IME,
                base.forApk(base.frameworkResPath()),
                android.os.Environment.appDataDirectory(HostInputMethod.PACKAGE));
    }

    /** What the system uid's packages request, read once ({@link #systemRequests}). */
    private static java.util.Set<String> sSystemRequests;

    /**
     * The permissions the system uid's packages request: the platform manifest's
     * (framework-res), the browser's ({@link HostBrowser#PERMISSIONS}) and the input
     * method's ({@link HostInputMethod#PERMISSIONS}). AOSP grants a package by name what its
     * uid requests, and a shared uid ({@code android.uid.system}) what any of its packages
     * requests ({@code PermissionManagerServiceImpl.checkPermission}), so each system package
     * holds these and no others. Read once, from any system package's record.
     */
    java.util.Set<String> systemRequests() {
        synchronized (PackageRecord.class) {
            if (sSystemRequests == null) {
                java.util.HashSet<String> all = new java.util.HashSet<>();
                try {
                    all.addAll(ManifestInfo.requestedPermissions(resources.get()));
                } catch (IllegalStateException e) {
                    android.util.Log.w("PackageManager", "Cannot read framework-res: " + e);
                }
                java.util.Collections.addAll(all, HostBrowser.PERMISSIONS);
                java.util.Collections.addAll(all, HostInputMethod.PERMISSIONS);
                sSystemRequests = all;
            }
            return sSystemRequests;
        }
    }

    /**
     * The ApplicationInfo, shared (the app's is its context's), without meta-data: callers
     * copy it before changing it. Another package's native library dir is its app dir's
     * {@code lib}; an APK file has none.
     */
    synchronized ApplicationInfo app() {
        if (mApp == null) {
            mApp = kind == Kind.PLATFORM ? platformApp()
                    : kind == Kind.BROWSER ? systemApp(HostBrowser.applicationInfo())
                    : kind == Kind.IME ? systemApp(HostInputMethod.applicationInfo())
                    : manifest() != null ? resources.applicationInfo(packageName, mDataDir)
                    : unreadableApp();
            if (kind == Kind.ARCHIVE) {
                // An APK file is no system package, whatever its name.
                mApp.flags &= ~(ApplicationInfo.FLAG_INSTALLED | ApplicationInfo.FLAG_SYSTEM);
                mApp.privateFlags &= ~ApplicationInfo.PRIVATE_FLAG_PRIVILEGED;
            }
            if (kind == Kind.INSTALLED) {
                mApp.uid = InstalledPackages.uid(packageName);
            }
            if (kind == Kind.ARCHIVE) {
                // Nothing extracted: Android reports none for an APK file either.
                mApp.nativeLibraryDir = mApp.nativeLibraryRootDir = null;
            }
        }
        return mApp;
    }

    /**
     * The package's resources, where its manifest is read; null (with a warning, once) when
     * an installed package's APK can't be read, say while it isn't bound into the sandbox
     * yet. Android's PackageManager still reports a package whose code path vanished, from
     * what it recorded at install, with the package name for its label; this reports it
     * with what the install left outside the APK. The app's own APK must load.
     */
    synchronized android.content.res.Resources manifest() {
        if (kind == Kind.SELF) {
            return resources.get();
        }
        if (kind.system()) {
            return null; // framework-res is no app: its own manifest is no package's
        }
        try {
            return resources.get();
        } catch (IllegalStateException e) {
            if (!mUnreadableLogged) {
                mUnreadableLogged = true;
                android.util.Log.w("PackageManager", "Cannot read " + resources.apkPath()
                        + " of " + packageName + ": " + (e.getCause() != null ? e.getCause() : e));
            }
            return null;
        }
    }

    /** The platform package's ApplicationInfo (AOSP's for {@code android}). */
    private ApplicationInfo platformApp() {
        ApplicationInfo info = new ApplicationInfo();
        info.packageName = packageName;
        info.processName = "system";
        info.nonLocalizedLabel = "Android System";
        info.sourceDir = info.publicSourceDir = resources.apkPath();
        info.dataDir = info.deviceProtectedDataDir = mDataDir.getPath();
        info.primaryCpuAbi = System.getProperty("droiduin.host_abi", "x86_64");
        info.enabled = true;
        info.uid = android.os.Process.SYSTEM_UID;
        info.minSdkVersion = info.targetSdkVersion = info.compileSdkVersion =
                android.os.Build.VERSION.SDK_INT;
        info.compileSdkVersionCodename = android.os.Build.VERSION.RELEASE;
        info.flags = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_PERSISTENT
                | ApplicationInfo.FLAG_INSTALLED | ApplicationInfo.FLAG_SUPPORTS_RTL
                | ApplicationInfo.FLAG_ALLOW_CLEAR_USER_DATA;
        return info;
    }

    /** A system package's {@code info} with framework-res as its code and its data dir. */
    private ApplicationInfo systemApp(ApplicationInfo info) {
        info.sourceDir = info.publicSourceDir = resources.apkPath();
        info.dataDir = info.deviceProtectedDataDir = mDataDir.getPath();
        return info;
    }

    /** The ApplicationInfo of a package whose APK can't be read: no label, no components. */
    private ApplicationInfo unreadableApp() {
        ApplicationInfo info = new ApplicationInfo();
        info.packageName = info.processName = packageName;
        info.sourceDir = info.publicSourceDir = resources.apkPath();
        info.dataDir = info.deviceProtectedDataDir = mDataDir.getPath();
        info.primaryCpuAbi = System.getProperty("droiduin.host_abi", "x86_64");
        info.enabled = true;
        info.uid = android.os.Process.myUid(); // app() sets an installed package's
        info.flags = ApplicationInfo.FLAG_HAS_CODE | ApplicationInfo.FLAG_INSTALLED;
        return info;
    }

    /** The ApplicationInfo a lookup returns: a copy, with its meta-data only if asked. */
    ApplicationInfo app(long flags) {
        ApplicationInfo info = new ApplicationInfo(app());
        if ((flags & PackageManager.GET_META_DATA) != 0) {
            synchronized (this) {
                if (!mMetaDataRead) {
                    android.content.res.Resources res = manifest();
                    mMetaData = res != null ? ManifestInfo.applicationMetaData(res) : null;
                    mMetaDataRead = true;
                }
                info.metaData = mMetaData != null ? new android.os.Bundle(mMetaData) : null;
            }
        }
        return info;
    }

    /** The package's data dir (another package's is not readable by the app). */
    File dataDir() {
        return mDataDir;
    }

    /**
     * A loader of the package's code under the framework (Android's boot class path), made
     * once: {@code createPackageContext} with {@code CONTEXT_INCLUDE_CODE}. Making it may
     * translate the package's code ({@link #newCodeLoader}), seconds for microG's, so it
     * holds a lock of its own: the record's would keep other threads from the package's
     * manifest meanwhile (Maps' main thread waited on a {@code getPackageInfo} of microG while
     * its Cronet loader was made).
     */
    ClassLoader codeLoader() {
        String libs = app().nativeLibraryDir;
        synchronized (mCodeLoaderLock) {
            if (mCodeLoader == null) {
                mCodeLoader = newCodeLoader(libs);
            }
            return mCodeLoader;
        }
    }

    /**
     * The package's code as Android loads it for another app: a loader of its APK under one of
     * the shared libraries it uses (if any) under the framework, native libraries from
     * {@code libraryDir}. An installed package's loader reads the package's install-time jar,
     * even one that used classes it couldn't see ({@code classes.jar.partial}): the
     * translation saw what this loader sees. So every app that loads the package's code
     * this way (microG's: Google's client libraries do, to reach its dynamite loader) shares
     * that one translation. Only one not yet translated for this translator version is
     * translated here, for this app.
     */
    private ClassLoader newCodeLoader(String libraryDir) {
        String apk = resources.apkPath();
        String[] code = kind == Kind.INSTALLED ? InstalledPackages.installedCode(apk) : null;
        if (code == null) {
            return new dalvik.system.PathClassLoader(apk, libraryDir, null);
        }
        ClassLoader parent = ContextImpl.class.getClassLoader();
        if (code.length > 1) {
            // Beside framework.jar, as framework-res.apk is.
            File framework = new File(System.getProperty("droiduin.framework_res", ""))
                    .getAbsoluteFile().getParentFile();
            java.net.URL[] jars = new java.net.URL[code.length - 1];
            for (int i = 1; i < code.length; i++) {
                try {
                    jars[i - 1] = new File(framework, code[i]).toURI().toURL();
                } catch (java.net.MalformedURLException e) {
                    throw new IllegalStateException(e);
                }
            }
            parent = new java.net.URLClassLoader(packageName + ":libraries", jars, parent);
        }
        if (code[0].isEmpty()) {
            return new dalvik.system.PathClassLoader(apk, libraryDir, parent);
        }
        return new AppClassLoader(packageName, new File(code[0]), new File(apk), libraryDir,
                parent);
    }

    synchronized List<ManifestInfo.ActivityEntry> activities() {
        if (manifest() == null) {
            return List.of();
        }
        List<ManifestInfo.ActivityEntry> list = resources.activities(packageName, mDataDir);
        refreshStates();
        for (ManifestInfo.ActivityEntry e : list) {
            applyState(e.info);
        }
        return list;
    }

    synchronized List<ManifestInfo.ComponentEntry> providers() {
        if (mProviders == null) {
            android.content.res.Resources res = manifest();
            if (res == null) {
                return List.of();
            }
            mProviders = withStates(ManifestInfo.components(res, app(), "provider"));
        }
        refreshStates();
        return mProviders;
    }

    synchronized List<ManifestInfo.ComponentEntry> services() {
        if (mServices == null && kind == Kind.IME) {
            mServices = List.of(new ManifestInfo.ComponentEntry(HostInputMethod.serviceInfo(),
                    new android.content.IntentFilter[0]));
        }
        if (mServices == null) {
            android.content.res.Resources res = manifest();
            if (res == null) {
                return List.of();
            }
            mServices = withStates(ManifestInfo.components(res, app(), "service"));
        }
        refreshStates();
        return mServices;
    }

    synchronized List<ManifestInfo.ComponentEntry> receivers() {
        if (mReceivers == null) {
            android.content.res.Resources res = manifest();
            if (res == null) {
                return List.of();
            }
            mReceivers = withStates(ManifestInfo.components(res, app(), "receiver"));
        }
        refreshStates();
        return mReceivers;
    }

    // ---- component enabled states ----

    /**
     * The enabled state the app set on its component {@code className}
     * ({@code COMPONENT_ENABLED_STATE_*}; the default when none).
     */
    synchronized int state(String className) {
        refreshStates();
        return mStates.getOrDefault(className, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT);
    }

    /**
     * The app's own component {@code info} gets enabled state {@code state}: droiduin-system
     * stores it, where other apps see it. Without droiduin-system it holds for this run only.
     */
    void setState(android.content.pm.ComponentInfo info, int state) {
        boolean stored = AmClient.setComponentStates(java.util.Map.of(info.name, state));
        synchronized (this) {
            refreshStates();
            putState(info.name, state);
            applyState(info);
            if (stored) {
                mStatesModified = statesFile().lastModified();
            }
        }
    }

    private void putState(String className, int state) {
        if (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
            mStates.remove(className);
        } else {
            mStates.put(className, state);
        }
    }

    /** {@code list} with the states applied (a component list just read). */
    private <T extends ManifestInfo.ComponentEntry> List<T> withStates(List<T> list) {
        refreshStates();
        for (T e : list) {
            applyState(e.info);
        }
        return list;
    }

    /** Sets {@code info.enabled} from its state and its manifest's (guarded by this). */
    private void applyState(android.content.pm.ComponentInfo info) {
        Boolean manifest = mManifestEnabled.putIfAbsent(info.name, info.enabled);
        int state = mStates.getOrDefault(info.name, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT);
        info.enabled = state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                || state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                        && (manifest != null ? manifest : info.enabled);
    }

    /**
     * Reads the states file again when it changed since the last read, and applies it to
     * the components read so far (guarded by this). The app's own first read also moves
     * the states an earlier version kept in its data dir to droiduin-system.
     */
    private void refreshStates() {
        if (kind != Kind.SELF && kind != Kind.INSTALLED) {
            return;
        }
        File file = statesFile();
        long modified = file.lastModified();
        boolean first = mStatesModified < 0;
        if (modified == mStatesModified) {
            return;
        }
        mStatesModified = modified;
        mStates.clear();
        if (modified != 0) {
            readStates(file);
        }
        if (first && kind == Kind.SELF) {
            moveOldStates();
        }
        for (List<? extends ManifestInfo.ComponentEntry> list
                : java.util.Arrays.asList(mProviders, mServices, mReceivers)) {
            for (int i = 0; list != null && i < list.size(); i++) {
                applyState(list.get(i).info);
            }
        }
        // Activities: applied as activities() hands them out.
    }

    private void readStates(File file) {
        List<String> lines;
        try {
            lines = java.nio.file.Files.readAllLines(file.toPath());
        } catch (java.io.IOException e) {
            return; // replaced or removed meanwhile: the next look reads it
        }
        if (lines.isEmpty() || !STATES_MAGIC.equals(lines.get(0))) {
            return;
        }
        for (String line : lines.subList(1, lines.size())) {
            int tab = line.indexOf('\t');
            if (tab > 0 && line.length() == tab + 2) {
                int state = line.charAt(tab + 1) - '0';
                if (state >= PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        && state <= PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED) {
                    mStates.put(line.substring(0, tab), state);
                }
            }
        }
    }

    /**
     * The states an earlier version kept in the data dir ({@code <class>\t<state>} lines):
     * given to droiduin-system, then the old file goes (guarded by this).
     */
    private void moveOldStates() {
        File old = new File(mDataDir, OLD_STATES_FILE);
        List<String> lines;
        try {
            lines = java.nio.file.Files.readAllLines(old.toPath());
        } catch (java.io.IOException e) {
            return;
        }
        java.util.HashMap<String, Integer> moved = new java.util.HashMap<>();
        for (String line : lines) {
            int tab = line.indexOf('\t');
            try {
                int state = tab > 0 ? Integer.parseInt(line.substring(tab + 1)) : 0;
                if (state >= PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        && state <= PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
                        && !mStates.containsKey(line.substring(0, tab))) {
                    moved.put(line.substring(0, tab), state);
                }
            } catch (NumberFormatException e) {
                // A damaged line: that component keeps its manifest state.
            }
        }
        if (!moved.isEmpty() && !AmClient.setComponentStates(moved)) {
            return; // kept for the next run
        }
        for (java.util.Map.Entry<String, Integer> e : moved.entrySet()) {
            putState(e.getKey(), e.getValue());
        }
        mStatesModified = statesFile().lastModified();
        old.delete();
    }

    /** In the package's app dir (not the APK's: {@code droiduin run <app.apk>} names a file). */
    private File statesFile() {
        return new File(new File(android.os.Environment.prefixDataDirectory(),
                "app/" + packageName), STATES_FILE);
    }

    /** The manifest's {@code <property>}s, read on first use. */
    synchronized List<ManifestInfo.PropertyEntry> properties() {
        if (mProperties == null) {
            android.content.res.Resources res = manifest();
            if (res == null) {
                return List.of();
            }
            mProperties = ManifestInfo.properties(res, packageName);
        }
        return mProperties;
    }

    synchronized PackageSigners signers() {
        if (mSigners == null) {
            mSigners = kind == Kind.ARCHIVE ? PackageSigners.ofArchive(resources.apkPath())
                    : kind.system() ? PackageSigners.platform()
                    : PackageSigners.read(packageName, resources.apkPath())
                            .component(packageName, manifest());
        }
        return mSigners;
    }

    /** {@code getPackageInfo} with {@code flags}. */
    PackageInfo packageInfo(long flags) {
        android.content.res.Resources res = manifest();
        PackageInfo info;
        if (res != null) {
            info = ManifestInfo.packageInfo(res, app());
        } else {
            info = new PackageInfo();
            info.packageName = packageName;
            if (kind.system()) {
                info.setLongVersionCode(android.os.Build.VERSION.SDK_INT);
                info.versionName = android.os.Build.VERSION.RELEASE;
                info.sharedUserId = "android.uid.system";
                info.firstInstallTime = info.lastUpdateTime = apkModified;
            }
        }
        info.applicationInfo = app(flags);
        if ((flags & PackageManager.GET_SIGNATURES) != 0) {
            info.signatures = signers().signatures();
        }
        if ((flags & PackageManager.GET_SIGNING_CERTIFICATES) != 0) {
            info.signingInfo = signers().signingInfo();
        }
        if (res != null && (flags & PackageManager.GET_CONFIGURATIONS) != 0) {
            info.reqFeatures = ManifestInfo.features(res);
        }
        if (res != null && (flags & PackageManager.GET_PERMISSIONS) != 0) {
            java.util.Set<String> requested = ManifestInfo.requestedPermissions(res);
            info.requestedPermissions = requested.isEmpty() ? null
                    : requested.toArray(new String[0]);
        }
        if ((flags & PackageManager.GET_ACTIVITIES) != 0) {
            ArrayList<android.content.pm.ActivityInfo> list = new ArrayList<>();
            for (ManifestInfo.ActivityEntry e : activities()) {
                if (enabled(e.info, flags)) {
                    list.add(stripped(new android.content.pm.ActivityInfo(e.info), flags));
                }
            }
            info.activities = list.isEmpty() ? null
                    : list.toArray(new android.content.pm.ActivityInfo[0]);
        }
        if ((flags & PackageManager.GET_SERVICES) != 0) {
            ArrayList<android.content.pm.ServiceInfo> list = new ArrayList<>();
            for (ManifestInfo.ComponentEntry e : services()) {
                if (enabled(e.info, flags)) {
                    list.add(stripped(new android.content.pm.ServiceInfo(
                            (android.content.pm.ServiceInfo) e.info), flags));
                }
            }
            info.services = list.isEmpty() ? null
                    : list.toArray(new android.content.pm.ServiceInfo[0]);
        }
        if ((flags & PackageManager.GET_PROVIDERS) != 0) {
            ArrayList<android.content.pm.ProviderInfo> list = new ArrayList<>();
            for (ManifestInfo.ComponentEntry e : providers()) {
                if (enabled(e.info, flags)) {
                    list.add(stripped(new android.content.pm.ProviderInfo(
                            (android.content.pm.ProviderInfo) e.info), flags));
                }
            }
            info.providers = list.isEmpty() ? null
                    : list.toArray(new android.content.pm.ProviderInfo[0]);
        }
        if ((flags & PackageManager.GET_RECEIVERS) != 0) {
            ArrayList<android.content.pm.ActivityInfo> list = new ArrayList<>();
            for (ManifestInfo.ComponentEntry e : receivers()) {
                if (enabled(e.info, flags)) {
                    list.add(stripped(new android.content.pm.ActivityInfo(
                            (android.content.pm.ActivityInfo) e.info), flags));
                }
            }
            info.receivers = list.isEmpty() ? null
                    : list.toArray(new android.content.pm.ActivityInfo[0]);
        }
        return info;
    }

    /** Whether a lookup with {@code flags} returns {@code info}. */
    static boolean enabled(android.content.pm.ComponentInfo info, long flags) {
        return info.isEnabled() || (flags & PackageManager.MATCH_DISABLED_COMPONENTS) != 0;
    }

    /** {@code info} as a lookup returns it: without meta-data unless {@code flags} ask. */
    static <T extends android.content.pm.PackageItemInfo> T stripped(T info, long flags) {
        if ((flags & PackageManager.GET_META_DATA) == 0) {
            info.metaData = null;
        }
        return info;
    }
}
