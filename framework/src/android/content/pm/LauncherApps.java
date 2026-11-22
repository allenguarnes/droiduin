package android.content.pm;

/**
 * Inert launcher service: an app sees only itself. A launcher app (app.olauncher and the like)
 * cannot list or start the host's apps through this; its activity list holds its own
 * launcher activities, it has one profile (the current user), callbacks are never called and
 * there are no shortcuts.
 */
public class LauncherApps {
    public static final String ACTION_CONFIRM_PIN_APPWIDGET = "android.content.pm.action.CONFIRM_PIN_APPWIDGET";
    public static final String ACTION_CONFIRM_PIN_SHORTCUT = "android.content.pm.action.CONFIRM_PIN_SHORTCUT";
    public static final String EXTRA_PIN_ITEM_REQUEST = "android.content.pm.extra.PIN_ITEM_REQUEST";
    private final android.content.Context mContext;

    /** For the {@code launcherapps} service of {@code context}. */
    @droiduin.Internal
    public LauncherApps(android.content.Context context) {
        mContext = context;
    }

    private boolean isOwn(String packageName) {
        return mContext.getPackageName().equals(packageName);
    }

    private static boolean isOwnUser(android.os.UserHandle user) {
        return user == null || android.os.Process.myUserHandle().equals(user);
    }

