package droiduin.app;

/**
 * The app's {@link android.content.pm.PackageManager}. It knows the app's own package and
 * components from its manifest: {@link #getPackageInfo}, the {@code get*Info} lookups, and
 * the intent queries for activities (plus the intents the host handles, see
 * {@link HostIntents}), services and receivers, and providers by authority. Component
 * enabled states set at runtime last until the process exits. Droiduin keeps no package
 * database, so lookups of anything else by name answer {@link NameNotFoundException}, which
 * apps (AppCompat's manifest checks, for one) treat as "not declared". The app holds the
 * permissions its manifest requests that its runtime permissions grant ({@link Permissions})
 * and no other ({@link #checkPermission}). Its signer
 * certificates come from the install ({@link PackageSigners}). Other queries
 * throw {@link droiduin.NotImplemented}.
 */
final class ApplicationPackageManager extends android.content.pm.PackageManager {
    private static final java.util.Comparator<android.content.pm.ResolveInfo> BEST_FIRST =
            new java.util.Comparator<android.content.pm.ResolveInfo>() {
                @Override
                public int compare(android.content.pm.ResolveInfo a,
                        android.content.pm.ResolveInfo b) {
                    return a.priority != b.priority ? Integer.compare(b.priority, a.priority)
                            : Integer.compare(b.match, a.match);
                }
            };
    private final ContextImpl.SharedResources mResources;
    private final String mPackageName;
    private final java.io.File mDataDir;

    private java.util.List<ManifestInfo.ComponentEntry> mProviders;
    private PackageSigners mSigners;
    private java.util.List<ManifestInfo.ComponentEntry> mServices;
    private java.util.List<ManifestInfo.ComponentEntry> mReceivers;
    /** {@code setComponentEnabledSetting} states by class name. */
    private final java.util.HashMap<String, Integer> mEnabledSettings = new java.util.HashMap<>();
    /** The manifest's {@code enabled} of components whose state was set, by class name. */
    private final java.util.HashMap<String, Boolean> mManifestEnabled = new java.util.HashMap<>();

    ApplicationPackageManager(ContextImpl.SharedResources resources, String packageName,
            java.io.File dataDir) {
        mResources = resources;
        mPackageName = packageName;
        mDataDir = dataDir;
    }

    private android.content.pm.ApplicationInfo app() {
        return mResources.applicationInfo(mPackageName, mDataDir);
    }

    /** The manifest's providers, read on first use. */
    synchronized java.util.List<ManifestInfo.ComponentEntry> providers() {
        if (mProviders == null) {
            mProviders = ManifestInfo.components(mResources.get(), app(), "provider");
        }
        return mProviders;
    }

    /** The manifest's services, read on first use. */
    synchronized java.util.List<ManifestInfo.ComponentEntry> services() {
        if (mServices == null) {
            mServices = ManifestInfo.components(mResources.get(), app(), "service");
        }
        return mServices;
    }

    /** The manifest's receivers, read on first use. */
    synchronized java.util.List<ManifestInfo.ComponentEntry> receivers() {
        if (mReceivers == null) {
            mReceivers = ManifestInfo.components(mResources.get(), app(), "receiver");
        }
        return mReceivers;
    }

    /** The entry of {@code list} that {@code component} names, or null. */
    private ManifestInfo.ComponentEntry find(java.util.List<ManifestInfo.ComponentEntry> list,
            android.content.ComponentName component) {
        if (component == null || !mPackageName.equals(component.getPackageName())) {
            return null;
        }
        for (ManifestInfo.ComponentEntry e : list) {
            if (component.getClassName().equals(e.info.name)) {
                return e;
            }
        }
        return null;
    }

    /** The app's service {@code component} names, or null. */
    android.content.pm.ServiceInfo service(android.content.ComponentName component) {
        ManifestInfo.ComponentEntry e = find(services(), component);
        return e != null ? (android.content.pm.ServiceInfo) e.info : null;
    }

