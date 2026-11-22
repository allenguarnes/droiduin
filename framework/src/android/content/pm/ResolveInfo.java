package android.content.pm;

/** One component that matches an Intent, as the package manager resolves it: plain data. */
public class ResolveInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.ResolveInfo> CREATOR = null;
    public android.content.pm.ActivityInfo activityInfo;
    public android.content.IntentFilter filter;
    public int icon;
    public boolean isDefault;
    public boolean isInstantAppAvailable;
    public int labelRes;
    public int match;
    public CharSequence nonLocalizedLabel;
    public int preferredOrder;
    public int priority;
    public android.content.pm.ProviderInfo providerInfo;
    public String resolvePackageName;
    public android.content.pm.ServiceInfo serviceInfo;
    public int specificIndex;
    public ResolveInfo() {

    }
    public ResolveInfo(android.content.pm.ResolveInfo p0) {
        activityInfo = p0.activityInfo;
        serviceInfo = p0.serviceInfo;
        providerInfo = p0.providerInfo;
        filter = p0.filter;
        priority = p0.priority;
        preferredOrder = p0.preferredOrder;
        match = p0.match;
        specificIndex = p0.specificIndex;
        labelRes = p0.labelRes;
        nonLocalizedLabel = p0.nonLocalizedLabel;
        icon = p0.icon;
        resolvePackageName = p0.resolvePackageName;
        isDefault = p0.isDefault;
        isInstantAppAvailable = p0.isInstantAppAvailable;
    }
    public int describeContents() {
        throw new droiduin.NotImplemented("android.content.pm.ResolveInfo#describeContents()");
    }
    public void dump(android.util.Printer p0, String p1) {
        throw new droiduin.NotImplemented("android.content.pm.ResolveInfo#dump(android.util.Printer,java.lang.String)");
    }
    public final int getIconResource() {
        if (icon != 0) {
            return icon;
        }
        return activityInfo != null ? activityInfo.getIconResource() : 0;
    }
    public boolean isCrossProfileIntentForwarderActivity() {
        throw new droiduin.NotImplemented("android.content.pm.ResolveInfo#isCrossProfileIntentForwarderActivity()");
    }
    public android.graphics.drawable.Drawable loadIcon(android.content.pm.PackageManager p0) {
        throw new droiduin.NotImplemented("android.content.pm.ResolveInfo#loadIcon(android.content.pm.PackageManager)");
    }
    public CharSequence loadLabel(android.content.pm.PackageManager p0) {
        throw new droiduin.NotImplemented("android.content.pm.ResolveInfo#loadLabel(android.content.pm.PackageManager)");
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.ResolveInfo#writeToParcel(android.os.Parcel,int)");
    }
    public static class DisplayNameComparator implements java.util.Comparator<android.content.pm.ResolveInfo> {
        public DisplayNameComparator(android.content.pm.PackageManager p0) {
            throw new droiduin.NotImplemented("android.content.pm.ResolveInfo.DisplayNameComparator#<init>(android.content.pm.PackageManager)");
        }
        public final int compare(android.content.pm.ResolveInfo p0, android.content.pm.ResolveInfo p1) {
            throw new droiduin.NotImplemented("android.content.pm.ResolveInfo.DisplayNameComparator#compare(android.content.pm.ResolveInfo,android.content.pm.ResolveInfo)");
        }
    }
}
