package droiduin.app;

import android.content.pm.ApplicationInfo;
import android.content.res.Resources;
import android.content.res.XmlResourceParser;
import android.util.Log;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;

/**
 * Reads the app's compiled {@code AndroidManifest.xml} (through the resources) into what
 * Android's package manager would report: the {@link ApplicationInfo} (SDK levels, application
 * flags, class, theme, label and icon, plus the install paths), the activities with their
 * intent filters, and the providers, services and receivers ({@link #components}), with the
 * {@code <meta-data>} of the application and each component, the {@code <property>}s
 * ({@link #properties}), and the {@code <uses-feature>}s ({@link #features}).
 */
public final class ManifestInfo {
    private static final String TAG = "ManifestInfo";

    /** {@code android:enableOnBackInvokedCallback}: the application's, then per activity. */
    private static boolean sBackCallbackApp;
    private static java.util.HashMap<String, Boolean> sBackCallbackActivities;

    private ManifestInfo() {}

    /**
     * Whether Back in {@code context}'s window goes only to {@code OnBackInvokedCallback}s
     * (AOSP {@code WindowOnBackInvokedDispatcher.isOnBackInvokedCallbackEnabled}): the
     * activity's {@code android:enableOnBackInvokedCallback} if it sets one, else the
     * application's (default false at API 35). The manifest is read once per process.
     */
    public static synchronized boolean backCallbackEnabled(android.content.Context context) {
        if (sBackCallbackActivities == null) {
            sBackCallbackActivities = new java.util.HashMap<>();
            android.content.res.AssetManager assets = context.getAssets();
            for (Source source : sources(assets)) {
                readBackCallbacks(context.getPackageName(), assets, source);
            }
        }
        while (context instanceof android.content.ContextWrapper w
                && !(context instanceof android.app.Activity)) {
            context = w.getBaseContext();
        }
        if (context instanceof android.app.Activity a) {
            Boolean enabled = sBackCallbackActivities.get(a.getComponentName().getClassName());
            if (enabled != null) {
                return enabled;
            }
        }
        return sBackCallbackApp;
    }