    /**
     * The app's enabled components of {@code list} (services or receivers) that
     * {@code intent} resolves to, best first: as {@link #queryOwn} for activities, without
     * the default-category rule.
     */
    java.util.List<android.content.pm.ResolveInfo> queryComponents(
            java.util.List<ManifestInfo.ComponentEntry> list, android.content.Intent intent) {
        java.util.ArrayList<android.content.pm.ResolveInfo> out = new java.util.ArrayList<>();
        android.content.ComponentName component = intent.getComponent();
        if (component != null) {
            ManifestInfo.ComponentEntry e = find(list, component);
            if (e != null && e.info.isEnabled()) {
                out.add(resolveInfo(e.info, new android.content.pm.ResolveInfo()));
            }
            return out;
        }
        if (intent.getPackage() != null && !mPackageName.equals(intent.getPackage())) {
            return out;
        }
        for (ManifestInfo.ComponentEntry e : list) {
            if (e.info.isEnabled()) {
                android.content.pm.ResolveInfo best = bestMatch(e.filters, intent, false);
                if (best != null) {
                    out.add(resolveInfo(e.info, best));
                }
            }
        }
        out.sort(BEST_FIRST);
        return out;
    }

    private static android.content.pm.ResolveInfo resolveInfo(
            android.content.pm.ComponentInfo info, android.content.pm.ResolveInfo ri) {
        if (info instanceof android.content.pm.ServiceInfo service) {
            ri.serviceInfo = service;
        } else if (info instanceof android.content.pm.ProviderInfo provider) {
            ri.providerInfo = provider;
        } else {
            ri.activityInfo = (android.content.pm.ActivityInfo) info;
        }
        return ri;
    }

    /**
     * The best of {@code filters} for {@code intent} (AOSP resolve order: priority, then
     * match quality) as a ResolveInfo without its component, or null if none matches. With
     * {@code defaultOnly}, only filters with {@code CATEGORY_DEFAULT} count.
     */
    private static android.content.pm.ResolveInfo bestMatch(android.content.IntentFilter[] filters,
            android.content.Intent intent, boolean defaultOnly) {
        android.content.pm.ResolveInfo best = null;
        for (android.content.IntentFilter f : filters) {
            boolean isDefault = f.hasCategory(android.content.Intent.CATEGORY_DEFAULT);
            if (defaultOnly && !isDefault) {
                continue;
            }
            int match = f.match(intent.getAction(), intent.getType(), intent.getScheme(),
                    intent.getData(), intent.getCategories(), "PackageManager");
            if (match >= 0 && (best == null || f.getPriority() > best.priority
                    || f.getPriority() == best.priority && match > best.match)) {
                best = new android.content.pm.ResolveInfo();
                best.filter = f;
                best.priority = f.getPriority();
                best.match = match;
                best.isDefault = isDefault;
            }
        }
        return best;
    }

    /** The provider of {@code authority} (one of its {@code ;}-separated authorities), or null. */
    private android.content.pm.ProviderInfo provider(String authority) {
        for (ManifestInfo.ComponentEntry e : providers()) {
            android.content.pm.ProviderInfo info = (android.content.pm.ProviderInfo) e.info;
            if (info.authority != null
                    && java.util.Arrays.asList(info.authority.split(";")).contains(authority)) {
                return info;
            }
        }
        return null;
    }

    /** {@code info}, or null when it is disabled and {@code flags} do not ask for those. */
    private static <T extends android.content.pm.ComponentInfo> T enabledOrNull(T info,
            long flags) {
        return info.isEnabled() || (flags & MATCH_DISABLED_COMPONENTS) != 0 ? info : null;
    }

    /** {@code info} as a lookup returns it: without meta-data unless {@code flags} ask. */
    private static android.content.pm.PackageItemInfo stripped(
            android.content.pm.PackageItemInfo info, long flags) {
        if ((flags & GET_META_DATA) == 0) {
            info.metaData = null;
        }
        return info;
    }

    /** The app's activity or alias {@code component} names, or null. */
    ManifestInfo.ActivityEntry activity(android.content.ComponentName component) {
        if (!mPackageName.equals(component.getPackageName())) {
            return null;
        }
        for (ManifestInfo.ActivityEntry e : mResources.activities(mPackageName, mDataDir)) {
            if (component.getClassName().equals(e.info.name)) {
                return e;
            }
        }
        return null;
    }

