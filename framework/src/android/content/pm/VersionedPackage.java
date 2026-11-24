package android.content.pm;

/** A package name with a version code. */
public final class VersionedPackage implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.VersionedPackage> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public VersionedPackage createFromParcel(android.os.Parcel in) {
                    return new VersionedPackage(in.readString(), in.readLong());
                }

                @Override
                public VersionedPackage[] newArray(int size) {
                    return new VersionedPackage[size];
                }
            };

    private final String mPackageName;
    private final long mVersionCode;

    public VersionedPackage(String p0, int p1) {
        this(p0, (long) p1);
    }
    public VersionedPackage(String p0, long p1) {
        mPackageName = p0;
        mVersionCode = p1;
    }
    public int describeContents() {
        return 0;
    }
    public long getLongVersionCode() {
        return mVersionCode;
    }
    public String getPackageName() {
        return mPackageName;
    }
    @Deprecated public int getVersionCode() {
        return (int) mVersionCode;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(mPackageName);
        p0.writeLong(mVersionCode);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof VersionedPackage v && mVersionCode == v.mVersionCode
                && java.util.Objects.equals(mPackageName, v.mPackageName);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(mPackageName, mVersionCode);
    }

    @Override
    public String toString() {
        return "VersionedPackage[" + mPackageName + "/" + mVersionCode + "]";
    }
}
