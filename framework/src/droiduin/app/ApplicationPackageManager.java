package droiduin.app;

/**
 * The app's {@link android.content.pm.PackageManager}. Droiduin keeps no package database
 * in the process yet, so every lookup by name answers {@link NameNotFoundException}, which
 * apps (AppCompat's manifest checks, for one) treat as "not declared". Other queries throw
 * {@link droiduin.NotImplemented}.
 */
final class ApplicationPackageManager extends android.content.pm.PackageManager {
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
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#canRequestPackageInstalls()");
    }

    @Override
    public String[] canonicalToCurrentPackageNames(String[] p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#canonicalToCurrentPackageNames(String[])");
    }

    @Override
    public int checkPermission(String p0, String p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#checkPermission(java.lang.String,java.lang.String)");
    }

    @Override
    public int checkSignatures(String p0, String p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#checkSignatures(java.lang.String,java.lang.String)");
    }

    @Override
    public int checkSignatures(int p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#checkSignatures(int,int)");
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
        throw new NameNotFoundException(String.valueOf(p0));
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
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public CharSequence getApplicationLabel(android.content.pm.ApplicationInfo p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getApplicationLabel(android.content.pm.ApplicationInfo)");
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
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getComponentEnabledSetting(android.content.ComponentName)");
    }

    @Override
    public android.graphics.drawable.Drawable getDefaultActivityIcon() {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getDefaultActivityIcon()");
    }

    @Override
    public android.graphics.drawable.Drawable getDrawable(String p0, int p1, android.content.pm.ApplicationInfo p2) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getDrawable(java.lang.String,int,android.content.pm.ApplicationInfo)");
    }

    @Override
    public java.util.List<android.content.pm.ApplicationInfo> getInstalledApplications(int p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getInstalledApplications(int)");
    }

    @Override
    public java.util.List<android.content.pm.PackageInfo> getInstalledPackages(int p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getInstalledPackages(int)");
    }

    @Override
    public String getInstallerPackageName(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getInstallerPackageName(java.lang.String)");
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
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getLaunchIntentForPackage(java.lang.String)");
    }

    @Override
    public android.content.Intent getLeanbackLaunchIntentForPackage(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getLeanbackLaunchIntentForPackage(java.lang.String)");
    }

    @Override
    public String getNameForUid(int p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getNameForUid(int)");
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
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.content.pm.PackageInfo getPackageInfo(android.content.pm.VersionedPackage p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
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
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getPackagesForUid(int)");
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
    public android.content.pm.PermissionInfo getPermissionInfo(String p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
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
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public android.content.pm.ActivityInfo getReceiverInfo(android.content.ComponentName p0, int p1) throws android.content.pm.PackageManager.NameNotFoundException {
        throw new NameNotFoundException(String.valueOf(p0));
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
        throw new NameNotFoundException(String.valueOf(p0));
    }

    @Override
    public java.util.List<android.content.pm.SharedLibraryInfo> getSharedLibraries(int p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getSharedLibraries(int)");
    }

    @Override
    public android.content.pm.FeatureInfo[] getSystemAvailableFeatures() {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getSystemAvailableFeatures()");
    }

    @Override
    public String[] getSystemSharedLibraryNames() {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getSystemSharedLibraryNames()");
    }

    @Override
    public CharSequence getText(String p0, int p1, android.content.pm.ApplicationInfo p2) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getText(java.lang.String,int,android.content.pm.ApplicationInfo)");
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
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#getXml(java.lang.String,int,android.content.pm.ApplicationInfo)");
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
        // hardware, and no versioned features.
        return p1 == 0 && FEATURES.contains(p0);
    }

    @Override
    public boolean isInstantApp() {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#isInstantApp()");
    }

    @Override
    public boolean isInstantApp(String p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#isInstantApp(java.lang.String)");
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
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryBroadcastReceivers(android.content.Intent,int)");
    }

    @Override
    public java.util.List<android.content.pm.ProviderInfo> queryContentProviders(String p0, int p1, int p2) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryContentProviders(java.lang.String,int,int)");
    }

    @Override
    public java.util.List<android.content.pm.InstrumentationInfo> queryInstrumentation(String p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryInstrumentation(java.lang.String,int)");
    }

    @Override
    public java.util.List<android.content.pm.ResolveInfo> queryIntentActivities(android.content.Intent p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryIntentActivities(android.content.Intent,int)");
    }

    @Override
    public java.util.List<android.content.pm.ResolveInfo> queryIntentActivityOptions(android.content.ComponentName p0, android.content.Intent[] p1, android.content.Intent p2, int p3) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryIntentActivityOptions(android.content.ComponentName,android.content.Intent[],android.content.Intent,int)");
    }

    @Override
    public java.util.List<android.content.pm.ResolveInfo> queryIntentContentProviders(android.content.Intent p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryIntentContentProviders(android.content.Intent,int)");
    }

    @Override
    public java.util.List<android.content.pm.ResolveInfo> queryIntentServices(android.content.Intent p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#queryIntentServices(android.content.Intent,int)");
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
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#resolveActivity(android.content.Intent,int)");
    }

    @Override
    public android.content.pm.ProviderInfo resolveContentProvider(String p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#resolveContentProvider(java.lang.String,int)");
    }

    @Override
    public android.content.pm.ResolveInfo resolveService(android.content.Intent p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#resolveService(android.content.Intent,int)");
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
        throw new droiduin.NotImplemented("android.content.pm.PackageManager#setComponentEnabledSetting(android.content.ComponentName,int,int)");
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
