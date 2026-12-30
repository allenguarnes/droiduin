package droiduin.app;

/**
 * The app's {@link android.content.pm.PackageManager}. It knows the app's own package and
 * components from its manifest: {@link #getPackageInfo}, the {@code get*Info} lookups, and
 * the intent queries for activities (plus the intents the host handles, see
 * {@link HostIntents}), services and receivers, and providers by authority. Component
 * enabled states set at runtime last until the process exits. Other installed packages are
 * known as Android 11+ package visibility allows ({@link InstalledPackages}): their package
 * and application info, signers and resources; so are the platform package {@code android}
 * (always visible on Android), of the system uid ({@link PackageRecord#platform}), and the
 * desktop's browser ({@link HostBrowser}), the default activity for web links, and the
 * desktop's input method ({@link HostInputMethod}), whose service input method queries find;
 * lookups of anything else by name answer
 * {@link NameNotFoundException}, which apps (AppCompat's manifest checks, for one) treat as
 * "not declared". APK files are read with {@link #getPackageArchiveInfo}, and the app
 * installs packages through its {@link android.content.pm.PackageInstaller}. The app holds the
 * permissions its manifest requests that its runtime permissions grant ({@link Permissions})
 * and no other; other packages what droiduin-system says ({@link #checkPermission}). Its signer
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

    private final PackageRecord mSelf;
    private PackageRecord mPlatform;
    private PackageRecord mBrowser;
    private PackageRecord mInputMethod;
    /** Records of other installed packages the app saw, by name. */
    private final java.util.HashMap<String, PackageRecord> mOthers = new java.util.HashMap<>();
    /** Records of APK files whose resources were asked for, by path. */
    private final java.util.HashMap<String, PackageRecord> mArchives = new java.util.HashMap<>();
    private android.content.pm.PackageInstaller mInstaller;

    ApplicationPackageManager(ContextImpl.SharedResources resources, String packageName,
            java.io.File dataDir) {
        mResources = resources;
        mPackageName = packageName;
        mDataDir = dataDir;
        mSelf = new PackageRecord(packageName, PackageRecord.Kind.SELF, resources, dataDir);
    }

    private android.content.pm.ApplicationInfo app() {
        return mSelf.app();
    }

    /** The manifest's providers, read on first use. */
    java.util.List<ManifestInfo.ComponentEntry> providers() {
        return mSelf.providers();
    }

    /** The manifest's services, read on first use. */
    java.util.List<ManifestInfo.ComponentEntry> services() {
        return mSelf.services();
    }

    /** The manifest's receivers, read on first use. */
    java.util.List<ManifestInfo.ComponentEntry> receivers() {
        return mSelf.receivers();
    }

    /**
     * The record of {@code packageName}: the app, or an installed package it sees (re-read
     * when its APK changed, after an update); null for anything else.
     */
    PackageRecord record(String packageName) {
        if (mPackageName.equals(packageName)) {
            return mSelf;
        }
        if (PackageRecord.PLATFORM_PACKAGE.equals(packageName)) {
            return platform();
        }
        if (HostBrowser.PACKAGE.equals(packageName)) {
            return browser();
        }
        if (HostInputMethod.PACKAGE.equals(packageName)) {
            return inputMethod();
        }
        // The app this process runs, asked of another package's context (microG's maps code
        // in the app): Android answers by the process's uid, which always sees its own app.
        android.app.Application process = android.app.ActivityThread.currentApplication();
        if (process != null && packageName.equals(process.getPackageName())
                && process.getPackageManager() instanceof ApplicationPackageManager pm
                && pm != this) {
            return pm.record(packageName);
        }
        return record(packageName, InstalledPackages.visible(app().sourceDir).get(packageName));
    }

    private synchronized PackageRecord platform() {
        if (mPlatform == null) {
            mPlatform = PackageRecord.platform(mResources);
        }
        return mPlatform;
    }

    private synchronized PackageRecord browser() {
        if (mBrowser == null) {
            mBrowser = PackageRecord.browser(mResources);
        }
        return mBrowser;
    }

    private synchronized PackageRecord inputMethod() {
        if (mInputMethod == null) {
            mInputMethod = PackageRecord.inputMethod(mResources);
        }
        return mInputMethod;
    }

    /** {@link #record(String)} of a package the app sees at {@code apk}, or of none (null). */
    private synchronized PackageRecord record(String packageName, String apk) {
        if (apk == null) {
            mOthers.remove(packageName);
            return null;
        }
        PackageRecord r = mOthers.get(packageName);
        if (r == null || !r.resources.apkPath().equals(apk)
                || r.apkModified != new java.io.File(apk).lastModified()) {
            r = PackageRecord.of(mResources, apk, packageName);
            if (r == null) {
                return null;
            }
            mOthers.put(packageName, r);
        }
        return r;
    }

    /**
     * The {@code <property>} {@code name} of {@code packageName}'s application (component
     * null) or component; NameNotFoundException when the package, the component or the
     * property is missing (AOSP).
     */
    private android.content.pm.PackageManager.Property property(String name,
            String packageName, String component) throws NameNotFoundException {
        PackageRecord r = record(packageName);
        if (r == null) {
            throw new NameNotFoundException(packageName);
        }
        for (ManifestInfo.PropertyEntry e : r.properties()) {
            android.content.pm.PackageManager.Property p = e.property();
            if (p.getName().equals(name) && java.util.Objects.equals(p.getClassName(), component)
                    && (component != null) != e.tag().equals("application")) {
                return p;
            }
        }
        throw new NameNotFoundException(component != null ? component + ": " + name : name);
    }

    @Override
    public android.content.pm.PackageManager.Property getProperty(String p0, String p1)
            throws NameNotFoundException {
        return property(java.util.Objects.requireNonNull(p0),
                java.util.Objects.requireNonNull(p1), null);
    }

    @Override
    public android.content.pm.PackageManager.Property getProperty(String p0,
            android.content.ComponentName p1) throws NameNotFoundException {
        return property(java.util.Objects.requireNonNull(p0), p1.getPackageName(),
                p1.getClassName());
    }

    /** The {@code <property>}s {@code name} of {@code tags} elements in every visible package. */
    private java.util.List<android.content.pm.PackageManager.Property> queryProperty(
            String name, String... tags) {
        java.util.ArrayList<android.content.pm.PackageManager.Property> out =
                new java.util.ArrayList<>();
        for (PackageRecord r : visibleRecords()) {
            for (ManifestInfo.PropertyEntry e : r.properties()) {
                if (e.property().getName().equals(name)
                        && java.util.Arrays.asList(tags).contains(e.tag())) {
                    out.add(e.property());
                }
            }
        }
        return out;
    }

    @Override
    public java.util.List<android.content.pm.PackageManager.Property> queryApplicationProperty(
            String p0) {
        return queryProperty(p0, "application");
    }

    @Override
    public java.util.List<android.content.pm.PackageManager.Property> queryActivityProperty(
            String p0) {
        return queryProperty(p0, "activity", "activity-alias");
    }

    @Override
    public java.util.List<android.content.pm.PackageManager.Property> queryProviderProperty(
            String p0) {
        return queryProperty(p0, "provider");
    }

    @Override
    public java.util.List<android.content.pm.PackageManager.Property> queryReceiverProperty(
            String p0) {
        return queryProperty(p0, "receiver");
    }

    @Override
    public java.util.List<android.content.pm.PackageManager.Property> queryServiceProperty(
            String p0) {
        return queryProperty(p0, "service");
    }

    /**
     * The app, the platform package, the desktop's browser and input method, and each
     * installed package it sees.
     */
    private java.util.List<PackageRecord> visibleRecords() {
        java.util.ArrayList<PackageRecord> out = new java.util.ArrayList<>();
        out.add(mSelf);
        out.add(platform());
        out.add(browser());
        out.add(inputMethod());
        out.addAll(installedVisible());
        return out;
    }

    /** The other installed packages the app sees (package visibility, Android 11+). */
    private java.util.List<PackageRecord> installedVisible() {
        java.util.ArrayList<PackageRecord> out = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, String> e
                : InstalledPackages.visible(app().sourceDir).entrySet()) {
            PackageRecord r = record(e.getKey(), e.getValue());
            if (r != null && r != mSelf) {
                out.add(r);
            }
        }
        return out;
    }

    /**
     * The services of the other installed packages the app sees that {@code intent}
     * resolves to, as AOSP's {@code queryIntentServicesInternal} finds them across packages:
     * by component, else by filter within {@code intent}'s package (or every visible one).
     * Not limited to exported services, as on Android; binding checks that.
     */
    private java.util.List<android.content.pm.ResolveInfo> otherServices(
            android.content.Intent intent, int flags) {
        java.util.ArrayList<android.content.pm.ResolveInfo> out = new java.util.ArrayList<>();
        android.content.ComponentName component = intent.getComponent();
        String pkg = component != null ? component.getPackageName() : intent.getPackage();
        if (mPackageName.equals(pkg)) {
            return out;
        }
        for (PackageRecord r : installedVisible()) {
            if (pkg != null && !pkg.equals(r.packageName)) {
                continue;
            }
            for (ManifestInfo.ComponentEntry e : r.services()) {
                if (!PackageRecord.enabled(e.info, flags)) {
                    continue;
                }
                android.content.pm.ResolveInfo ri = component == null
                        ? bestMatch(e.filters, intent, false)
                        : component.getClassName().equals(e.info.name)
                                ? new android.content.pm.ResolveInfo() : null;
                if (ri != null) {
                    out.add(resolveInfo(PackageRecord.stripped(
                            new android.content.pm.ServiceInfo(
                                    (android.content.pm.ServiceInfo) e.info), flags), ri));
                }
            }
        }
        return out;
    }

    /**
     * The record whose resources hold {@code resid} of {@code packageName}: the app's (and
     * the framework's), an APK file's when {@code app} names one, else a visible package's.
     */
    private synchronized PackageRecord resourcesRecord(String packageName,
            android.content.pm.ApplicationInfo app) {
        if (mPackageName.equals(packageName) || "android".equals(packageName)) {
            return mSelf;
        }
        if (app != null && app.sourceDir != null && packageName != null
                && packageName.equals(app.packageName)) {
            PackageRecord r = record(packageName);
            if (r != null && r.resources.apkPath().equals(app.sourceDir)) {
                return r;
            }
            r = mArchives.get(app.sourceDir);
            if (r == null && new java.io.File(app.sourceDir).isFile()) {
                r = PackageRecord.of(mResources, app.sourceDir, null);
                if (r != null) {
                    mArchives.put(app.sourceDir, r);
                }
            }
            return r;
        }
        return record(packageName);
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

    /** The app's service {@code component} names, or the input method's, or null. */
    android.content.pm.ServiceInfo service(android.content.ComponentName component) {
        ManifestInfo.ComponentEntry e = find(services(), component);
        return e != null ? (android.content.pm.ServiceInfo) e.info
                : HostInputMethod.isService(component) ? HostInputMethod.serviceInfo() : null;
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
     * {@code defaultOnly}, only filters with {@code CATEGORY_DEFAULT} count. An intent with no
     * action, type or data scheme matches nothing: AOSP's IntentResolver.queryIntent looks
     * filters up by those alone.
     */
    private static android.content.pm.ResolveInfo bestMatch(android.content.IntentFilter[] filters,
            android.content.Intent intent, boolean defaultOnly) {
        android.content.pm.ResolveInfo best = null;
        if (intent.getAction() == null && intent.getType() == null
                && intent.getScheme() == null) {
            return null;
        }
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

    /**
     * The provider among {@code providers} of {@code authority} (one of its {@code ;}-separated
     * authorities), or null.
     */
    private static android.content.pm.ProviderInfo authority(
            java.util.List<ManifestInfo.ComponentEntry> providers, String authority) {
        for (ManifestInfo.ComponentEntry e : providers) {
            android.content.pm.ProviderInfo info = (android.content.pm.ProviderInfo) e.info;
            if (info.authority != null
                    && java.util.Arrays.asList(info.authority.split(";")).contains(authority)) {
                return info;
            }
        }
        return null;
    }


    /** The app's activity or alias {@code component} names, or null. */
    ManifestInfo.ActivityEntry activity(android.content.ComponentName component) {
        if (!mPackageName.equals(component.getPackageName())) {
            return null;
        }
        for (ManifestInfo.ActivityEntry e : mSelf.activities()) {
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
     * {@code startActivity}. An intent without a component that has a selector resolves as
     * its selector, as on Android (NewPipe's "Open in browser" selects a browser with a bare
     * {@code http://} selector for a link its own filters take).
     */
    java.util.List<android.content.pm.ResolveInfo> queryOwn(android.content.Intent intent,
            int flags) {
        java.util.ArrayList<android.content.pm.ResolveInfo> out = new java.util.ArrayList<>();
        if (intent.getComponent() == null && intent.getSelector() != null) {
            intent = intent.getSelector();
        }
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
        for (ManifestInfo.ActivityEntry e : mSelf.activities()) {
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

    /**
     * Whether the app may install packages: it requests {@code REQUEST_INSTALL_PACKAGES} and
     * the user turned its "Install other apps" switch on in the hub.
     */
    @Override
    public boolean canRequestPackageInstalls() {
        return mResources.requestedPermissions()
                .contains(android.Manifest.permission.REQUEST_INSTALL_PACKAGES)
                && InstalledPackages.canInstall(mPackageName);
    }

    @Override
    public String[] canonicalToCurrentPackageNames(String[] p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#canonicalToCurrentPackageNames(String[])");
    }

    /**
     * The app's own answer ({@link Permissions}) for itself; for another package it sees, what
     * its uid holds as droiduin-system answers (that package's own check: Allow privately
     * grants too), as Android answers by the package's uid (microG checks its clients so); a
     * package it doesn't see holds nothing. A system package holds what the system uid's
     * packages request ({@link PackageRecord#systemRequests}), as AOSP answers by name from
     * the uid's requested permissions.
     */
    @Override
    public int checkPermission(String permName, String packageName) {
        PackageRecord r = packageName != null ? record(packageName) : null;
        if (r == null) {
            return PERMISSION_DENIED;
        }
        if (r.kind == PackageRecord.Kind.SELF) {
            return Permissions.check(permName, r.app().targetSdkVersion);
        }
        if (r.kind.system()) {
            return r.systemRequests().contains(permName) ? PERMISSION_GRANTED : PERMISSION_DENIED;
        }
        int uid = InstalledPackages.uid(packageName);
        return uid != android.os.Process.INVALID_UID && AmClient.checkPermission(permName, uid)
                ? PERMISSION_GRANTED : PERMISSION_DENIED;
    }

    /** The app's stored signer certificates, read on first use. */
    private PackageSigners signers() {
        return mSelf.signers();
    }

    /** AOSP's comparison of the signer sets of two packages the app sees. */
    @Override
    public int checkSignatures(String p0, String p1) {
        PackageRecord a = record(p0);
        PackageRecord b = record(p1);
        if (a == null || b == null) {
            return SIGNATURE_UNKNOWN_PACKAGE;
        }
        return a.signers().compare(b.signers());
    }

    /** {@link #checkSignatures(String, String)} of the packages of two uids (one each). */
    @Override
    public int checkSignatures(int p0, int p1) {
        String[] a = getPackagesForUid(p0);
        String[] b = getPackagesForUid(p1);
        return a == null || b == null ? SIGNATURE_UNKNOWN_PACKAGE : checkSignatures(a[0], b[0]);
    }

    @Override
    public boolean hasSigningCertificate(String p0, byte[] p1, int p2) {
        PackageRecord r = record(p0);
        return r != null && r.signers().hasCertificate(p1, p2);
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
        return p0.loadIcon(this);
    }

    @Override
    public android.graphics.drawable.Drawable getApplicationIcon(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        return getApplicationIcon(getApplicationInfo(p0, 0));
    }

    /** The whole-file digests {@link #requestChecksums} computes, by {@code Checksum} type. */
    private static final String[][] WHOLE_FILE_DIGESTS = {
            {"2", "MD5"}, {"4", "SHA-1"}, {"8", "SHA-256"}, {"16", "SHA-512"}};

    /**
     * The checksums of a visible package's base APK, and its splits when asked. As AOSP
     * computes on request, the whole-file digests among {@code required} (MD5, SHA-1,
     * SHA-256, SHA-512) are read from the files, on a thread of their own, and handed to
     * the listener there in one call. Nothing else is available: no installer gave
     * checksums at install (so the trusted installers only get checked), there is no
     * fs-verity, and the APK signature's chunked digests (the Merkle-root types) are not
     * read, so those types are left out, as Android leaves out what an APK lacks.
     */
    @Override
    public void requestChecksums(String packageName, boolean includeSplits, int required,
            java.util.List<java.security.cert.Certificate> trustedInstallers,
            OnChecksumsReadyListener listener)
            throws java.security.cert.CertificateEncodingException, NameNotFoundException {
        java.util.Objects.requireNonNull(packageName);
        java.util.Objects.requireNonNull(listener);
        java.util.Objects.requireNonNull(trustedInstallers);
        if (trustedInstallers != TRUST_ALL && trustedInstallers != TRUST_NONE) {
            if (trustedInstallers.isEmpty()) {
                throw new IllegalArgumentException("trustedInstallers has to be one of "
                        + "TRUST_ALL/TRUST_NONE or a non-empty list of certificates.");
            }
            for (java.security.cert.Certificate c : trustedInstallers) {
                c.getEncoded();
            }
        }
        android.content.pm.ApplicationInfo info = getApplicationInfo(packageName, 0);
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        java.util.ArrayList<String> paths = new java.util.ArrayList<>();
        names.add(null);
        paths.add(info.sourceDir);
        if (includeSplits && info.splitSourceDirs != null) {
            names.addAll(java.util.Arrays.asList(info.splitNames));
            paths.addAll(java.util.Arrays.asList(info.splitSourceDirs));
        }
        Thread thread = new Thread(() -> {
            java.util.ArrayList<android.content.pm.ApkChecksum> out = new java.util.ArrayList<>();
            for (int i = 0; i < paths.size(); i++) {
                for (String[] digest : WHOLE_FILE_DIGESTS) {
                    int type = Integer.parseInt(digest[0]);
                    if ((required & type) == 0) {
                        continue;
                    }
                    try (java.io.InputStream in = new java.security.DigestInputStream(
                            new java.io.FileInputStream(paths.get(i)),
                            java.security.MessageDigest.getInstance(digest[1]))) {
                        in.transferTo(java.io.OutputStream.nullOutputStream());
                        out.add(new android.content.pm.ApkChecksum(names.get(i), type,
                                ((java.security.DigestInputStream) in).getMessageDigest()
                                        .digest()));
                    } catch (java.io.IOException
                            | java.security.NoSuchAlgorithmException e) {
                        android.util.Log.w("PackageManager", "requestChecksums: "
                                + paths.get(i) + ": " + e);
                    }
                }
            }
            listener.onChecksumsReady(out);
        }, "apk-checksums");
        thread.setDaemon(true);
        thread.start();
    }

    /** The app's shared ApplicationInfo (a copy with meta-data when asked); others a copy. */
    @Override
    public android.content.pm.ApplicationInfo getApplicationInfo(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        if (mPackageName.equals(p0) && (p1 & GET_META_DATA) == 0) return app();
        PackageRecord r = record(p0);
        if (r == null) {
            throw new NameNotFoundException(String.valueOf(p0));
        }
        return r.app(p1);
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

    /**
     * Null, AOSP PackageManagerService's answer when no package changed since sequence
     * number {@code p0}: Droiduin keeps no sequence of package changes, so apps rely on
     * the package broadcasts and their own rescans instead.
     */
    @Override
    public android.content.pm.ChangedPackages getChangedPackages(int p0) {
        return null;
    }

    @Override
    public int getComponentEnabledSetting(android.content.ComponentName p0) {
        if (!mPackageName.equals(p0.getPackageName())) {
            throw new IllegalArgumentException("Unknown component: " + p0);
        }
        return mSelf.state(p0.getClassName());
    }

    @Override
    public android.graphics.drawable.Drawable getDefaultActivityIcon() {
        return mResources.get().getDrawable(android.R.drawable.sym_def_app_icon, null);
    }

    @Override
    public android.graphics.drawable.Drawable getDrawable(String p0, int p1, android.content.pm.ApplicationInfo p2) {
        android.content.res.Resources res = p1 != 0 ? resourcesOf(p0, p2) : null;
        try {
            return res != null ? res.getDrawable(p1, null) : null;
        } catch (android.content.res.Resources.NotFoundException e) {
            return null;
        }
    }

    /**
     * The resources of {@code packageName} (the app's and the framework's, or another
     * package's, see {@link #resourcesRecord}); null if there are none.
     */
    private android.content.res.Resources resourcesOf(String packageName,
            android.content.pm.ApplicationInfo app) {
        PackageRecord r = resourcesRecord(packageName, app);
        try {
            return r != null ? r.resources.get() : null;
        } catch (RuntimeException e) {
            android.util.Log.w("PackageManager", "No resources of " + packageName + ": " + e);
            return null;
        }
    }

    /** The app and the installed packages it sees (package visibility, Android 11+). */
    @Override
    public java.util.List<android.content.pm.ApplicationInfo> getInstalledApplications(int p0) {
        java.util.ArrayList<android.content.pm.ApplicationInfo> out = new java.util.ArrayList<>();
        for (PackageRecord r : visibleRecords()) {
            out.add(r == mSelf && (p0 & GET_META_DATA) == 0 ? app() : r.app(p0));
        }
        return out;
    }

    /** The app and the installed packages it sees (package visibility, Android 11+). */
    @Override
    public java.util.List<android.content.pm.PackageInfo> getInstalledPackages(int p0) {
        java.util.ArrayList<android.content.pm.PackageInfo> out = new java.util.ArrayList<>();
        for (PackageRecord r : visibleRecords()) {
            out.add(r.packageInfo(p0));
        }
        return out;
    }

    /**
     * The app that installed the package through its PackageInstaller; null for one installed
     * otherwise (AOSP answers null for adb and sideloading).
     */
    @Override
    public String getInstallerPackageName(String p0) {
        if (record(p0) == null) {
            throw new IllegalArgumentException("Unknown package: " + p0);
        }
        return InstalledPackages.installer(p0);
    }

    /** The installer as {@link #getInstallerPackageName} finds it. */
    @Override
    public android.content.pm.InstallSourceInfo getInstallSourceInfo(String p0)
            throws NameNotFoundException {
        if (record(p0) == null) {
            throw new NameNotFoundException(p0);
        }
        return android.content.pm.InstallSourceInfo.of(InstalledPackages.installer(p0));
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
            android.content.ComponentName other = otherLauncher(p0);
            return other == null ? null : new android.content.Intent(
                    android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                    .setComponent(other)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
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

    /**
     * As AOSP's ResolveIntentHelper: an immutable activity IntentSender, from the app, for
     * {@code p0}'s launcher activity in a new task; when it has none, for the unresolved
     * launcher intent, whose sending fails.
     */
    @Override
    public android.content.IntentSender getLaunchIntentSenderForPackage(String p0) {
        java.util.Objects.requireNonNull(p0);
        android.content.Intent launch = getLaunchIntentForPackage(p0);
        android.content.Intent intent = new android.content.Intent(
                android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                .setFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        if (launch != null && launch.getComponent() != null) {
            intent.setComponent(launch.getComponent());
        } else {
            intent.setPackage(p0);
        }
        return android.app.PendingIntent.getActivity(android.app.ActivityThread.currentApplication(),
                1, intent, android.app.PendingIntent.FLAG_IMMUTABLE).getIntentSender();
    }

    /**
     * The launcher activity of {@code packageName}, an installed package the app sees other
     * than itself, or null (none, or not seen). Starting it launches that app on the host
     * ({@link HostIntents#launch}).
     */
    android.content.ComponentName otherLauncher(String packageName) {
        PackageRecord r = mPackageName.equals(packageName) ? null : record(packageName);
        if (r == null) {
            return null;
        }
        android.content.Intent main = new android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER);
        for (ManifestInfo.ActivityEntry e : r.activities()) {
            if (e.info.isEnabled() && bestMatch(e.filters, main, false) != null) {
                return new android.content.ComponentName(packageName, e.info.name);
            }
        }
        return null;
    }

    @Override
    public android.content.Intent getLeanbackLaunchIntentForPackage(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getLeanbackLaunchIntentForPackage(java.lang.String)");
    }

    @Override
    public String getNameForUid(int p0) {
        String[] names = getPackagesForUid(p0);
        return names != null ? names[0] : null;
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
        PackageRecord r = record(p0);
        if (r == null) {
            throw new NameNotFoundException(p0);
        }
        return r.packageInfo(p1);
    }

    @Override
    public android.content.pm.PackageInfo getPackageInfo(android.content.pm.VersionedPackage p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        return getPackageInfo(p0.getPackageName(), p1);
    }

    @Override
    public synchronized android.content.pm.PackageInstaller getPackageInstaller() {
        if (mInstaller == null) {
            mInstaller = new android.content.pm.PackageInstaller(mPackageName, mDataDir, this,
                    Broadcasts::send);
        }
        return mInstaller;
    }

    @Override
    public int getPackageUid(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        if (mPackageName.equals(p0)) {
            return android.os.Process.myUid();
        }
        PackageRecord r = record(p0);
        int uid = r == null ? android.os.Process.INVALID_UID
                : r.kind.system() ? r.app().uid : InstalledPackages.uid(p0);
        if (uid == android.os.Process.INVALID_UID) {
            throw new NameNotFoundException(String.valueOf(p0));
        }
        return uid;
    }

    @Override
    public String[] getPackagesForUid(int p0) {
        // One package per app uid (no shared uids); of other packages, only those the app
        // sees. The system uid's are the platform's, the browser's and the input method's.
        if (p0 == android.os.Process.myUid()) {
            return new String[] {mPackageName};
        }
        if (p0 == android.os.Process.SYSTEM_UID) {
            return new String[] {PackageRecord.PLATFORM_PACKAGE, HostBrowser.PACKAGE,
                    HostInputMethod.PACKAGE};
        }
        for (String name : InstalledPackages.visible(app().sourceDir).keySet()) {
            if (InstalledPackages.uid(name) == p0) {
                return new String[] {name};
            }
        }
        // A caller the app has just come to see (it bound a service of the app's), which the
        // list above may not show yet.
        String caller = InstalledPackages.packageForUid(p0);
        return caller != null ? new String[] {caller} : null;
    }

    /** The visible packages granted any of the permissions ({@link #checkPermission}). */
    @Override
    public java.util.List<android.content.pm.PackageInfo> getPackagesHoldingPermissions(String[] p0, int p1) {
        java.util.ArrayList<android.content.pm.PackageInfo> out = new java.util.ArrayList<>();
        for (PackageRecord r : visibleRecords()) {
            for (String permission : p0) {
                if (checkPermission(permission, r.packageName) == PERMISSION_GRANTED) {
                    out.add(r.packageInfo(p1));
                    break;
                }
            }
        }
        return out;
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
        return (android.content.pm.ProviderInfo) PackageRecord.stripped(
                new android.content.pm.ProviderInfo((android.content.pm.ProviderInfo) e.info), p1);
    }

    @Override
    public android.content.pm.ActivityInfo getReceiverInfo(android.content.ComponentName p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        ManifestInfo.ComponentEntry e = find(receivers(), p0);
        if (e == null) {
            throw new NameNotFoundException(String.valueOf(p0));
        }
        return (android.content.pm.ActivityInfo) PackageRecord.stripped(
                new android.content.pm.ActivityInfo((android.content.pm.ActivityInfo) e.info), p1);
    }

    @Override
    public android.content.res.Resources getResourcesForActivity(android.content.ComponentName p0) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.content.res.Resources getResourcesForApplication(android.content.pm.ApplicationInfo p0) throws android.content.pm.PackageManager.NameNotFoundException {
        android.content.res.Resources res = resourcesOf(p0.packageName, p0);
        if (res == null) {
            throw new NameNotFoundException(p0.packageName);
        }
        return res;
    }

    @Override
    public android.content.res.Resources getResourcesForApplication(String p0) throws android.content.pm.PackageManager.NameNotFoundException {
        android.content.res.Resources res = resourcesOf(p0, null);
        if (res == null) {
            throw new NameNotFoundException(p0);
        }
        return res;
    }

    /**
     * An APK file's package, as AOSP parses it: null if it can't be read. Its
     * ApplicationInfo's {@code sourceDir} and {@code publicSourceDir} are the file.
     */
    @Override
    public android.content.pm.PackageInfo getPackageArchiveInfo(String p0, int p1) {
        return getPackageArchiveInfo(p0, PackageInfoFlags.of(p1 & 0xffffffffL));
    }

    @Override
    public android.content.pm.PackageInfo getPackageArchiveInfo(String p0, PackageInfoFlags p1) {
        if (p0 == null || !new java.io.File(p0).isFile()) {
            return null;
        }
        PackageRecord r = PackageRecord.of(mResources, p0, null);
        try {
            return r != null ? r.packageInfo(p1.getValue()) : null;
        } catch (RuntimeException e) {
            android.util.Log.w("PackageManager", "Cannot read " + p0 + ": " + e);
            return null;
        }
    }

    @Override
    public android.content.pm.ServiceInfo getServiceInfo(android.content.ComponentName p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        android.content.pm.ServiceInfo info = service(p0);
        if (info == null) {
            throw new NameNotFoundException(String.valueOf(p0));
        }
        return (android.content.pm.ServiceInfo) PackageRecord.stripped(
                new android.content.pm.ServiceInfo(info), p1);
    }

    @Override
    /** The built-in libraries of {@link #getSystemSharedLibraryNames}; the flags filter nothing. */
    public java.util.List<android.content.pm.SharedLibraryInfo> getSharedLibraries(int p0) {
        java.util.List<android.content.pm.SharedLibraryInfo> out = new java.util.ArrayList<>();
        for (String name : getSystemSharedLibraryNames()) {
            out.add(new android.content.pm.SharedLibraryInfo(name));
        }
        return out;
    }

    @Override
    public android.content.pm.FeatureInfo[] getSystemAvailableFeatures() {
        java.util.TreeSet<String> names = new java.util.TreeSet<>(FEATURES);
        if (hasSystemFeature(FEATURE_WEBVIEW)) {
            names.add(FEATURE_WEBVIEW);
        }
        if (android.hardware.camera2.impl.Cameras.autofocus()) {
            names.add(FEATURE_CAMERA_AUTOFOCUS);
        }
        if (android.print.PrintManager.available()) {
            names.add(FEATURE_PRINTING);
        }
        for (String name : new String[] {FEATURE_FINGERPRINT, FEATURE_SENSOR_ACCELEROMETER,
                FEATURE_SENSOR_GYROSCOPE}) {
            if (hasSystemFeature(name)) {
                names.add(name);
            }
        }
        for (String name : VulkanFeatures.NAMES) {
            if (VulkanFeatures.version(name) >= 0) {
                names.add(name);
            }
        }
        final android.content.pm.FeatureInfo[] out =
                new android.content.pm.FeatureInfo[names.size()];
        int i = 0;
        for (String name : names) {
            out[i] = new android.content.pm.FeatureInfo();
            out[i].name = name;
            out[i++].version = Math.max(VulkanFeatures.version(name), 0);
        }
        return out;
    }

    @Override
    /** The optional {@code <uses-library>} libraries the framework ships. */
    public String[] getSystemSharedLibraryNames() {
        // Each optional shared library is <name>.jar beside framework.jar (framework/build.sh).
        String res = System.getProperty("droiduin.framework_res");
        String[] jars = res == null ? null : new java.io.File(res).getParentFile()
                .list((dir, name) -> name.endsWith(".jar") && !name.equals("framework.jar"));
        if (jars == null) {
            return new String[0];
        }
        for (int i = 0; i < jars.length; i++) {
            jars[i] = jars[i].substring(0, jars[i].length() - ".jar".length());
        }
        java.util.Arrays.sort(jars);
        return jars;
    }

    @Override
    public CharSequence getText(String p0, int p1, android.content.pm.ApplicationInfo p2) {
        android.content.res.Resources res = p1 != 0 ? resourcesOf(p0, p2) : null;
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
        android.content.res.Resources res = p1 != 0 ? resourcesOf(p0, p2) : null;
        if (res == null) {
            return null;
        }
        try {
            return res.getXml(p1);
        } catch (android.content.res.Resources.NotFoundException e) {
            android.util.Log.w("PackageManager", "Failure retrieving xml 0x"
                    + Integer.toHexString(p1) + " in package " + p0, e);
            return null;
        }
    }

    /**
     * The features the framework backs. A desktop window: pointer input reported as touch
     * (Configuration.touchscreen is finger; five or more distinct fingers, as phones declare and
     * a Wayland touchscreen delivers), both orientations by resizing, sound output
     * (AudioTrack), a microphone (AudioRecord; silence under Allow privately), location from the
     * desktop or the stand-in place (all four providers, LocationManager), Wi-Fi and Ethernet
     * (ConnectivityManager and WifiManager mirror the host's links, so Ethernet networks occur,
     * which AOSP ties to this feature). Google Play
     * refuses apps whose implied features are missing: Wi-Fi permissions imply wifi, location
     * permissions location, Bluetooth permissions bluetooth (an adapter that is always off,
     * BluetoothAdapter), RECORD_AUDIO microphone (AudioRecord). The cameras: a back and a front
     * one, the PC's first webcam or, without one, a stand-in showing a placeholder
     * ({@code android.hardware.camera2.impl.Cameras}), so they are always there; autofocus when
     * one of them focuses by itself. Printing comes and goes with the desktop's print portal
     * ({@code android.print.PrintManager#available}), the fingerprint reader with an enrolled
     * finger ({@code BiometricManager#hasBiometric}); an accelerometer and a gyroscope are
     * there when the PC has them ({@code SensorManager#has}). No telephony, other sensors or
     * hardware the framework can't serve. Versioned: Vulkan's, when a GPU presents to the
     * app's display ({@link VulkanFeatures}).
     */
    private static final java.util.Set<String> FEATURES = java.util.Set.of(
            FEATURE_TOUCHSCREEN, FEATURE_TOUCHSCREEN_MULTITOUCH,
            FEATURE_TOUCHSCREEN_MULTITOUCH_DISTINCT, FEATURE_TOUCHSCREEN_MULTITOUCH_JAZZHAND,
            FEATURE_FAKETOUCH, FEATURE_SCREEN_PORTRAIT,
            FEATURE_BLUETOOTH,
            FEATURE_SCREEN_LANDSCAPE, FEATURE_AUDIO_OUTPUT, FEATURE_LOCATION,
            FEATURE_LOCATION_NETWORK, FEATURE_LOCATION_GPS, FEATURE_WIFI, FEATURE_ETHERNET,
            FEATURE_MICROPHONE, FEATURE_CREDENTIALS, FEATURE_CAMERA, FEATURE_CAMERA_ANY,
            FEATURE_CAMERA_FRONT);

    @Override
    public boolean hasSystemFeature(String p0) {
        return hasSystemFeature(p0, 0);
    }

    @Override
    public boolean hasSystemFeature(String p0, int p1) {
        // FEATURES, and WebView when its component is installed (apps that check it skip
        // their WebView setup otherwise, e.g. Jellyfin's service binding).
        if (p1 == 0 && FEATURE_WEBVIEW.equals(p0)) {
            return android.webkit.WebView.getCurrentWebViewPackage() != null;
        }
        if (p1 == 0 && FEATURE_CAMERA_AUTOFOCUS.equals(p0)) {
            return android.hardware.camera2.impl.Cameras.autofocus();
        }
        if (p1 == 0 && FEATURE_PRINTING.equals(p0)) {
            return android.print.PrintManager.available();
        }
        if (p1 == 0 && FEATURE_FINGERPRINT.equals(p0)) {
            return android.hardware.biometrics.BiometricManager.hasBiometric();
        }
        if (p1 == 0 && FEATURE_SENSOR_ACCELEROMETER.equals(p0)) {
            return android.hardware.SensorManager.has(android.hardware.Sensor.TYPE_ACCELEROMETER);
        }
        if (p1 == 0 && FEATURE_SENSOR_GYROSCOPE.equals(p0)) {
            return android.hardware.SensorManager.has(android.hardware.Sensor.TYPE_GYROSCOPE);
        }
        int vulkan = VulkanFeatures.version(p0);
        if (vulkan >= 0) {
            // As PackageManagerService: reported at the version asked or a later one.
            return p1 <= vulkan;
        }
        return p1 == 0 && FEATURES.contains(p0);
    }

    @Override
    public int getTargetSdkVersion(String p0) throws NameNotFoundException {
        return getApplicationInfo(p0, 0).targetSdkVersion;
    }

    /** Nothing suspends packages here (no device policy or digital wellbeing). */
    @Override
    public boolean isPackageSuspended(String p0) throws NameNotFoundException {
        if (record(p0) == null) {
            throw new NameNotFoundException(p0);
        }
        return false;
    }

    @Override
    public boolean isPackageSuspended() {
        return false;
    }

    /** Permissions are never revoked for disuse here, so every app is exempt. */
    @Override
    public boolean isAutoRevokeWhitelisted() {
        return true;
    }

    @Override
    public boolean isAutoRevokeWhitelisted(String p0) {
        return true;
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
    public boolean isPermissionRevokedByPolicy(String permName, String packageName) {
        return false; // no device policy revokes permissions, as on an unmanaged device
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
                if (PackageRecord.enabled(info, p2)) {
                    out.add((android.content.pm.ProviderInfo) PackageRecord.stripped(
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
            out.add(DocumentPicker.overridesApp(p0) ? 0 : out.size(), host);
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
        java.util.List<android.content.pm.ResolveInfo> out = queryComponents(services(), p0);
        out.addAll(otherServices(p0, p1));
        out.sort(BEST_FIRST);
        // The text-to-speech engines, as their services on Android.
        out.addAll(TtsIntents.engineServices(p0));
        for (android.content.pm.ResolveInfo ri : HostInputMethod.services(p0)) {
            PackageRecord.stripped(ri.serviceInfo, p1);
            out.add(ri);
        }
        return out;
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

    /**
     * The best of the app's activities for an intent, as Android's {@code chooseBestActivity}:
     * the first, else Android's resolver when the first two match alike (same priority and
     * default category), so the user picks.
     */
    @Override
    public android.content.pm.ResolveInfo resolveActivity(android.content.Intent p0, int p1) {
        java.util.List<android.content.pm.ResolveInfo> found =
                DocumentPicker.overridesApp(p0) ? java.util.List.of() : queryOwn(p0, p1);
        return ambiguous(found) ? HostIntents.resolver()
                : !found.isEmpty() ? found.get(0) : HostIntents.resolve(p0, mPackageName);
    }

    /**
     * Whether the user picks among {@code found} (best first), as Android's
     * {@code chooseBestActivity} decides: the first two have the same priority and both or
     * neither have the default category.
     */
    static boolean ambiguous(java.util.List<android.content.pm.ResolveInfo> found) {
        return found.size() > 1 && found.get(0).priority == found.get(1).priority
                && found.get(0).isDefault == found.get(1).isDefault;
    }

    /**
     * The app's own provider for {@code p0}, else one of a package it sees (Google Play
     * services' Dynamite client checks microG's {@code com.google.android.gms.chimera}
     * provider before it loads a module from it).
     */
    @Override
    public android.content.pm.ProviderInfo resolveContentProvider(String p0, int p1) {
        android.content.pm.ProviderInfo info = authority(providers(), p0);
        for (java.util.Iterator<PackageRecord> it = visibleRecords().iterator();
                info == null && it.hasNext(); ) {
            PackageRecord r = it.next();
            if (r != mSelf) {
                info = authority(r.providers(), p0);
            }
        }
        return info != null && PackageRecord.enabled(info, p1)
                ? (android.content.pm.ProviderInfo) PackageRecord.stripped(
                        new android.content.pm.ProviderInfo(info), p1)
                : null;
    }

    @Override
    public android.content.pm.ResolveInfo resolveService(android.content.Intent p0, int p1) {
        java.util.List<android.content.pm.ResolveInfo> found = queryIntentServices(p0, p1);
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
        android.content.pm.ComponentInfo info = componentInfo(p0);
        if (info == null) {
            throw new IllegalArgumentException("Unknown component: " + p0);
        }
        mSelf.setState(info, p1);
    }

    /** The manifest's info of the app's component {@code component}; null if it has none. */
    private android.content.pm.ComponentInfo componentInfo(android.content.ComponentName component) {
        ManifestInfo.ActivityEntry activity = activity(component);
        if (activity != null) {
            return activity.info;
        }
        for (java.util.List<ManifestInfo.ComponentEntry> list
                : java.util.List.of(services(), receivers(), providers())) {
            ManifestInfo.ComponentEntry e = find(list, component);
            if (e != null) {
                return e.info;
            }
        }
        return null;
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
