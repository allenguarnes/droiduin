package android.content.pm;

/** One launcher activity of this app, as {@link LauncherApps#getActivityList} lists it. */
public class LauncherActivityInfo {
    private final android.content.Context mContext;
    private final ActivityInfo mActivityInfo;

    LauncherActivityInfo(android.content.Context context, ActivityInfo info) {
        mContext = context;
        mActivityInfo = info;
    }
    public android.content.pm.ActivityInfo getActivityInfo() {
        return mActivityInfo;
    }
    public android.content.pm.ApplicationInfo getApplicationInfo() {
        return mActivityInfo.applicationInfo;
    }
    public android.graphics.drawable.Drawable getBadgedIcon(int p0) {
        return getIcon(p0);
    }
    public android.content.ComponentName getComponentName() {
        return new android.content.ComponentName(mActivityInfo.packageName, mActivityInfo.name);
    }
    public long getFirstInstallTime() {
        try {
            return mContext.getPackageManager().getPackageInfo(mActivityInfo.packageName, 0)
                    .firstInstallTime;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }
    /** The activity's icon (else its app's) at {@code density}, 0 for the display's; null without one. */
    public android.graphics.drawable.Drawable getIcon(int p0) {
        final int res = mActivityInfo.getIconResource();
        return res != 0 ? mContext.getResources().getDrawableForDensity(res, p0, null) : null;
    }
    public CharSequence getLabel() {
        // ponytail: as Activity titles itself; PackageItemInfo.loadLabel would replace both.
        final ActivityInfo info = mActivityInfo;
        if (info.nonLocalizedLabel != null) {
            return info.nonLocalizedLabel;
        }
        final android.content.res.Resources res = mContext.getResources();
        if (info.labelRes != 0) {
            return res.getText(info.labelRes);
        }
        final ApplicationInfo app = info.applicationInfo;
        if (app != null && app.nonLocalizedLabel != null) {
            return app.nonLocalizedLabel;
        }
        return app != null && app.labelRes != 0 ? res.getText(app.labelRes) : info.name;
    }
    public float getLoadingProgress() {
        return 1f;
    }
    public String getName() {
        return mActivityInfo.name;
    }
    public android.os.UserHandle getUser() {
        return android.os.Process.myUserHandle();
    }
}