    /** The {@code enableOnBackInvokedCallback}s of {@code source}: a split's activities' only. */
    private static void readBackCallbacks(String pkg, android.content.res.AssetManager assets,
            Source source) {
        try (XmlResourceParser p = source.open(assets)) {
            int type;
            while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (type != XmlPullParser.START_TAG) {
                    continue;
                }
                boolean app = p.getName().equals("application");
                if (!app && !p.getName().equals("activity")) {
                    continue;
                }
                String name = null;
                Boolean enabled = null;
                for (int i = 0; i < p.getAttributeCount(); i++) {
                    switch (p.getAttributeNameResource(i)) {
                        case android.R.attr.name -> name = className(pkg,
                                p.getAttributeValue(i));
                        case android.R.attr.enableOnBackInvokedCallback ->
                                enabled = p.getAttributeBooleanValue(i, false);
                        default -> { }
                    }
                }
                if (enabled != null) {
                    if (app && source.split() == null) {
                        sBackCallbackApp = enabled;
                    } else if (!app && name != null) {
                        sBackCallbackActivities.put(name, enabled);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read the manifest of " + pkg + source.describe() + ": " + e);
        }
    }

    static ApplicationInfo read(Resources res, String packageName, String apkPath,
            File dataDir) {
        ApplicationInfo info = new ApplicationInfo();
        info.packageName = packageName;
        info.processName = packageName;
        info.sourceDir = info.publicSourceDir = apkPath;
        File[] splits = droiduin.res.AppResources.splitApks(apkPath);
        if (splits.length > 0) {
            info.splitNames = new String[splits.length];
            info.splitSourceDirs = new String[splits.length];
            for (int i = 0; i < splits.length; i++) {
                info.splitNames[i] = droiduin.res.AppResources.splitName(splits[i]);
                info.splitSourceDirs[i] = splits[i].getPath();
            }
            info.splitPublicSourceDirs = info.splitSourceDirs;
        }
        info.dataDir = info.deviceProtectedDataDir = dataDir.getPath();
        // Where the install extracted the libraries, as Android lays out an app's code dir
        // (PackageAbiHelperImpl.deriveNativeLibraryPaths): the app dir's lib/, with a dir per
        // instruction set, of which nativeLibraryDir is the primary ABI's.
        info.nativeLibraryRootDir = new File(android.os.Environment.getDataDirectory(),
                "app/" + packageName + "/lib").getPath();
        // Other apps' libraries are the host's ABI's (the launcher's droiduin.host_abi); this
        // process's own app's are arm64-v8a when the arm64 bridge runs all its native code
        // (Build.CPU_ABI).
        info.primaryCpuAbi = System.getProperty("droiduin.host_abi", "x86_64");
        info.nativeLibraryDir = new File(info.nativeLibraryRootDir,
                dalvik.system.VMRuntime.getInstructionSet(info.primaryCpuAbi)).getPath();
        // The launcher sets droiduin.native_lib_dir to this process's own app's.
        String own = System.getProperty("droiduin.native_lib_dir");
        if (own != null && info.nativeLibraryRootDir.equals(new File(own).getParent())) {
            info.nativeLibraryDir = own;
            info.sharedLibraryFiles = sharedLibraryFiles();
            info.primaryCpuAbi = android.os.Build.CPU_ABI;
        }
        info.enabled = true;
        info.uid = android.os.Process.myUid(); // another package's: PackageRecord.app()
        info.flags = ApplicationInfo.FLAG_HAS_CODE | ApplicationInfo.FLAG_ALLOW_BACKUP
                | ApplicationInfo.FLAG_INSTALLED;
        // Preinstalled packages are a phone's priv-apps (crates/prefix/src/preinstalled.rs).
        if (InstalledPackages.preinstalled(packageName)) {
            info.flags |= ApplicationInfo.FLAG_SYSTEM;
            info.privateFlags |= ApplicationInfo.PRIVATE_FLAG_PRIVILEGED;
        }
        info.minSdkVersion = 1;
        info.targetSdkVersion = 0; // set from <uses-sdk>; 0 if absent, as Android reads it
        Boolean cleartext = null;
        try (XmlResourceParser p = res.getAssets().openXmlResourceParser("AndroidManifest.xml")) {
            int type;
            while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (type != XmlPullParser.START_TAG || p.getDepth() > 2) {
                    continue;
                }
                switch (p.getName()) {
                    case "manifest" -> {
                        if (isolatedSplits(p)) {
                            info.privateFlags |=
                                    ApplicationInfo.PRIVATE_FLAG_ISOLATED_SPLIT_LOADING;
                        }
                    }
                    case "uses-sdk" -> usesSdk(p, info);
                    case "application" -> cleartext = application(p, info);
                    default -> { }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read the manifest of " + packageName + ": " + e);
        }
        if (info.targetSdkVersion == 0) {
            info.targetSdkVersion = info.minSdkVersion;
        }
        // usesCleartextTraffic defaults to true below API 28 (AOSP ParsingPackageUtils).
        flag(info, ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC, cleartext != null ? cleartext
                : info.targetSdkVersion < android.os.Build.VERSION_CODES.P);
        return info;
    }

    /** {@code <manifest android:isolatedSplits>}: its splits get class loaders of their own. */
    private static boolean isolatedSplits(XmlResourceParser p) {
        for (int i = 0; i < p.getAttributeCount(); i++) {
            if (p.getAttributeNameResource(i) == android.R.attr.isolatedSplits) {
                return p.getAttributeBooleanValue(i, false);
            }
        }
        return false;
    }

    /**
     * The jars of the shared libraries the running app uses: the launcher puts them on the class
     * path after framework.jar (droiduin run, {@code class_path}). {@code null} for none, as
     * Android. Another package's are not known (left {@code null}).
     */
    private static String[] sharedLibraryFiles() {
        String[] path = System.getProperty("java.class.path", "").split(File.pathSeparator);
        return path.length > 1 ? java.util.Arrays.copyOfRange(path, 1, path.length) : null;
    }

    /**
     * A PackageInfo with the package name, the {@code <manifest>} version attributes and the
     * install times (the APK's modification time: there is no install record).
     */
    static android.content.pm.PackageInfo packageInfo(Resources res, ApplicationInfo app) {
        android.content.pm.PackageInfo info = new android.content.pm.PackageInfo();
        info.packageName = app.packageName;
        info.applicationInfo = app;
        if (app.splitNames != null) {
            info.splitNames = app.splitNames.clone();
            info.splitRevisionCodes = new int[app.splitNames.length];
        }
        info.firstInstallTime = info.lastUpdateTime = new File(app.sourceDir).lastModified();
        long major = 0;
        try (XmlResourceParser p = res.getAssets().openXmlResourceParser("AndroidManifest.xml")) {
            int type;
            while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (type != XmlPullParser.START_TAG) {
                    continue;
                }
                for (int i = 0; i < p.getAttributeCount(); i++) {
                    switch (p.getAttributeNameResource(i)) {
                        case android.R.attr.versionCode ->
                                info.versionCode = p.getAttributeIntValue(i, 0);
                        case android.R.attr.versionCodeMajor ->
                                major = p.getAttributeIntValue(i, 0);
                        case android.R.attr.versionName -> {
                            int ref = p.getAttributeResourceValue(i, 0);
                            info.versionName = ref != 0 ? res.getString(ref)
                                    : p.getAttributeValue(i);
                        }
                        default -> { }
                    }
                }
                break; // only the root <manifest>
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read the version of " + app.packageName + ": " + e);
        }
        info.setLongVersionCode(major << 32 | (info.versionCode & 0xffffffffL));
        return info;
    }

    /** The {@code <application>}'s {@code <meta-data>} ({@code GET_META_DATA}), or null. */
    static android.os.Bundle applicationMetaData(Resources res) {
        ApplicationInfo holder = new ApplicationInfo();
        for (Source source : sources(res.getAssets())) {
            try (XmlResourceParser p = source.open(res.getAssets())) {
                boolean inApplication = false;
                int type;
                while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                    if (type != XmlPullParser.START_TAG) {
                        continue;
                    }
                    if (p.getDepth() == 2) {
                        inApplication = p.getName().equals("application");
                    } else if (p.getDepth() == 3 && inApplication
                            && p.getName().equals("meta-data")) {
                        metaData(p, res, holder);
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "Cannot read the application's meta-data" + source.describe() + ": "
                        + e);
            }
        }
        return holder.metaData;
    }

    /** The {@code <manifest package>}, or null if unreadable. */
    static String packageName(Resources res) {
        try (XmlResourceParser p = res.getAssets().openXmlResourceParser("AndroidManifest.xml")) {
            int type;
            while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (type == XmlPullParser.START_TAG) {
                    return p.getAttributeValue(null, "package");
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read the manifest: " + e);
        }
        return null;
    }

    /** The {@code <uses-feature>}s ({@code PackageInfo.reqFeatures}), or null if none. */
    static android.content.pm.FeatureInfo[] features(Resources res) {
        java.util.ArrayList<android.content.pm.FeatureInfo> out = new java.util.ArrayList<>();
        try (XmlResourceParser p = res.getAssets().openXmlResourceParser("AndroidManifest.xml")) {
            int type;
            while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (type != XmlPullParser.START_TAG || p.getDepth() != 2
                        || !p.getName().equals("uses-feature")) {
                    continue;
                }
                android.content.pm.FeatureInfo f = new android.content.pm.FeatureInfo();
                f.flags = android.content.pm.FeatureInfo.FLAG_REQUIRED;
                for (int i = 0; i < p.getAttributeCount(); i++) {
                    switch (p.getAttributeNameResource(i)) {
                        case android.R.attr.name -> f.name = p.getAttributeValue(i);
                        case android.R.attr.version -> f.version = p.getAttributeIntValue(i, 0);
                        case android.R.attr.glEsVersion ->
                                f.reqGlEsVersion = p.getAttributeIntValue(i, 0);
                        case android.R.attr.required -> {
                            if (!p.getAttributeBooleanValue(i, true)) {
                                f.flags = 0;
                            }
                        }
                        default -> { }
                    }
                }
                out.add(f);
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read the features in the manifest: " + e);
        }
        return out.isEmpty() ? null : out.toArray(new android.content.pm.FeatureInfo[0]);
    }

    private static void usesSdk(XmlResourceParser p, ApplicationInfo info) {
        for (int i = 0; i < p.getAttributeCount(); i++) {
            switch (p.getAttributeNameResource(i)) {
                case android.R.attr.minSdkVersion -> info.minSdkVersion = p.getAttributeIntValue(i, 1);
                case android.R.attr.targetSdkVersion ->
                        info.targetSdkVersion = p.getAttributeIntValue(i, 0);
                default -> { }
            }
        }
    }

    /** Reads {@code <application>}; returns its {@code usesCleartextTraffic}, null if absent. */
    private static Boolean application(XmlResourceParser p, ApplicationInfo info) {
        Boolean cleartext = null;
        for (int i = 0; i < p.getAttributeCount(); i++) {
            switch (p.getAttributeNameResource(i)) {
                case android.R.attr.name -> info.className = className(info.packageName,
                        p.getAttributeValue(i));
                case android.R.attr.appComponentFactory -> info.appComponentFactory =
                        className(info.packageName, p.getAttributeValue(i));
                case android.R.attr.theme -> info.theme = p.getAttributeResourceValue(i, 0);
                case android.R.attr.label -> {
                    info.labelRes = p.getAttributeResourceValue(i, 0);
                    if (info.labelRes == 0) {
                        info.nonLocalizedLabel = p.getAttributeValue(i);
                    }
                }
                case android.R.attr.icon -> info.icon = p.getAttributeResourceValue(i, 0);
                case android.R.attr.supportsRtl -> flag(info, ApplicationInfo.FLAG_SUPPORTS_RTL,
                        p.getAttributeBooleanValue(i, false));
                case android.R.attr.debuggable -> flag(info, ApplicationInfo.FLAG_DEBUGGABLE,
                        p.getAttributeBooleanValue(i, false));
                case android.R.attr.allowBackup -> flag(info, ApplicationInfo.FLAG_ALLOW_BACKUP,
                        p.getAttributeBooleanValue(i, true));
                case android.R.attr.largeHeap -> flag(info, ApplicationInfo.FLAG_LARGE_HEAP,
                        p.getAttributeBooleanValue(i, false));
                case android.R.attr.hasCode -> flag(info, ApplicationInfo.FLAG_HAS_CODE,
                        p.getAttributeBooleanValue(i, true));
                case android.R.attr.localeConfig ->
                        info.localeConfigRes = p.getAttributeResourceValue(i, 0);
                case android.R.attr.networkSecurityConfig ->
                        info.networkSecurityConfigRes = p.getAttributeResourceValue(i, 0);
                case android.R.attr.usesCleartextTraffic ->
                        cleartext = p.getAttributeBooleanValue(i, true);
                // AOSP ParsingPackageUtils: category only from appCategory; isGame is the
                // deprecated flag (PackageInfoUtils), not a category.
                case android.R.attr.appCategory -> info.category =
                        p.getAttributeIntValue(i, ApplicationInfo.CATEGORY_UNDEFINED);
                case android.R.attr.isGame -> flag(info, ApplicationInfo.FLAG_IS_GAME,
                        p.getAttributeBooleanValue(i, false));
                default -> { }
            }
        }
        return cleartext;
    }

    /** A {@code <provider>}, {@code <service>} or {@code <receiver>} and its intent filters. */
    static final class ComponentEntry {
        /** A ProviderInfo, ServiceInfo, or an ActivityInfo for a receiver (as on Android). */
        final android.content.pm.ComponentInfo info;
        final android.content.IntentFilter[] filters;

        ComponentEntry(android.content.pm.ComponentInfo info,
                android.content.IntentFilter[] filters) {
            this.info = info;
            this.filters = filters;
        }
    }

    /**
     * The manifest's {@code tag} components ({@code provider}, {@code service} or
     * {@code receiver}) in declaration order. {@code exported} defaults as on Android from
     * API 17: false for providers, else whether the component has intent filters.
     */
    static java.util.List<ComponentEntry> components(Resources res, ApplicationInfo app,
            String tag) {
        return parse(res, app, tag, null);
    }

    /**
     * The {@code tag} components; for {@code activity} also the aliases, flagged in
     * {@code aliases} (one entry per component).
     */
    private static java.util.List<ComponentEntry> parse(Resources res, ApplicationInfo app,
            String tag, java.util.List<Boolean> aliases) {
        java.util.ArrayList<ComponentEntry> out = new java.util.ArrayList<>();
        // The application's window shape attributes, the default of its activities.
        android.content.pm.ActivityInfo appShape = new android.content.pm.ActivityInfo();
        appShape.resizeable = app.targetSdkVersion >= 24;
        // The application's <meta-data>, for android.max_aspect.
        ApplicationInfo appMeta = new ApplicationInfo();
        for (Source source : sources(res.getAssets())) {
            parse(res, app, tag, aliases, source, out, appShape, appMeta);
        }
        if (aliases != null) {
            for (ComponentEntry e : out) {
                aspectRatios((android.content.pm.ActivityInfo) e.info, appShape,
                        appMeta.metaData, app.targetSdkVersion);
            }
        }
        return out;
    }

    /**
     * Adds {@code source}'s {@code tag} components to {@code out}; the base's manifest also
     * fills {@code appShape} and {@code appMeta} (a split's {@code <application>} has no say in
     * the package's attributes). A split's components name it ({@code splitName}), as AOSP's
     * parser gives them their split's name.
     */
    private static void parse(Resources res, ApplicationInfo app, String tag,
            java.util.List<Boolean> aliases, Source source,
            java.util.List<ComponentEntry> out, android.content.pm.ActivityInfo appShape,
            ApplicationInfo appMeta) {
        boolean base = source.split() == null;
        try (XmlResourceParser p = source.open(res.getAssets())) {
            android.content.pm.ComponentInfo info = null;
            Boolean exported = null;
            java.util.ArrayList<android.content.IntentFilter> filters = new java.util.ArrayList<>();
            android.content.IntentFilter filter = null;
            // Components are children of <application>; <queries> holds same-named elements
            // that only declare visibility.
            boolean inApplication = false;
            int type;
            while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                int depth = p.getDepth();
                if (depth == 2 && type == XmlPullParser.START_TAG) {
                    inApplication = p.getName().equals("application");
                    if (inApplication && aliases != null && base) {
                        for (int i = 0; i < p.getAttributeCount(); i++) {
                            shapeAttribute(p, i, appShape);
                        }
                    }
                } else if (depth == 2 && type == XmlPullParser.END_TAG) {
                    inApplication = false;
                } else if (depth == 3 && type == XmlPullParser.START_TAG && inApplication
                        && aliases != null && base && p.getName().equals("meta-data")) {
                    metaData(p, res, appMeta);
                }
                if (type == XmlPullParser.END_TAG) {
                    if (depth == 3 && info != null) {
                        info.exported = exported != null ? exported
                                : !tag.equals("provider") && !filters.isEmpty();
                        out.add(new ComponentEntry(info,
                                filters.toArray(new android.content.IntentFilter[0])));
                        info = null;
                    }
                    continue;
                }
                if (type != XmlPullParser.START_TAG) {
                    continue;
                }
                String name = p.getName();
                boolean alias = tag.equals("activity") && name.equals("activity-alias");
                if (depth == 3 && inApplication && (name.equals(tag) || alias)) {
                    info = switch (tag) {
                        case "provider" -> new android.content.pm.ProviderInfo();
                        case "service" -> new android.content.pm.ServiceInfo();
                        default -> new android.content.pm.ActivityInfo();
                    };
                    info.applicationInfo = app;
                    info.packageName = app.packageName;
                    info.processName = app.processName;
                    info.splitName = source.split();
                    if (aliases != null) {
                        aliases.add(alias);
                        android.content.pm.ActivityInfo a = (android.content.pm.ActivityInfo) info;
                        a.taskAffinity = app.packageName;
                        a.maxAspectRatio = ASPECT_RATIO_NOT_SET;
                        a.minAspectRatio = ASPECT_RATIO_NOT_SET;
                        a.resizeable = appShape.resizeable;
                    }
                    exported = null;
                    filters.clear();
                    filter = null;
                    for (int i = 0; i < p.getAttributeCount(); i++) {
                        if (p.getAttributeNameResource(i) == android.R.attr.exported) {
                            exported = p.getAttributeBooleanValue(i, false);
                        } else if (aliases != null) {
                            activityAttribute(p, i, (android.content.pm.ActivityInfo) info);
                        } else {
                            componentAttribute(p, res, i, info);
                        }
                    }
                } else if (info != null && depth == 4 && name.equals("meta-data")) {
                    metaData(p, res, info);
                } else if (info != null && depth == 4 && name.equals("intent-filter")) {
                    filter = new android.content.IntentFilter();
                    for (int i = 0; i < p.getAttributeCount(); i++) {
                        if (p.getAttributeNameResource(i) == android.R.attr.priority) {
                            filter.setPriority(p.getAttributeIntValue(i, 0));
                        }
                    }
                    filters.add(filter);
                } else if (info != null && depth == 5 && filter != null) {
                    filterElement(p, res, name, filter);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read the <" + tag + "> elements of " + app.packageName
                    + source.describe() + ": " + e);
        }
    }

    /** One of the app's manifests: the base APK's ({@code split} null) or a split's. */
    record Source(int cookie, String split) {
        XmlResourceParser open(android.content.res.AssetManager assets)
                throws java.io.IOException {
            return assets.openXmlResourceParser(cookie, "AndroidManifest.xml");
        }

        /** Where the manifest is, for messages: nothing for the base's. */
        String describe() {
            return split == null ? "" : " (split " + split + ")";
        }
    }

    /**
     * The manifests of the app {@code assets} holds: its base APK's (the APK after framework-res)
     * and its installed splits' ({@link droiduin.res.AppResources#load}), whose
     * {@code <application>} children join the package's, as AOSP
     * {@code ParsingPackageUtils.parseSplitApplication} merges them: a feature split's
     * activities, services, receivers, providers, meta-data and properties (Chromium declares
     * its launcher activity in its {@code chrome} split). The rest of a split's manifest is not
     * the package's.
     */
    static java.util.List<Source> sources(android.content.res.AssetManager assets) {
        String[] paths = assets.getApkPaths();
        java.util.ArrayList<Source> out = new java.util.ArrayList<>();
        out.add(new Source(Math.min(2, paths.length), null));
        for (int i = 2; i < paths.length; i++) {
            File apk = new File(paths[i]);
            if (apk.getName().startsWith("split_")) {
                out.add(new Source(i + 1, droiduin.res.AppResources.splitName(apk)));
            }
        }
        return out;
    }

    /** An attribute of a provider, service or receiver (exported is handled by the caller). */
    private static void componentAttribute(XmlResourceParser p, Resources res, int i,
            android.content.pm.ComponentInfo info) {
        int attr = p.getAttributeNameResource(i);
        switch (attr) {
            case android.R.attr.name -> info.name = className(info.packageName,
                    p.getAttributeValue(i));
            case android.R.attr.enabled -> info.enabled = p.getAttributeBooleanValue(i, true);
            case android.R.attr.directBootAware ->
                    info.directBootAware = p.getAttributeBooleanValue(i, false);
            case android.R.attr.process -> {
                String process = p.getAttributeValue(i);
                if (process != null) {
                    info.processName = process.startsWith(":") ? info.packageName + process
                            : process;
                }
            }
            case android.R.attr.label -> {
                info.labelRes = p.getAttributeResourceValue(i, 0);
                if (info.labelRes == 0) {
                    info.nonLocalizedLabel = p.getAttributeValue(i);
                }
            }
            case android.R.attr.icon -> info.icon = p.getAttributeResourceValue(i, 0);
            default -> {
                if (info instanceof android.content.pm.ProviderInfo provider) {
                    providerAttribute(p, res, i, attr, provider);
                } else if (info instanceof android.content.pm.ServiceInfo service) {
                    serviceAttribute(p, i, attr, service);
                } else if (attr == android.R.attr.permission) {
                    ((android.content.pm.ActivityInfo) info).permission = p.getAttributeValue(i);
                }
            }
        }
    }

    private static void providerAttribute(XmlResourceParser p, Resources res, int i, int attr,
            android.content.pm.ProviderInfo info) {
        switch (attr) {
            // A string resource too, as AOSP's getNonConfigurationString reads it.
            case android.R.attr.authorities -> {
                int ref = p.getAttributeResourceValue(i, 0);
                info.authority = ref != 0 ? res.getString(ref) : p.getAttributeValue(i);
            }
            case android.R.attr.grantUriPermissions ->
                    info.grantUriPermissions = p.getAttributeBooleanValue(i, false);
            case android.R.attr.initOrder -> info.initOrder = p.getAttributeIntValue(i, 0);
            case android.R.attr.multiprocess ->
                    info.multiprocess = p.getAttributeBooleanValue(i, false);
            case android.R.attr.syncable -> info.isSyncable = p.getAttributeBooleanValue(i, false);
            case android.R.attr.permission ->
                    info.readPermission = info.writePermission = p.getAttributeValue(i);
            case android.R.attr.readPermission -> info.readPermission = p.getAttributeValue(i);
            case android.R.attr.writePermission -> info.writePermission = p.getAttributeValue(i);
            default -> { }
        }
    }

    private static void serviceAttribute(XmlResourceParser p, int i, int attr,
            android.content.pm.ServiceInfo info) {
        switch (attr) {
            case android.R.attr.permission -> info.permission = p.getAttributeValue(i);
            case android.R.attr.foregroundServiceType ->
                    info.mForegroundServiceType = p.getAttributeIntValue(i, 0);
            case android.R.attr.stopWithTask -> {
                if (p.getAttributeBooleanValue(i, false)) {
                    info.flags |= android.content.pm.ServiceInfo.FLAG_STOP_WITH_TASK;
                }
            }
            case android.R.attr.isolatedProcess -> {
                if (p.getAttributeBooleanValue(i, false)) {
                    info.flags |= android.content.pm.ServiceInfo.FLAG_ISOLATED_PROCESS;
                }
            }
            default -> { }
        }
    }

    /**
     * A {@code <meta-data>} into {@code info.metaData}, typed as AOSP
     * ParsingPackageUtils.parseMetaData does: {@code android:resource} is the resource id;
     * {@code android:value} is a boolean, int, float or string (a reference resolved).
     */
    private static void metaData(XmlResourceParser p, Resources res,
            android.content.pm.PackageItemInfo info) {
        String name = null;
        int valueIndex = -1;
        int resource = 0;
        for (int i = 0; i < p.getAttributeCount(); i++) {
            switch (p.getAttributeNameResource(i)) {
                case android.R.attr.name -> name = p.getAttributeValue(i);
                case android.R.attr.value -> valueIndex = i;
                case android.R.attr.resource -> resource = p.getAttributeResourceValue(i, 0);
                default -> { }
            }
        }
        if (name == null) {
            return;
        }
        if (info.metaData == null) {
            info.metaData = new android.os.Bundle();
        }
        android.os.Bundle data = info.metaData;
        if (resource != 0) {
            data.putInt(name, resource);
            return;
        }
        if (valueIndex < 0) {
            return;
        }
        int ref = p.getAttributeResourceValue(valueIndex, 0);
        if (ref != 0) {
            android.util.TypedValue v = new android.util.TypedValue();
            try {
                res.getValue(ref, v, true);
            } catch (RuntimeException e) {
                Log.w(TAG, "Cannot resolve meta-data " + name + ": " + e);
                return;
            }
            if (v.type == android.util.TypedValue.TYPE_INT_BOOLEAN) {
                data.putBoolean(name, v.data != 0);
            } else if (v.type >= android.util.TypedValue.TYPE_FIRST_INT
                    && v.type <= android.util.TypedValue.TYPE_LAST_INT) {
                data.putInt(name, v.data);
            } else if (v.type == android.util.TypedValue.TYPE_FLOAT) {
                data.putFloat(name, v.getFloat());
            } else {
                CharSequence s = v.coerceToString();
                data.putString(name, s != null ? s.toString() : null);
            }
            return;
        }
        // The parser hides the value's type: an int-typed value reads the same with any
        // default, and a boolean coerces to "true"/"false" (a string literal reads as no int).
        int a = p.getAttributeIntValue(valueIndex, 0);
        int b = p.getAttributeIntValue(valueIndex, 1);
        String text = p.getAttributeValue(valueIndex);
        if (a == b) {
            if ("true".equals(text) || "false".equals(text)) {
                data.putBoolean(name, a != 0);
            } else {
                data.putInt(name, a);
            }
            return;
        }
        try {
            data.putFloat(name, p.getAttributeFloatValue(valueIndex, 0f));
        } catch (RuntimeException notFloat) {
            data.putString(name, text);
        }
    }

    /** A {@code <property>} and the element it belongs to (application, activity, ...). */
    record PropertyEntry(String tag, android.content.pm.PackageManager.Property property) {}

    /**
     * The {@code <property>}s of the application and its components (AOSP
     * {@code PackageManager.getProperty}): typed as {@code <meta-data>} values are, or a
     * resource id for {@code android:resource}.
     */
    static java.util.List<PropertyEntry> properties(Resources res, String pkg) {
        java.util.ArrayList<PropertyEntry> out = new java.util.ArrayList<>();
        for (Source source : sources(res.getAssets())) {
            properties(res, pkg, source, out);
        }
        return out;
    }

    private static void properties(Resources res, String pkg, Source source,
            java.util.List<PropertyEntry> out) {
        try (XmlResourceParser p = source.open(res.getAssets())) {
            boolean inApplication = false;
            String tag = null;
            String cls = null;
            int type;
            while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (type != XmlPullParser.START_TAG) {
                    continue;
                }
                int depth = p.getDepth();
                String name = p.getName();
                if (depth == 2) {
                    inApplication = name.equals("application");
                } else if (depth == 3 && inApplication) {
                    tag = name;
                    cls = null;
                    for (int i = 0; i < p.getAttributeCount(); i++) {
                        if (p.getAttributeNameResource(i) == android.R.attr.name) {
                            cls = className(pkg, p.getAttributeValue(i));
                        }
                    }
                    if (name.equals("property")) {
                        property(p, res, pkg, "application", null, out);
                    }
                } else if (depth == 4 && inApplication && name.equals("property")
                        && cls != null) {
                    property(p, res, pkg, tag, cls, out);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read the <property> elements of " + pkg + source.describe()
                    + ": " + e);
        }
    }

    private static void property(XmlResourceParser p, Resources res, String pkg, String tag,
            String cls, java.util.List<PropertyEntry> out) {
        int resource = 0;
        for (int i = 0; i < p.getAttributeCount(); i++) {
            if (p.getAttributeNameResource(i) == android.R.attr.resource) {
                resource = p.getAttributeResourceValue(i, 0);
            }
        }
        // The value is typed as a <meta-data> one is.
        ApplicationInfo holder = new ApplicationInfo();
        metaData(p, res, holder);
        if (holder.metaData == null || holder.metaData.isEmpty()) {
            return;
        }
        String name = holder.metaData.keySet().iterator().next();
        Object v = holder.metaData.get(name);
        android.content.pm.PackageManager.Property prop;
        if (resource != 0) {
            prop = new android.content.pm.PackageManager.Property(name, resource, true, pkg, cls);
        } else if (v instanceof Boolean b) {
            prop = new android.content.pm.PackageManager.Property(name, b, pkg, cls);
        } else if (v instanceof Integer n) {
            prop = new android.content.pm.PackageManager.Property(name, n, false, pkg, cls);
        } else if (v instanceof Float f) {
            prop = new android.content.pm.PackageManager.Property(name, f, pkg, cls);
        } else {
            prop = new android.content.pm.PackageManager.Property(name, (String) v, pkg, cls);
        }
        out.add(new PropertyEntry(tag, prop));
    }

    /** An {@code <activity>} or {@code <activity-alias>} and its intent filters. */
    static final class ActivityEntry {
        final android.content.pm.ActivityInfo info;
        final android.content.IntentFilter[] filters;

        ActivityEntry(android.content.pm.ActivityInfo info,
                android.content.IntentFilter[] filters) {
            this.info = info;
            this.filters = filters;
        }
    }

    /**
     * The manifest's activities and activity aliases in declaration order. An alias's info is
     * its target's, with the alias's name, label, icon, {@code enabled} and {@code exported}
     * (AOSP ParsedActivityUtils.parseActivityAlias).
     */
    static java.util.List<ActivityEntry> activities(Resources res, ApplicationInfo app) {
        java.util.ArrayList<Boolean> aliases = new java.util.ArrayList<>();
        java.util.ArrayList<ActivityEntry> out = new java.util.ArrayList<>();
        for (ComponentEntry e : parse(res, app, "activity", aliases)) {
            out.add(new ActivityEntry((android.content.pm.ActivityInfo) e.info, e.filters));
        }
        for (int i = 0; i < out.size(); i++) {
            if (aliases.get(i)) {
                out.set(i, alias(out.get(i), out));
            }
        }
        return out;
    }

    private static void activityAttribute(XmlResourceParser p, int i,
            android.content.pm.ActivityInfo info) {
        String pkg = info.packageName;
        switch (p.getAttributeNameResource(i)) {
            case android.R.attr.name -> info.name = className(pkg, p.getAttributeValue(i));
            case android.R.attr.permission -> info.permission = p.getAttributeValue(i);
            case android.R.attr.targetActivity ->
                    info.targetActivity = className(pkg, p.getAttributeValue(i));
            case android.R.attr.theme -> info.theme = p.getAttributeResourceValue(i, 0);
            case android.R.attr.label -> {
                info.labelRes = p.getAttributeResourceValue(i, 0);
                if (info.labelRes == 0) {
                    info.nonLocalizedLabel = p.getAttributeValue(i);
                }
            }
            case android.R.attr.icon -> info.icon = p.getAttributeResourceValue(i, 0);
            case android.R.attr.enabled -> info.enabled = p.getAttributeBooleanValue(i, true);
            case android.R.attr.launchMode -> info.launchMode = p.getAttributeIntValue(i, 0);
            case android.R.attr.screenOrientation ->
                    info.screenOrientation = p.getAttributeIntValue(i, -1);
            case android.R.attr.configChanges -> info.configChanges = p.getAttributeIntValue(i, 0);
            case android.R.attr.windowSoftInputMode ->
                    info.softInputMode = p.getAttributeIntValue(i, 0);
            case android.R.attr.noHistory -> {
                if (p.getAttributeBooleanValue(i, false)) {
                    info.flags |= android.content.pm.ActivityInfo.FLAG_NO_HISTORY;
                }
            }
            case android.R.attr.taskAffinity -> info.taskAffinity = p.getAttributeValue(i);
            case android.R.attr.process -> {
                String process = p.getAttributeValue(i);
                if (process != null) {
                    info.processName = process.startsWith(":") ? pkg + process : process;
                }
            }
            case android.R.attr.parentActivityName ->
                    info.parentActivityName = className(pkg, p.getAttributeValue(i));
            default -> shapeAttribute(p, i, info);
        }
    }

    /** An activity's aspect ratio not given by its own attribute (AOSP ParsingUtils.NOT_SET). */
    private static final float ASPECT_RATIO_NOT_SET = -1f;

    /** Android's max aspect ratio for apps targeting below API 26 (16.7:9, the old CDD limit). */
    private static final float DEFAULT_PRE_O_MAX_ASPECT_RATIO = 1.86f;

    /** The meta-data that sets a max aspect ratio for an app or activity. */
    private static final String METADATA_MAX_ASPECT_RATIO = "android.max_aspect";

    /**
     * {@code resizeableActivity}, {@code maxAspectRatio} or {@code minAspectRatio} of an
     * {@code <activity>} or the {@code <application>}; other attributes are ignored. A ratio
     * that isn't a float leaves the field as it is (AOSP checks {@code TYPE_FLOAT}).
     */
    private static void shapeAttribute(XmlResourceParser p, int i,
            android.content.pm.ActivityInfo info) {
        switch (p.getAttributeNameResource(i)) {
            case android.R.attr.resizeableActivity ->
                    info.resizeable = p.getAttributeBooleanValue(i, true);
            case android.R.attr.maxAspectRatio ->
                    info.maxAspectRatio = floatValue(p, i, info.maxAspectRatio);
            case android.R.attr.minAspectRatio ->
                    info.minAspectRatio = floatValue(p, i, info.minAspectRatio);
            default -> { }
        }
    }

    /** A float attribute; {@code fallback} when it is a reference or another type. */
    private static float floatValue(XmlResourceParser p, int i, float fallback) {
        try {
            return p.getAttributeFloatValue(i, fallback);
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    /**
     * Resolves an activity's aspect ratio limits once the whole {@code <application>} is read,
     * as AOSP does (ParsedActivityUtils, ParsedActivityImpl.setMax/MinAspectRatio,
     * ParsingPackageUtils.setMax/MinAspectRatio). A resizeable activity (explicitly, or by
     * default from target SDK 24) has none: it can be put in any aspect ratio. Otherwise its own
     * attribute wins; else for the max its {@code android.max_aspect} meta-data, the
     * application's attribute, the application's meta-data, then 1.86 below target SDK 26; for
     * the min the application's attribute. Values below 1 (other than 0) are ignored.
     */
    private static void aspectRatios(android.content.pm.ActivityInfo a,
            android.content.pm.ActivityInfo appShape, android.os.Bundle appMeta, int targetSdk) {
        if (a.resizeable) {
            a.maxAspectRatio = 0f;
            a.minAspectRatio = 0f;
            return;
        }
        if (!validAspectRatio(a.maxAspectRatio)) {
            float max = targetSdk < 26 ? DEFAULT_PRE_O_MAX_ASPECT_RATIO : 0f;
            if (appShape.maxAspectRatio != 0f) {
                max = appShape.maxAspectRatio;
            } else if (appMeta != null && appMeta.containsKey(METADATA_MAX_ASPECT_RATIO)) {
                max = appMeta.getFloat(METADATA_MAX_ASPECT_RATIO, max);
            }
            if (a.metaData != null) {
                max = a.metaData.getFloat(METADATA_MAX_ASPECT_RATIO, max);
            }
            a.maxAspectRatio = validAspectRatio(max) ? max : 0f;
        }
        if (!validAspectRatio(a.minAspectRatio)) {
            float min = appShape.minAspectRatio;
            a.minAspectRatio = validAspectRatio(min) ? min : 0f;
        }
    }

    /** Whether Android keeps {@code ratio} as an aspect ratio limit: 0 (none) or at least 1. */
    private static boolean validAspectRatio(float ratio) {
        return ratio == 0f || ratio >= 1f;
    }

    /**
     * An {@code <action>}, {@code <category>} or {@code <data>} of an intent filter. A
     * {@code <data>} attribute may be a string resource ({@code mimeType="@string/..."}),
     * which Android's parser resolves ({@code getNonConfigurationString}).
     */
    private static void filterElement(XmlResourceParser p, Resources res, String tag,
            android.content.IntentFilter filter) {
        String host = null;
        String port = null;
        for (int i = 0; i < p.getAttributeCount(); i++) {
            String value = p.getAttributeValue(i);
            if (value == null) {
                continue;
            }
            int attr = p.getAttributeNameResource(i);
            if (attr == android.R.attr.name) {
                if (tag.equals("action")) {
                    filter.addAction(value);
                } else if (tag.equals("category")) {
                    filter.addCategory(value);
                }
                continue;
            }
            if (!tag.equals("data")) {
                continue;
            }
            int ref = p.getAttributeResourceValue(i, 0);
            if (ref != 0) {
                try {
                    value = res.getString(ref);
                } catch (Resources.NotFoundException e) {
                    Log.w(TAG, "Cannot resolve " + value + " in an intent filter");
                    continue;
                }
            }
            switch (attr) {
                case android.R.attr.scheme -> filter.addDataScheme(value);
                case android.R.attr.host -> host = value;
                case android.R.attr.port -> port = value;
                case android.R.attr.path ->
                        filter.addDataPath(value, android.os.PatternMatcher.PATTERN_LITERAL);
                case android.R.attr.pathPrefix ->
                        filter.addDataPath(value, android.os.PatternMatcher.PATTERN_PREFIX);
                case android.R.attr.pathPattern ->
                        filter.addDataPath(value, android.os.PatternMatcher.PATTERN_SIMPLE_GLOB);
                case android.R.attr.pathAdvancedPattern ->
                        filter.addDataPath(value, android.os.PatternMatcher.PATTERN_ADVANCED_GLOB);
                case android.R.attr.pathSuffix ->
                        filter.addDataPath(value, android.os.PatternMatcher.PATTERN_SUFFIX);
                case android.R.attr.ssp -> filter.addDataSchemeSpecificPart(value,
                        android.os.PatternMatcher.PATTERN_LITERAL);
                case android.R.attr.sspPrefix -> filter.addDataSchemeSpecificPart(value,
                        android.os.PatternMatcher.PATTERN_PREFIX);
                case android.R.attr.sspPattern -> filter.addDataSchemeSpecificPart(value,
                        android.os.PatternMatcher.PATTERN_SIMPLE_GLOB);
                case android.R.attr.sspAdvancedPattern -> filter.addDataSchemeSpecificPart(value,
                        android.os.PatternMatcher.PATTERN_ADVANCED_GLOB);
                case android.R.attr.sspSuffix -> filter.addDataSchemeSpecificPart(value,
                        android.os.PatternMatcher.PATTERN_SUFFIX);
                case android.R.attr.mimeType -> {
                    try {
                        filter.addDataType(value);
                    } catch (android.content.IntentFilter.MalformedMimeTypeException e) {
                        Log.w(TAG, "Bad mimeType in an intent filter: " + value);
                    }
                }
                default -> { }
            }
        }
        if (host != null) {
            filter.addDataAuthority(host, port);
        }
    }

    /** {@code alias} with its target's info underneath, as AOSP parses an activity alias. */
    private static ActivityEntry alias(ActivityEntry alias, java.util.List<ActivityEntry> all) {
        android.content.pm.ActivityInfo a = alias.info;
        for (ActivityEntry target : all) {
            if (target.info.name != null && target.info.name.equals(a.targetActivity)
                    && target.info.targetActivity == null) {
                android.content.pm.ActivityInfo merged =
                        new android.content.pm.ActivityInfo(target.info);
                merged.name = a.name;
                merged.targetActivity = target.info.name;
                merged.enabled = a.enabled;
                merged.exported = a.exported;
                if (a.labelRes != 0 || a.nonLocalizedLabel != null) {
                    merged.labelRes = a.labelRes;
                    merged.nonLocalizedLabel = a.nonLocalizedLabel;
                }
                if (a.icon != 0) {
                    merged.icon = a.icon;
                }
                if (a.parentActivityName != null) {
                    merged.parentActivityName = a.parentActivityName;
                }
                return new ActivityEntry(merged, alias.filters);
            }
        }
        Log.w(TAG, "Activity alias " + a.name + " names no activity " + a.targetActivity);
        a.enabled = false;
        return alias;
    }

    private static void flag(ApplicationInfo info, int flag, boolean on) {
        info.flags = on ? info.flags | flag : info.flags & ~flag;
    }

    /** A manifest class name: ".Foo" and "Foo" are relative to the package. */
    static String className(String pkg, String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        if (name.charAt(0) == '.') {
            return pkg + name;
        }
        return name.indexOf('.') < 0 ? pkg + '.' + name : name;
    }

    /**
     * The permissions the manifest requests ({@code <uses-permission>} and its
     * {@code -sdk-23}/{@code -sdk-m} forms), whatever their {@code maxSdkVersion}.
     */
    static java.util.Set<String> requestedPermissions(Resources res) {
        java.util.HashSet<String> out = new java.util.HashSet<>();
        try (XmlResourceParser p = res.getAssets().openXmlResourceParser("AndroidManifest.xml")) {
            int type;
            while ((type = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (type != XmlPullParser.START_TAG || p.getDepth() != 2) {
                    continue;
                }
                switch (p.getName()) {
                    case "uses-permission", "uses-permission-sdk-23", "uses-permission-sdk-m" -> {
                        for (int i = 0; i < p.getAttributeCount(); i++) {
                            if (p.getAttributeNameResource(i) == android.R.attr.name) {
                                out.add(p.getAttributeValue(i));
                            }
                        }
                    }
                    default -> { }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read the permissions in the manifest: " + e);
        }
        return out;
    }
}
