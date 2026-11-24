package android.content.pm;

/**
 * Who installed a package: the app whose PackageInstaller session installed it (also as the
 * initiating app), or nobody for an app installed from the command line (AOSP answers null
 * for adb installs too). Originating and update-owner apps are never known; signing info is
 * not recorded.
 */
public final class InstallSourceInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.InstallSourceInfo> CREATOR = null;
    private final String mInstaller;

    InstallSourceInfo() {
        this(null);
    }

    private InstallSourceInfo(String installer) {
        mInstaller = installer;
    }

    /** The source info for a package its installer app (or null) installed. */
    @droiduin.Internal
    public static InstallSourceInfo of(String installer) {
        return new InstallSourceInfo(installer);
    }

    public int describeContents() {
        return 0;
    }
    public String getInitiatingPackageName() {
        return mInstaller;
    }
    public android.content.pm.SigningInfo getInitiatingPackageSigningInfo() {
        return null;
    }
    public String getInstallingPackageName() {
        return mInstaller;
    }
    public String getOriginatingPackageName() {
        return null;
    }
    public int getPackageSource() {
        return PackageInstaller.PACKAGE_SOURCE_UNSPECIFIED;
    }
    public String getUpdateOwnerPackageName() {
        return null;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(mInstaller);
    }
}
