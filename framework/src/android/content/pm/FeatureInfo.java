package android.content.pm;

/**
 * A hardware or software feature of the device (by name), or the OpenGL ES version it
 * supports (no name, {@link #reqGlEsVersion}).
 */
public class FeatureInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.FeatureInfo> CREATOR =
            new android.os.Parcelable.Creator<FeatureInfo>() {
                @Override
                public FeatureInfo createFromParcel(android.os.Parcel source) {
                    FeatureInfo info = new FeatureInfo();
                    info.name = source.readString();
                    info.version = source.readInt();
                    info.reqGlEsVersion = source.readInt();
                    info.flags = source.readInt();
                    return info;
                }

                @Override
                public FeatureInfo[] newArray(int size) {
                    return new FeatureInfo[size];
                }
            };
    public static final int FLAG_REQUIRED = 1;
    public static final int GL_ES_VERSION_UNDEFINED = 0;
    public int flags;
    public String name;
    public int reqGlEsVersion;
    public int version;

    public FeatureInfo() {
    }

    public FeatureInfo(android.content.pm.FeatureInfo orig) {
        name = orig.name;
        version = orig.version;
        reqGlEsVersion = orig.reqGlEsVersion;
        flags = orig.flags;
    }

    public int describeContents() {
        return 0;
    }

    /** {@code major.minor} of {@link #reqGlEsVersion} (major in the upper 16 bits). */
    public String getGlEsVersion() {
        int major = ((reqGlEsVersion & 0xffff0000) >> 16);
        int minor = reqGlEsVersion & 0x0000ffff;
        return String.valueOf(major) + "." + String.valueOf(minor);
    }

    public void writeToParcel(android.os.Parcel dest, int flags) {
        dest.writeString(name);
        dest.writeInt(version);
        dest.writeInt(reqGlEsVersion);
        dest.writeInt(this.flags);
    }

    @Override
    public String toString() {
        if (name != null) {
            return "FeatureInfo{" + Integer.toHexString(System.identityHashCode(this)) + " "
                    + name + " v=" + version + " fl=0x" + Integer.toHexString(flags) + "}";
        }
        return "FeatureInfo{" + Integer.toHexString(System.identityHashCode(this)) + " glEsVers="
                + getGlEsVersion() + " fl=0x" + Integer.toHexString(flags) + "}";
    }
}
