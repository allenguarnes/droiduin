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
        return 0;
    }
    public void dump(android.util.Printer p0, String p1) {
        p0.println(p1 + "priority=" + priority + " preferredOrder=" + preferredOrder
                + " match=0x" + Integer.toHexString(match) + " specificIndex=" + specificIndex
                + " isDefault=" + isDefault);
        if (resolvePackageName != null) {
            p0.println(p1 + "resolvePackageName=" + resolvePackageName);
        }
        ComponentInfo ci = componentInfo();
        if (ci != null) {
            p0.println(p1 + "component=" + ci.packageName + "/" + ci.name);
        }
    }
    public final int getIconResource() {
        if (icon != 0) {
            return icon;
        }
        return activityInfo != null ? activityInfo.getIconResource() : 0;
    }
    public boolean isCrossProfileIntentForwarderActivity() {
        return false; // one user, no profiles
    }
    /** The match's own icon (from the resolving package, else the component's), else the component's. */
    public android.graphics.drawable.Drawable loadIcon(android.content.pm.PackageManager p0) {
        final ComponentInfo ci = componentInfo();
        if (icon != 0) {
            android.graphics.drawable.Drawable d = resolvePackageName != null
                    ? p0.getDrawable(resolvePackageName, icon, null) : null;
            if (d == null) {
                d = p0.getDrawable(ci.packageName, icon, ci.applicationInfo);
            }
            if (d != null) {
                return d;
            }
        }
        return ci.loadIcon(p0);
    }
    /** The match's own label (from the resolving package, else the component's), else the component's; trimmed. */
    public CharSequence loadLabel(android.content.pm.PackageManager p0) {
        if (nonLocalizedLabel != null) {
            return nonLocalizedLabel;
        }
        final ComponentInfo ci = componentInfo();
        if (labelRes != 0) {
            CharSequence label = resolvePackageName != null
                    ? p0.getText(resolvePackageName, labelRes, null) : null;
            if (label == null) {
                label = p0.getText(ci.packageName, labelRes, ci.applicationInfo);
            }
            if (label != null) {
                return label.toString().trim();
            }
        }
        final CharSequence label = ci.loadLabel(p0);
        return label != null ? label.toString().trim() : null;
    }
    /** The matched activity, service or provider. */
    private ComponentInfo componentInfo() {
        if (activityInfo != null) {
            return activityInfo;
        }
        if (serviceInfo != null) {
            return serviceInfo;
        }
        if (providerInfo != null) {
            return providerInfo;
        }
        throw new IllegalStateException("Missing ComponentInfo!");
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.ResolveInfo#writeToParcel(android.os.Parcel,int)");
    }
    public static class DisplayNameComparator implements java.util.Comparator<android.content.pm.ResolveInfo> {
        private final android.content.pm.PackageManager mPm;
        private final java.text.Collator mCollator = java.text.Collator.getInstance();

        /** Orders by label, ignoring case and accents (the component's name without one). */
        public DisplayNameComparator(android.content.pm.PackageManager p0) {
            mPm = p0;
            mCollator.setStrength(java.text.Collator.PRIMARY);
        }
        public final int compare(android.content.pm.ResolveInfo p0, android.content.pm.ResolveInfo p1) {
            return mCollator.compare(label(p0).toString(), label(p1).toString());
        }
        private CharSequence label(android.content.pm.ResolveInfo info) {
            CharSequence label = info.loadLabel(mPm);
            return label != null ? label : info.componentInfo().name;
        }
    }
}
