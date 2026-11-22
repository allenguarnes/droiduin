package android.content.pm;

/** An app component (activity, service, provider, receiver): plain data. */
public class ComponentInfo extends android.content.pm.PackageItemInfo {
    public android.content.pm.ApplicationInfo applicationInfo;
    public String[] attributionTags;
    public int descriptionRes;
    public boolean directBootAware;
    public boolean enabled = true;
    public boolean exported;
    public String processName;
    public String splitName;
    public ComponentInfo() {

    }
    public ComponentInfo(android.content.pm.ComponentInfo p0) {
        super(p0);
        applicationInfo = p0.applicationInfo;
        attributionTags = p0.attributionTags;
        descriptionRes = p0.descriptionRes;
        directBootAware = p0.directBootAware;
        enabled = p0.enabled;
        exported = p0.exported;
        processName = p0.processName;
        splitName = p0.splitName;
    }
    protected ComponentInfo(android.os.Parcel p0) {
        throw new droiduin.NotImplemented("android.content.pm.ComponentInfo#<init>(android.os.Parcel)");
    }
    public final int getBannerResource() {
        return banner != 0 ? banner : applicationInfo != null ? applicationInfo.banner : 0;
    }
    public final int getIconResource() {
        return icon != 0 ? icon : applicationInfo != null ? applicationInfo.icon : 0;
    }
    public final int getLogoResource() {
        return logo != 0 ? logo : applicationInfo != null ? applicationInfo.logo : 0;
    }
    public boolean isEnabled() {
        return enabled && (applicationInfo == null || applicationInfo.enabled);
    }
}