    /**
     * The app's enabled activities that {@code intent} resolves to, best first (AOSP
     * resolve order: filter priority, then match quality). An explicit component resolves
     * to itself; an intent for another package resolves to nothing. With
     * {@link #MATCH_DEFAULT_ONLY}, filters must have {@code CATEGORY_DEFAULT}, as for
     * {@code startActivity}.
     */
    java.util.List<android.content.pm.ResolveInfo> queryOwn(android.content.Intent intent,
            int flags) {
        java.util.ArrayList<android.content.pm.ResolveInfo> out = new java.util.ArrayList<>();
        android.content.ComponentName component = intent.getComponent();
        if (component != null) {
            ManifestInfo.ActivityEntry e = activity(component);
            if (e != null && e.info.isEnabled()) {
                android.content.pm.ResolveInfo ri = new android.content.pm.ResolveInfo();
                ri.activityInfo = e.info;
                out.add(ri);
            }
            return out;
        }
        if (intent.getPackage() != null && !mPackageName.equals(intent.getPackage())) {
            return out;
        }
        boolean defaultOnly = (flags & MATCH_DEFAULT_ONLY) != 0;
        for (ManifestInfo.ActivityEntry e : mResources.activities(mPackageName, mDataDir)) {
            if (!e.info.isEnabled()) {
                continue;
            }
            android.content.pm.ResolveInfo best = bestMatch(e.filters, intent, defaultOnly);
            if (best != null) {
                best.activityInfo = e.info;
                out.add(best);
            }
        }
        out.sort(BEST_FIRST);
        return out;
    }
    @Override
    public void addPackageToPreferred(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#addPackageToPreferred(java.lang.String)");
    }

    @Override
    public boolean addPermission(android.content.pm.PermissionInfo p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#addPermission(android.content.pm.PermissionInfo)");
    }

    @Override
    public boolean addPermissionAsync(android.content.pm.PermissionInfo p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#addPermissionAsync(android.content.pm.PermissionInfo)");
    }

