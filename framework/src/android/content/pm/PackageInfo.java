package android.content.pm;

/** What the package manager reports about an installed package: plain data. */
public class PackageInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.PackageInfo> CREATOR = null;
    public static final int INSTALL_LOCATION_AUTO = 0;
    public static final int INSTALL_LOCATION_INTERNAL_ONLY = 1;
    public static final int INSTALL_LOCATION_PREFER_EXTERNAL = 2;
    public static final int REQUESTED_PERMISSION_GRANTED = 2;
    public static final int REQUESTED_PERMISSION_IMPLICIT = 4;
    public static final int REQUESTED_PERMISSION_NEVER_FOR_LOCATION = 65536;
    public android.content.pm.ActivityInfo[] activities;
    public android.content.pm.ApplicationInfo applicationInfo;
    public android.content.pm.Attribution[] attributions;
    public int baseRevisionCode;
    public android.content.pm.ConfigurationInfo[] configPreferences;
    public android.content.pm.FeatureGroupInfo[] featureGroups;
    public long firstInstallTime;
    public int[] gids;
    public int installLocation;
    public android.content.pm.InstrumentationInfo[] instrumentation;
    public boolean isApex;
    public long lastUpdateTime;
    public String packageName;
    public android.content.pm.PermissionInfo[] permissions;
    public android.content.pm.ProviderInfo[] providers;
    public android.content.pm.ActivityInfo[] receivers;
    public android.content.pm.FeatureInfo[] reqFeatures;
    public String[] requestedPermissions;
    public int[] requestedPermissionsFlags;
    public android.content.pm.ServiceInfo[] services;
    public String sharedUserId;
    public int sharedUserLabel;
    @Deprecated public android.content.pm.Signature[] signatures;
    public android.content.pm.SigningInfo signingInfo;
    public String[] splitNames;
    public int[] splitRevisionCodes;
    @Deprecated public int versionCode;
    public String versionName;
    public PackageInfo() {
    }
    public int describeContents() {
        return 0;
    }
    public String getApexPackageName() {
        return null;
    }
    public long getArchiveTimeMillis() {
        return 0;
    }
    public long getLongVersionCode() {
        return ((long) mVersionCodeMajor << 32) | (versionCode & 0xffffffffL);
    }
    public void setLongVersionCode(long p0) {
        mVersionCodeMajor = (int) (p0 >>> 32);
        versionCode = (int) p0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.PackageInfo#writeToParcel(android.os.Parcel,int)");
    }

    private int mVersionCodeMajor;

    @Override
    public String toString() {
        return "PackageInfo{" + packageName + "}";
    }
}
