package android.content.pm;

/** Base of package component descriptions: plain data. Labels and icons do not load yet. */
public class PackageItemInfo {
    public int banner;
    public int icon;
    public boolean isArchived;
    public int labelRes;
    public int logo;
    public android.os.Bundle metaData;
    public String name;
    public CharSequence nonLocalizedLabel;
    public String packageName;
    public PackageItemInfo() {
    }
    public PackageItemInfo(android.content.pm.PackageItemInfo p0) {
        name = p0.name;
        nonLocalizedLabel = p0.nonLocalizedLabel;
        labelRes = p0.labelRes;
        icon = p0.icon;
        banner = p0.banner;
        logo = p0.logo;
        metaData = p0.metaData;
        packageName = p0.packageName;
        isArchived = p0.isArchived;
    }
    protected PackageItemInfo(android.os.Parcel p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageItemInfo#<init>(android.os.Parcel)");
    }
    protected void dumpBack(android.util.Printer p0, String p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageItemInfo#dumpBack(android.util.Printer,java.lang.String)");
    }
    protected void dumpFront(android.util.Printer p0, String p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageItemInfo#dumpFront(android.util.Printer,java.lang.String)");
    }
    public android.graphics.drawable.Drawable loadBanner(android.content.pm.PackageManager p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageItemInfo#loadBanner(android.content.pm.PackageManager)");
    }
    public android.graphics.drawable.Drawable loadIcon(android.content.pm.PackageManager p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageItemInfo#loadIcon(android.content.pm.PackageManager)");
    }
    public CharSequence loadLabel(android.content.pm.PackageManager p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageItemInfo#loadLabel(android.content.pm.PackageManager)");
    }
    public android.graphics.drawable.Drawable loadLogo(android.content.pm.PackageManager p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageItemInfo#loadLogo(android.content.pm.PackageManager)");
    }
    public android.graphics.drawable.Drawable loadUnbadgedIcon(android.content.pm.PackageManager p0) {
        throw new droiduin.NotImplemented("android.content.pm.PackageItemInfo#loadUnbadgedIcon(android.content.pm.PackageManager)");
    }
    public android.content.res.XmlResourceParser loadXmlMetaData(android.content.pm.PackageManager p0, String p1) {
        // AOSP: the XML resource a <meta-data android:resource> names.
        if (metaData == null) {
            return null;
        }
        int resid = metaData.getInt(p1);
        return resid != 0 ? p0.getXml(packageName, resid, null) : null;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageItemInfo#writeToParcel(android.os.Parcel,int)");
    }
    public static class DisplayNameComparator implements java.util.Comparator<android.content.pm.PackageItemInfo> {
        public DisplayNameComparator(android.content.pm.PackageManager p0) {
            throw new droiduin.NotImplemented("android.content.pm.PackageItemInfo.DisplayNameComparator#<init>(android.content.pm.PackageManager)");
        }
        public final int compare(android.content.pm.PackageItemInfo p0, android.content.pm.PackageItemInfo p1) {
            throw new droiduin.NotImplemented("android.content.pm.PackageItemInfo.DisplayNameComparator#compare(android.content.pm.PackageItemInfo,android.content.pm.PackageItemInfo)");
        }
    }
}