    @Override
    public void addPreferredActivity(android.content.IntentFilter p0, int p1, android.content.ComponentName[] p2, android.content.ComponentName p3) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#addPreferredActivity(android.content.IntentFilter,int,android.content.ComponentName[],android.content.ComponentName)");
    }

    @Override
    public boolean canRequestPackageInstalls() {
        // Apps can't install packages here (no PackageInstaller yet), so the user can't grant it.
        return false;
    }

    @Override
    public String[] canonicalToCurrentPackageNames(String[] p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#canonicalToCurrentPackageNames(String[])");
    }

    @Override
    public int checkPermission(String permName, String packageName) {
        return mPackageName.equals(packageName)
                ? Permissions.check(permName, app().targetSdkVersion) : PERMISSION_DENIED;
    }

    /** The app's stored signer certificates, read on first use. */
    private synchronized PackageSigners signers() {
        if (mSigners == null) {
            mSigners = PackageSigners.read(mPackageName, app().sourceDir);
        }
        return mSigners;
    }

    /** Only this app is known: it matches itself (or is unsigned), other names are unknown. */
    @Override
    public int checkSignatures(String p0, String p1) {
        if (!mPackageName.equals(p0) || !mPackageName.equals(p1)) {
            return SIGNATURE_UNKNOWN_PACKAGE;
        }
        return signers().signers.length == 0 ? SIGNATURE_NEITHER_SIGNED : SIGNATURE_MATCH;
    }

    @Override
    public int checkSignatures(int p0, int p1) {
        int me = android.os.Process.myUid();
        return p0 == me && p1 == me ? checkSignatures(mPackageName, mPackageName)
                : SIGNATURE_UNKNOWN_PACKAGE;
    }

    @Override
    public boolean hasSigningCertificate(String p0, byte[] p1, int p2) {
        return mPackageName.equals(p0) && signers().hasCertificate(p1, p2);
    }

    @Override
    public boolean hasSigningCertificate(int p0, byte[] p1, int p2) {
        return p0 == android.os.Process.myUid() && signers().hasCertificate(p1, p2);
    }

    @Override
    public void clearInstantAppCookie() {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#clearInstantAppCookie()");
    }

    @Override
    public void clearPackagePreferredActivities(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#clearPackagePreferredActivities(java.lang.String)");
    }

    @Override
    public String[] currentToCanonicalPackageNames(String[] p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#currentToCanonicalPackageNames(String[])");
    }

    @Override
    public void extendVerificationTimeout(int p0, int p1, long p2) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#extendVerificationTimeout(int,int,long)");
    }

    @Override
    public android.graphics.drawable.Drawable getActivityBanner(android.content.ComponentName p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.graphics.drawable.Drawable getActivityBanner(android.content.Intent p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.graphics.drawable.Drawable getActivityIcon(android.content.ComponentName p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.graphics.drawable.Drawable getActivityIcon(android.content.Intent p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.content.pm.ActivityInfo getActivityInfo(android.content.ComponentName p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        ManifestInfo.ActivityEntry e = activity(p0);
        if (e == null) {
            throw new NameNotFoundException(String.valueOf(p0));
        }
        return new android.content.pm.ActivityInfo(e.info);
    }

    @Override
    public android.graphics.drawable.Drawable getActivityLogo(android.content.ComponentName p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.graphics.drawable.Drawable getActivityLogo(android.content.Intent p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public java.util.List<android.content.pm.PermissionGroupInfo> getAllPermissionGroups(int p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getAllPermissionGroups(int)");
    }

    @Override
    public android.graphics.drawable.Drawable getApplicationBanner(android.content.pm.ApplicationInfo p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getApplicationBanner(android.content.pm.ApplicationInfo)");
    }

    @Override
    public android.graphics.drawable.Drawable getApplicationBanner(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public int getApplicationEnabledSetting(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getApplicationEnabledSetting(java.lang.String)");
    }

    @Override
    public android.graphics.drawable.Drawable getApplicationIcon(android.content.pm.ApplicationInfo p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getApplicationIcon(android.content.pm.ApplicationInfo)");
    }

    @Override
    public android.graphics.drawable.Drawable getApplicationIcon(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.content.pm.ApplicationInfo getApplicationInfo(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        if (mPackageName.equals(p0)) return app();
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public CharSequence getApplicationLabel(android.content.pm.ApplicationInfo p0) {
        return p0.loadLabel(this);
    }

    @Override
    public android.graphics.drawable.Drawable getApplicationLogo(android.content.pm.ApplicationInfo p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getApplicationLogo(android.content.pm.ApplicationInfo)");
    }

    @Override
    public android.graphics.drawable.Drawable getApplicationLogo(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.content.pm.ChangedPackages getChangedPackages(int p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getChangedPackages(int)");
    }

    @Override
    public int getComponentEnabledSetting(android.content.ComponentName p0) {
        if (!mPackageName.equals(p0.getPackageName())) {
            throw new IllegalArgumentException("Unknown component: " + p0);
        }
        synchronized (this) {
            Integer state = mEnabledSettings.get(p0.getClassName());
            return state != null ? state : COMPONENT_ENABLED_STATE_DEFAULT;
        }
    }

    @Override
    public android.graphics.drawable.Drawable getDefaultActivityIcon() {
        return mResources.get().getDrawable(android.R.drawable.sym_def_app_icon, null);
    }

    @Override
    public android.graphics.drawable.Drawable getDrawable(String p0, int p1, android.content.pm.ApplicationInfo p2) {
        android.content.res.Resources res = resourcesOf(p0, p1);
        try {
            return res != null ? res.getDrawable(p1, null) : null;
        } catch (android.content.res.Resources.NotFoundException e) {
            return null;
        }
    }

    /** This app's (or the framework's) resources if {@code resid} can be one; else null. */
    private android.content.res.Resources resourcesOf(String packageName, int resid) {
        return resid != 0 && (mPackageName.equals(packageName) || "android".equals(packageName))
                ? mResources.get() : null;
    }

    @Override
    public java.util.List<android.content.pm.ApplicationInfo> getInstalledApplications(int p0) {
        // Package visibility (Android 11+): an app sees itself; other apps are separate here.
        return new java.util.ArrayList<>(java.util.List.of(app()));
    }

    @Override
    public java.util.List<android.content.pm.PackageInfo> getInstalledPackages(int p0) {
        // Package visibility (Android 11+): an app sees itself; other apps are separate here.
        try {
            return new java.util.ArrayList<>(java.util.List.of(getPackageInfo(mPackageName, p0)));
        } catch (NameNotFoundException e) {
            return new java.util.ArrayList<>();
        }
    }

    @Override
    public String getInstallerPackageName(String p0) {
        // AOSP answers null for an app nobody installed through a store (adb, sideloading).
        if (!mPackageName.equals(p0)) {
            throw new IllegalArgumentException("Unknown package: " + p0);
        }
        return null;
    }

    @Override
    public byte[] getInstantAppCookie() {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getInstantAppCookie()");
    }

    @Override
    public int getInstantAppCookieMaxBytes() {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getInstantAppCookieMaxBytes()");
    }

    @Override
    public android.content.pm.InstrumentationInfo getInstrumentationInfo(android.content.ComponentName p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.content.Intent getLaunchIntentForPackage(String p0) {
        if (!mPackageName.equals(p0)) {
            return null;
        }
        android.content.Intent main = new android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(p0);
        java.util.List<android.content.pm.ResolveInfo> found = queryOwn(main, 0);
        if (found.isEmpty()) {
            return null;
        }
        return new android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                .setClassName(p0, found.get(0).activityInfo.name)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    @Override
    public android.content.Intent getLeanbackLaunchIntentForPackage(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getLeanbackLaunchIntentForPackage(java.lang.String)");
    }

    @Override
    public String getNameForUid(int p0) {
        return p0 == android.os.Process.myUid() ? mPackageName : null;
    }

    @Override
    public int[] getPackageGids(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public int[] getPackageGids(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.content.pm.PackageInfo getPackageInfo(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        if (!mPackageName.equals(p0)) {
            throw new NameNotFoundException(p0);
        }
        android.content.pm.PackageInfo info = ManifestInfo.packageInfo(mResources.get(), app());
        if ((p1 & GET_SIGNATURES) != 0) {
            info.signatures = signers().signatures();
        }
        if ((p1 & GET_SIGNING_CERTIFICATES) != 0) {
            info.signingInfo = signers().signingInfo();
        }
        if ((p1 & GET_ACTIVITIES) != 0) {
            java.util.ArrayList<android.content.pm.ActivityInfo> list = new java.util.ArrayList<>();
            for (ManifestInfo.ActivityEntry e : mResources.activities(mPackageName, mDataDir)) {
                if (enabledOrNull(e.info, p1) != null) {
                    list.add((android.content.pm.ActivityInfo) stripped(
                            new android.content.pm.ActivityInfo(e.info), p1));
                }
            }
            info.activities = list.isEmpty() ? null
                    : list.toArray(new android.content.pm.ActivityInfo[0]);
        }
        if ((p1 & GET_SERVICES) != 0) {
            java.util.ArrayList<android.content.pm.ServiceInfo> list = new java.util.ArrayList<>();
            for (ManifestInfo.ComponentEntry e : services()) {
                if (enabledOrNull(e.info, p1) != null) {
                    list.add((android.content.pm.ServiceInfo) stripped(
                            new android.content.pm.ServiceInfo(
                                    (android.content.pm.ServiceInfo) e.info), p1));
                }
            }
            info.services = list.isEmpty() ? null
                    : list.toArray(new android.content.pm.ServiceInfo[0]);
        }
        if ((p1 & GET_PROVIDERS) != 0) {
            java.util.ArrayList<android.content.pm.ProviderInfo> list = new java.util.ArrayList<>();
            for (ManifestInfo.ComponentEntry e : providers()) {
                if (enabledOrNull(e.info, p1) != null) {
                    list.add((android.content.pm.ProviderInfo) stripped(
                            new android.content.pm.ProviderInfo(
                                    (android.content.pm.ProviderInfo) e.info), p1));
                }
            }
            info.providers = list.isEmpty() ? null
                    : list.toArray(new android.content.pm.ProviderInfo[0]);
        }
        if ((p1 & GET_RECEIVERS) != 0) {
            java.util.ArrayList<android.content.pm.ActivityInfo> list = new java.util.ArrayList<>();
            for (ManifestInfo.ComponentEntry e : receivers()) {
                if (enabledOrNull(e.info, p1) != null) {
                    list.add((android.content.pm.ActivityInfo) stripped(
                            new android.content.pm.ActivityInfo(
                                    (android.content.pm.ActivityInfo) e.info), p1));
                }
            }
            info.receivers = list.isEmpty() ? null
                    : list.toArray(new android.content.pm.ActivityInfo[0]);
        }
        return info;
    }

    @Override
    public android.content.pm.PackageInfo getPackageInfo(android.content.pm.VersionedPackage p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        return getPackageInfo(p0.getPackageName(), p1);
    }

    @Override
    public android.content.pm.PackageInstaller getPackageInstaller() {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getPackageInstaller()");
    }

    @Override
    public int getPackageUid(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public String[] getPackagesForUid(int p0) {
        // Only this app is installed under its uid; other uids are unknown.
        return p0 == android.os.Process.myUid() ? new String[] {mPackageName} : null;
    }

    @Override
    public java.util.List<android.content.pm.PackageInfo> getPackagesHoldingPermissions(String[] p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getPackagesHoldingPermissions(String[],int)");
    }

    @Override
    public android.content.pm.PermissionGroupInfo getPermissionGroupInfo(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.content.pm.PermissionInfo getPermissionInfo(String permName, int flags)
            throws android.content.pm.PackageManager.NameNotFoundException {
        // ponytail: no permission database. Platform names and the app's own requests get a
        // bare info (normal protection, no label or group); others are unknown.
        boolean platform = permName != null && permName.startsWith("android.permission.");
        if (!platform && !mResources.requestedPermissions().contains(permName)) {
            throw new NameNotFoundException(String.valueOf(permName));
        }
        android.content.pm.PermissionInfo info = new android.content.pm.PermissionInfo();
        info.name = permName;
        info.packageName = platform ? "android" : mPackageName;
        info.protectionLevel = android.content.pm.PermissionInfo.PROTECTION_NORMAL;
        return info;
    }

    @Override
    public int getPreferredActivities(java.util.List<android.content.IntentFilter> p0, java.util.List<android.content.ComponentName> p1, String p2) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getPreferredActivities(java.util.List,java.util.List,java.lang.String)");
    }

    @Override
    public java.util.List<android.content.pm.PackageInfo> getPreferredPackages(int p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getPreferredPackages(int)");
    }

    @Override
    public android.content.pm.ProviderInfo getProviderInfo(android.content.ComponentName p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        ManifestInfo.ComponentEntry e = find(providers(), p0);
        if (e == null) {
            throw new NameNotFoundException(String.valueOf(p0));
        }
        return (android.content.pm.ProviderInfo) stripped(
                new android.content.pm.ProviderInfo((android.content.pm.ProviderInfo) e.info), p1);
    }

    @Override
    public android.content.pm.ActivityInfo getReceiverInfo(android.content.ComponentName p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        ManifestInfo.ComponentEntry e = find(receivers(), p0);
        if (e == null) {
            throw new NameNotFoundException(String.valueOf(p0));
        }
        return (android.content.pm.ActivityInfo) stripped(
                new android.content.pm.ActivityInfo((android.content.pm.ActivityInfo) e.info), p1);
    }

    @Override
    public android.content.res.Resources getResourcesForActivity(android.content.ComponentName p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.content.res.Resources getResourcesForApplication(android.content.pm.ApplicationInfo p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.content.res.Resources getResourcesForApplication(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.content.pm.ServiceInfo getServiceInfo(android.content.ComponentName p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        android.content.pm.ServiceInfo info = service(p0);
        if (info == null) {
            throw new NameNotFoundException(String.valueOf(p0));
        }
        return (android.content.pm.ServiceInfo) stripped(
                new android.content.pm.ServiceInfo(info), p1);
    }

    @Override
    public java.util.List<android.content.pm.SharedLibraryInfo> getSharedLibraries(int p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getSharedLibraries(int)");
    }

    @Override
    public android.content.pm.FeatureInfo[] getSystemAvailableFeatures() {
        final android.content.pm.FeatureInfo[] out =
                new android.content.pm.FeatureInfo[FEATURES.size()];
        int i = 0;
        for (String name : new java.util.TreeSet<>(FEATURES)) {
            out[i] = new android.content.pm.FeatureInfo();
            out[i++].name = name;
        }
        return out;
    }

    @Override
    public String[] getSystemSharedLibraryNames() {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getSystemSharedLibraryNames()");
    }

    @Override
    public CharSequence getText(String p0, int p1, android.content.pm.ApplicationInfo p2) {
        android.content.res.Resources res = resourcesOf(p0, p1);
        try {
            return res != null ? res.getText(p1) : null;
        } catch (android.content.res.Resources.NotFoundException e) {
            return null;
        }
    }

    @Override
    public android.graphics.drawable.Drawable getUserBadgedDrawableForDensity(android.graphics.drawable.Drawable p0, android.os.UserHandle p1, android.graphics.Rect p2, int p3) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getUserBadgedDrawableForDensity(android.graphics.drawable.Drawable,android.os.UserHandle,android.graphics.Rect,int)");
    }

    @Override
    public android.graphics.drawable.Drawable getUserBadgedIcon(android.graphics.drawable.Drawable p0, android.os.UserHandle p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getUserBadgedIcon(android.graphics.drawable.Drawable,android.os.UserHandle)");
    }

    @Override
    public CharSequence getUserBadgedLabel(CharSequence p0, android.os.UserHandle p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getUserBadgedLabel(java.lang.CharSequence,android.os.UserHandle)");
    }

    @Override
    public android.content.res.XmlResourceParser getXml(String p0, int p1, android.content.pm.ApplicationInfo p2) {
        if (!mPackageName.equals(p0)) {
            return null;
        }
        try {
            return mResources.get().getXml(p1);
        } catch (android.content.res.Resources.NotFoundException e) {
            android.util.Log.w("PackageManager", "Failure retrieving xml 0x"
                    + Integer.toHexString(p1) + " in package " + p0, e);
            return null;
        }
    }

    private static final java.util.Set<String> FEATURES = java.util.Set.of(
            FEATURE_TOUCHSCREEN, FEATURE_FAKETOUCH, FEATURE_SCREEN_PORTRAIT,
            FEATURE_SCREEN_LANDSCAPE);

    @Override
    public boolean hasSystemFeature(String p0) {
        return hasSystemFeature(p0, 0);
    }

    @Override
    public boolean hasSystemFeature(String p0, int p1) {
        // A desktop window: pointer input reported as touch (Configuration.touchscreen is
        // finger), both orientations by resizing. No telephony, camera, sensors or other
        // hardware, and no versioned features. WebView when its component is installed (apps
        // that check it skip their WebView setup otherwise, e.g. Jellyfin's service binding).
        if (p1 == 0 && FEATURE_WEBVIEW.equals(p0)) {
            return android.webkit.WebView.getCurrentWebViewPackage() != null;
        }
        return p1 == 0 && FEATURES.contains(p0);
    }

    @Override
    public boolean isInstantApp() {
        return false; // apps are installed, never instant
    }

    @Override
    public boolean isInstantApp(String p0) {
        return false;
    }

    @Override
    public boolean isPermissionRevokedByPolicy(String p0, String p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#isPermissionRevokedByPolicy(java.lang.String,java.lang.String)");
    }

    @Override
    public boolean isSafeMode() {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#isSafeMode()");
    }

    @Override
    public java.util.List<android.content.pm.ResolveInfo> queryBroadcastReceivers(android.content.Intent p0, int p1) {
        return queryComponents(receivers(), p0);
    }

    @Override
    public java.util.List<android.content.pm.ProviderInfo> queryContentProviders(String p0, int p1, int p2) {
        java.util.ArrayList<android.content.pm.ProviderInfo> out = new java.util.ArrayList<>();
        if (p0 == null || p0.equals(mPackageName)) {
            for (ManifestInfo.ComponentEntry e : providers()) {
                android.content.pm.ProviderInfo info = (android.content.pm.ProviderInfo) e.info;
                if (enabledOrNull(info, p2) != null) {
                    out.add((android.content.pm.ProviderInfo) stripped(
                            new android.content.pm.ProviderInfo(info), p2));
                }
            }
        }
        return out;
    }

    @Override
    public java.util.List<android.content.pm.InstrumentationInfo> queryInstrumentation(String p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryInstrumentation(java.lang.String,int)");
    }

    @Override
    public java.util.List<android.content.pm.ResolveInfo> queryIntentActivities(android.content.Intent p0, int p1) {
        java.util.List<android.content.pm.ResolveInfo> out = queryOwn(p0, p1);
        android.content.pm.ResolveInfo host = HostIntents.resolve(p0, mPackageName);
        if (host != null) {
            out.add(host);
        }
        return out;
    }

    @Override
    public java.util.List<android.content.pm.ResolveInfo> queryIntentActivityOptions(android.content.ComponentName p0, android.content.Intent[] p1, android.content.Intent p2, int p3) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryIntentActivityOptions(android.content.ComponentName,android.content.Intent[],android.content.Intent,int)");
    }

    @Override
    /**
     * The app's providers whose filters match, and for
     * {@code DocumentsContract.PROVIDER_INTERFACE} the built-in documents provider of files
     * picked from the desktop ({@link HostDocuments}), as ExternalStorageProvider.
     */
    public java.util.List<android.content.pm.ResolveInfo> queryIntentContentProviders(android.content.Intent p0, int p1) {
        java.util.List<android.content.pm.ResolveInfo> out = queryComponents(providers(), p0);
        String pkg = p0.getPackage();
        if (android.provider.DocumentsContract.PROVIDER_INTERFACE.equals(p0.getAction())
                && p0.getComponent() == null
                && (pkg == null || pkg.equals(HostDocuments.PACKAGE))) {
            android.content.pm.ProviderInfo info = new android.content.pm.ProviderInfo();
            info.authority = HostDocuments.AUTHORITY;
            info.packageName = HostDocuments.PACKAGE;
            info.name = HostDocuments.PACKAGE + ".ExternalStorageProvider";
            info.exported = true;
            info.grantUriPermissions = true;
            info.readPermission = android.Manifest.permission.MANAGE_DOCUMENTS;
            info.writePermission = android.Manifest.permission.MANAGE_DOCUMENTS;
            info.applicationInfo = new android.content.pm.ApplicationInfo();
            info.applicationInfo.packageName = HostDocuments.PACKAGE;
            android.content.pm.ResolveInfo ri = new android.content.pm.ResolveInfo();
            ri.providerInfo = info;
            out.add(ri);
        }
        return out;
    }

    @Override
    public java.util.List<android.content.pm.ResolveInfo> queryIntentServices(android.content.Intent p0, int p1) {
        return queryComponents(services(), p0);
    }

    @Override
    public java.util.List<android.content.pm.PermissionInfo> queryPermissionsByGroup(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public void removePackageFromPreferred(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#removePackageFromPreferred(java.lang.String)");
    }

    @Override
    public void removePermission(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#removePermission(java.lang.String)");
    }

    @Override
    public android.content.pm.ResolveInfo resolveActivity(android.content.Intent p0, int p1) {
        java.util.List<android.content.pm.ResolveInfo> found = queryOwn(p0, p1);
        return !found.isEmpty() ? found.get(0) : HostIntents.resolve(p0, mPackageName);
    }

    @Override
    public android.content.pm.ProviderInfo resolveContentProvider(String p0, int p1) {
        android.content.pm.ProviderInfo info = provider(p0);
        return info != null && enabledOrNull(info, p1) != null
                ? (android.content.pm.ProviderInfo) stripped(
                        new android.content.pm.ProviderInfo(info), p1)
                : null;
    }

    @Override
    public android.content.pm.ResolveInfo resolveService(android.content.Intent p0, int p1) {
        java.util.List<android.content.pm.ResolveInfo> found = queryComponents(services(), p0);
        return found.isEmpty() ? null : found.get(0);
    }

    @Override
    public void setApplicationCategoryHint(String p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#setApplicationCategoryHint(java.lang.String,int)");
    }

    @Override
    public void setApplicationEnabledSetting(String p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#setApplicationEnabledSetting(java.lang.String,int,int)");
    }

    @Override
    public void setComponentEnabledSetting(android.content.ComponentName p0, int p1, int p2) {
        android.content.pm.ComponentInfo info = null;
        ManifestInfo.ActivityEntry activity = activity(p0);
        if (activity != null) {
            info = activity.info;
        } else {
            for (java.util.List<ManifestInfo.ComponentEntry> list
                    : java.util.List.of(services(), receivers(), providers())) {
                ManifestInfo.ComponentEntry e = find(list, p0);
                if (e != null) {
                    info = e.info;
                    break;
                }
            }
        }
        if (info == null) {
            throw new IllegalArgumentException("Unknown component: " + p0);
        }
        synchronized (this) {
            mManifestEnabled.putIfAbsent(info.name, info.enabled);
            if (p1 == COMPONENT_ENABLED_STATE_DEFAULT) {
                mEnabledSettings.remove(info.name);
            } else {
                mEnabledSettings.put(info.name, p1);
            }
            info.enabled = p1 == COMPONENT_ENABLED_STATE_ENABLED
                    || p1 == COMPONENT_ENABLED_STATE_DEFAULT && mManifestEnabled.get(info.name);
        }
    }

    @Override
    public void setInstallerPackageName(String p0, String p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#setInstallerPackageName(java.lang.String,java.lang.String)");
    }

    @Override
    public void updateInstantAppCookie(byte[] p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#updateInstantAppCookie(byte[])");
    }

    @Override
    public void verifyPendingInstall(int p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#verifyPendingInstall(int,int)");
    }
}
