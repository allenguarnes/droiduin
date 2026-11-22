package android.content.pm;

/** A permission's description; the package manager fills name, package and protection. */
public class PermissionInfo extends android.content.pm.PackageItemInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.PermissionInfo> CREATOR = null;
    public static final int FLAG_COSTS_MONEY = 1;
    public static final int FLAG_HARD_RESTRICTED = 4;
    public static final int FLAG_IMMUTABLY_RESTRICTED = 16;
    public static final int FLAG_INSTALLED = 1073741824;
    public static final int FLAG_SOFT_RESTRICTED = 8;
    public static final int PROTECTION_DANGEROUS = 1;
    public static final int PROTECTION_FLAG_APPOP = 64;
    public static final int PROTECTION_FLAG_DEVELOPMENT = 32;
    public static final int PROTECTION_FLAG_INSTALLER = 256;
    public static final int PROTECTION_FLAG_INSTANT = 4096;
    public static final int PROTECTION_FLAG_PRE23 = 128;
    public static final int PROTECTION_FLAG_PREINSTALLED = 1024;
    public static final int PROTECTION_FLAG_PRIVILEGED = 16;
    public static final int PROTECTION_FLAG_RUNTIME_ONLY = 8192;
    public static final int PROTECTION_FLAG_SETUP = 2048;
    @Deprecated public static final int PROTECTION_FLAG_SYSTEM = 16;
    public static final int PROTECTION_FLAG_VERIFIER = 512;
    public static final int PROTECTION_INTERNAL = 4;
    @Deprecated public static final int PROTECTION_MASK_BASE = 15;
    @Deprecated public static final int PROTECTION_MASK_FLAGS = 65520;
    public static final int PROTECTION_NORMAL = 0;
    public static final int PROTECTION_SIGNATURE = 2;
    @Deprecated public static final int PROTECTION_SIGNATURE_OR_SYSTEM = 3;
    public int descriptionRes;
    public int flags;
    public String group;
    public CharSequence nonLocalizedDescription;
    @Deprecated public int protectionLevel;
    @Deprecated public PermissionInfo() {
    }
    @Deprecated public PermissionInfo(android.content.pm.PermissionInfo orig) {
        super(orig);
        protectionLevel = orig.protectionLevel;
        flags = orig.flags;
        group = orig.group;
        descriptionRes = orig.descriptionRes;
        nonLocalizedDescription = orig.nonLocalizedDescription;
    }
    public int describeContents() {
        return 0;
    }
    public int getProtection() {
        return protectionLevel & PROTECTION_MASK_BASE;
    }
    public int getProtectionFlags() {
        return protectionLevel & ~PROTECTION_MASK_BASE;
    }
    public CharSequence loadDescription(android.content.pm.PackageManager pm) {
        if (nonLocalizedDescription != null) {
            return nonLocalizedDescription;
        }
        if (descriptionRes != 0) {
            CharSequence label = pm.getText(packageName, descriptionRes, null);
            if (label != null) {
                return label;
            }
        }
        return null;
    }
    @Override
    public String toString() {
        return "PermissionInfo{" + Integer.toHexString(System.identityHashCode(this)) + " "
                + name + "}";
    }
}
