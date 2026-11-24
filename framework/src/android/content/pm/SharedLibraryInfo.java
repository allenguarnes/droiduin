package android.content.pm;

/**
 * A shared library the device offers. Droiduin has only built-in ones: the optional
 * {@code <uses-library>} jars shipped beside framework.jar, declared by the platform package
 * {@code android}, as AOSP's SystemConfig declares them.
 */
public final class SharedLibraryInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.SharedLibraryInfo> CREATOR = null;
    public static final int TYPE_BUILTIN = 0;
    public static final int TYPE_DYNAMIC = 1;
    public static final int TYPE_SDK_PACKAGE = 3;
    public static final int TYPE_STATIC = 2;
    public static final int VERSION_UNDEFINED = -1;

    private final String mName;

    SharedLibraryInfo() {
        this(null);
    }

    @droiduin.Internal
    public SharedLibraryInfo(String builtinName) {
        mName = builtinName;
    }

    public int describeContents() {
        return 0;
    }
    public java.util.List<java.lang.String> getCertDigests() {
        return java.util.Collections.emptyList();
    }
    public android.content.pm.VersionedPackage getDeclaringPackage() {
        return new VersionedPackage("android", 0L);
    }
    public java.util.List<android.content.pm.VersionedPackage> getDependentPackages() {
        return java.util.Collections.emptyList();
    }
    public long getLongVersion() {
        return VERSION_UNDEFINED;
    }
    public String getName() {
        return mName;
    }
    public java.util.List<android.content.pm.VersionedPackage> getOptionalDependentPackages() {
        return java.util.Collections.emptyList();
    }
    public int getType() {
        return TYPE_BUILTIN;
    }
    @Deprecated public int getVersion() {
        return VERSION_UNDEFINED;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.content.pm.SharedLibraryInfo#writeToParcel(android.os.Parcel,int)");
    }

    @Override
    public String toString() {
        return "SharedLibraryInfo{name:" + mName + ", type:builtin, version:-1}";
    }
}