    private LauncherActivityInfo own(android.content.pm.ResolveInfo ri) {
        return ri != null && ri.activityInfo != null && isOwn(ri.activityInfo.packageName)
                ? new LauncherActivityInfo(mContext, ri.activityInfo) : null;
    }
    /** This app's launcher activities, for its own package or all (null); empty otherwise. */
    public java.util.List<android.content.pm.LauncherActivityInfo> getActivityList(String p0, android.os.UserHandle p1) {
        final java.util.ArrayList<LauncherActivityInfo> out = new java.util.ArrayList<>();
        if ((p0 != null && !isOwn(p0)) || !isOwnUser(p1)) {
            return out;
        }
        final android.content.Intent main = new android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                .setPackage(mContext.getPackageName());
        for (android.content.pm.ResolveInfo ri : mContext.getPackageManager().queryIntentActivities(main, 0)) {
            final LauncherActivityInfo info = own(ri);
            if (info != null) {
                out.add(info);
            }
        }
        return out;
    }
    public java.util.List<android.content.pm.PackageInstaller.SessionInfo> getAllPackageInstallerSessions() {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#getAllPackageInstallerSessions()");
    }
    public android.content.IntentSender getAppMarketActivityIntent(String p0, android.os.UserHandle p1) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#getAppMarketActivityIntent(java.lang.String,android.os.UserHandle)");
    }
    public android.content.pm.ApplicationInfo getApplicationInfo(String p0, int p1, android.os.UserHandle p2) throws android.content.pm.PackageManager.NameNotFoundException {
        if (!isOwn(p0) || !isOwnUser(p2)) {
            throw new PackageManager.NameNotFoundException(p0);
        }
        return mContext.getPackageManager().getApplicationInfo(p0, p1);
    }
    /** The current user (the full system user, serial 0); null for other users. */
    public final android.content.pm.LauncherUserInfo getLauncherUserInfo(android.os.UserHandle p0) {
        return isOwnUser(p0) ? new LauncherUserInfo("android.os.usertype.full.SYSTEM", 0)
                : null;
    }
    public android.content.pm.LauncherApps.PinItemRequest getPinItemRequest(android.content.Intent p0) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#getPinItemRequest(android.content.Intent)");
    }
    public java.util.List<java.lang.String> getPreInstalledSystemPackages(android.os.UserHandle p0) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#getPreInstalledSystemPackages(android.os.UserHandle)");
    }
    public android.content.IntentSender getPrivateSpaceSettingsIntent() {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#getPrivateSpaceSettingsIntent()");
    }
    public java.util.List<android.os.UserHandle> getProfiles() {
        return java.util.List.of(android.os.Process.myUserHandle());
    }
    public android.graphics.drawable.Drawable getShortcutBadgedIconDrawable(android.content.pm.ShortcutInfo p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#getShortcutBadgedIconDrawable(android.content.pm.ShortcutInfo,int)");
    }
    public android.content.IntentSender getShortcutConfigActivityIntent(android.content.pm.LauncherActivityInfo p0) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#getShortcutConfigActivityIntent(android.content.pm.LauncherActivityInfo)");
    }
    public java.util.List<android.content.pm.LauncherActivityInfo> getShortcutConfigActivityList(String p0, android.os.UserHandle p1) {
        return new java.util.ArrayList<>();
    }
    public android.graphics.drawable.Drawable getShortcutIconDrawable(android.content.pm.ShortcutInfo p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#getShortcutIconDrawable(android.content.pm.ShortcutInfo,int)");
    }
    public android.app.PendingIntent getShortcutIntent(String p0, String p1, android.os.Bundle p2, android.os.UserHandle p3) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#getShortcutIntent(java.lang.String,java.lang.String,android.os.Bundle,android.os.UserHandle)");
    }
    /** Empty: no app publishes shortcuts to a launcher here. */
    public java.util.List<android.content.pm.ShortcutInfo> getShortcuts(android.content.pm.LauncherApps.ShortcutQuery p0, android.os.UserHandle p1) {
        return new java.util.ArrayList<>();
    }
    public android.os.Bundle getSuspendedPackageLauncherExtras(String p0, android.os.UserHandle p1) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#getSuspendedPackageLauncherExtras(java.lang.String,android.os.UserHandle)");
    }
    /** False: this app is not the default launcher. */
    public boolean hasShortcutHostPermission() {
        return false;
    }
    public boolean isActivityEnabled(android.content.ComponentName p0, android.os.UserHandle p1) {
        if (!isOwn(p0.getPackageName()) || !isOwnUser(p1)) {
            return false;
        }
        try {
            return mContext.getPackageManager().getActivityInfo(p0, 0).isEnabled();
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
    /** True for this app only. */
    public boolean isPackageEnabled(String p0, android.os.UserHandle p1) {
        return isOwn(p0) && isOwnUser(p1);
    }
    public void pinShortcuts(String p0, java.util.List<java.lang.String> p1, android.os.UserHandle p2) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#pinShortcuts(java.lang.String,java.util.List,android.os.UserHandle)");
    }
    public void registerCallback(android.content.pm.LauncherApps.Callback p0) {
        // No package changes are ever reported.
    }
    public void registerCallback(android.content.pm.LauncherApps.Callback p0, android.os.Handler p1) {
        // No package changes are ever reported.
    }
    public void registerPackageInstallerSessionCallback(java.util.concurrent.Executor p0, android.content.pm.PackageInstaller.SessionCallback p1) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#registerPackageInstallerSessionCallback(java.util.concurrent.Executor,android.content.pm.PackageInstaller.SessionCallback)");
    }
    public android.content.pm.LauncherActivityInfo resolveActivity(android.content.Intent p0, android.os.UserHandle p1) {
        return isOwnUser(p1) ? own(mContext.getPackageManager().resolveActivity(p0, 0)) : null;
    }
    public void setArchiveCompatibility(android.content.pm.LauncherApps.ArchiveCompatibilityParams p0) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#setArchiveCompatibility(android.content.pm.LauncherApps.ArchiveCompatibilityParams)");
    }
    public boolean shouldHideFromSuggestions(String p0, android.os.UserHandle p1) {
        return false;
    }
    public void startAppDetailsActivity(android.content.ComponentName p0, android.os.UserHandle p1, android.graphics.Rect p2, android.os.Bundle p3) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#startAppDetailsActivity(android.content.ComponentName,android.os.UserHandle,android.graphics.Rect,android.os.Bundle)");
    }
    /** Starts one of this app's own activities only. */
    public void startMainActivity(android.content.ComponentName p0, android.os.UserHandle p1, android.graphics.Rect p2, android.os.Bundle p3) {
        if (!isOwn(p0.getPackageName()) || !isOwnUser(p1)) {
            throw new android.content.ActivityNotFoundException("Unable to start " + p0
                    + ": only this app's activities are available");
        }
        mContext.startActivity(android.content.Intent.makeMainActivity(p0)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                        | android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED), p3);
    }
    public void startPackageInstallerSessionDetailsActivity(android.content.pm.PackageInstaller.SessionInfo p0, android.graphics.Rect p1, android.os.Bundle p2) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#startPackageInstallerSessionDetailsActivity(android.content.pm.PackageInstaller.SessionInfo,android.graphics.Rect,android.os.Bundle)");
    }
    public void startShortcut(String p0, String p1, android.graphics.Rect p2, android.os.Bundle p3, android.os.UserHandle p4) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#startShortcut(java.lang.String,java.lang.String,android.graphics.Rect,android.os.Bundle,android.os.UserHandle)");
    }
    public void startShortcut(android.content.pm.ShortcutInfo p0, android.graphics.Rect p1, android.os.Bundle p2) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#startShortcut(android.content.pm.ShortcutInfo,android.graphics.Rect,android.os.Bundle)");
    }
    public void unregisterCallback(android.content.pm.LauncherApps.Callback p0) {
    }
    public void unregisterPackageInstallerSessionCallback(android.content.pm.PackageInstaller.SessionCallback p0) {
        throw new droiduin.NotImplemented("android.content.pm.LauncherApps#unregisterPackageInstallerSessionCallback(android.content.pm.PackageInstaller.SessionCallback)");
    }
    public static class ArchiveCompatibilityParams {
        public ArchiveCompatibilityParams() {
            throw new droiduin.NotImplemented("android.content.pm.LauncherApps.ArchiveCompatibilityParams#<init>()");
        }
        public void setEnableIconOverlay(boolean p0) {
            throw new droiduin.NotImplemented("android.content.pm.LauncherApps.ArchiveCompatibilityParams#setEnableIconOverlay(boolean)");
        }
        public void setEnableUnarchivalConfirmation(boolean p0) {
            throw new droiduin.NotImplemented("android.content.pm.LauncherApps.ArchiveCompatibilityParams#setEnableUnarchivalConfirmation(boolean)");
        }
    }
    public abstract static class Callback {
        public Callback() {
        }
        public abstract void onPackageAdded(String p0, android.os.UserHandle p1);
        public abstract void onPackageChanged(String p0, android.os.UserHandle p1);
        public void onPackageLoadingProgressChanged(String p0, android.os.UserHandle p1, float p2) {
        }
        public abstract void onPackageRemoved(String p0, android.os.UserHandle p1);
        public abstract void onPackagesAvailable(String[] p0, android.os.UserHandle p1, boolean p2);
        public void onPackagesSuspended(String[] p0, android.os.UserHandle p1) {
        }
        @Deprecated public void onPackagesSuspended(String[] p0, android.os.UserHandle p1, android.os.Bundle p2) {
        }
        public abstract void onPackagesUnavailable(String[] p0, android.os.UserHandle p1, boolean p2);
        public void onPackagesUnsuspended(String[] p0, android.os.UserHandle p1) {
        }
        public void onShortcutsChanged(String p0, java.util.List<android.content.pm.ShortcutInfo> p1, android.os.UserHandle p2) {
        }
        public void onUserConfigChanged(android.content.pm.LauncherUserInfo p0) {
        }
    }
    public static final class PinItemRequest implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.content.pm.LauncherApps.PinItemRequest> CREATOR = null;
        public static final int REQUEST_TYPE_APPWIDGET = 2;
        public static final int REQUEST_TYPE_SHORTCUT = 1;
        PinItemRequest() {
        }
        public boolean accept(android.os.Bundle p0) {
            throw new droiduin.NotImplemented("android.content.pm.LauncherApps.PinItemRequest#accept(android.os.Bundle)");
        }
        public boolean accept() {
            throw new droiduin.NotImplemented("android.content.pm.LauncherApps.PinItemRequest#accept()");
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.content.pm.LauncherApps.PinItemRequest#describeContents()");
        }
        public android.appwidget.AppWidgetProviderInfo getAppWidgetProviderInfo(android.content.Context p0) {
            throw new droiduin.NotImplemented("android.content.pm.LauncherApps.PinItemRequest#getAppWidgetProviderInfo(android.content.Context)");
        }
        public android.os.Bundle getExtras() {
            throw new droiduin.NotImplemented("android.content.pm.LauncherApps.PinItemRequest#getExtras()");
        }
        public int getRequestType() {
            throw new droiduin.NotImplemented("android.content.pm.LauncherApps.PinItemRequest#getRequestType()");
        }
        public android.content.pm.ShortcutInfo getShortcutInfo() {
            throw new droiduin.NotImplemented("android.content.pm.LauncherApps.PinItemRequest#getShortcutInfo()");
        }
        public boolean isValid() {
            throw new droiduin.NotImplemented("android.content.pm.LauncherApps.PinItemRequest#isValid()");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.content.pm.LauncherApps.PinItemRequest#writeToParcel(android.os.Parcel,int)");
        }
    }
    /** A query's filters; ignored, as {@link #getShortcuts} finds none. */
    public static class ShortcutQuery {
        public static final int FLAG_GET_KEY_FIELDS_ONLY = 4;
        public static final int FLAG_MATCH_CACHED = 16;
        public static final int FLAG_MATCH_DYNAMIC = 1;
        public static final int FLAG_MATCH_MANIFEST = 8;
        public static final int FLAG_MATCH_PINNED = 2;
        public static final int FLAG_MATCH_PINNED_BY_ANY_LAUNCHER = 1024;
        public ShortcutQuery() {
        }
        public android.content.pm.LauncherApps.ShortcutQuery setActivity(android.content.ComponentName p0) {
            return this;
        }
        public android.content.pm.LauncherApps.ShortcutQuery setChangedSince(long p0) {
            return this;
        }
        public android.content.pm.LauncherApps.ShortcutQuery setLocusIds(java.util.List<android.content.LocusId> p0) {
            return this;
        }
        public android.content.pm.LauncherApps.ShortcutQuery setPackage(String p0) {
            return this;
        }
        public android.content.pm.LauncherApps.ShortcutQuery setQueryFlags(int p0) {
            return this;
        }
        public android.content.pm.LauncherApps.ShortcutQuery setShortcutIds(java.util.List<java.lang.String> p0) {
            return this;
        }
    }
}
