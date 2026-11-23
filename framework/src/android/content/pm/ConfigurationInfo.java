package android.content.pm;

/** The device's input hardware and OpenGL ES version, as apps may require them. */
public class ConfigurationInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.ConfigurationInfo> CREATOR =
            new android.os.Parcelable.Creator<ConfigurationInfo>() {
                @Override
                public ConfigurationInfo createFromParcel(android.os.Parcel source) {
                    ConfigurationInfo info = new ConfigurationInfo();
                    info.reqTouchScreen = source.readInt();
                    info.reqKeyboardType = source.readInt();
                    info.reqNavigation = source.readInt();
                    info.reqInputFeatures = source.readInt();
                    info.reqGlEsVersion = source.readInt();
                    return info;
                }

                @Override
                public ConfigurationInfo[] newArray(int size) {
                    return new ConfigurationInfo[size];
                }
            };
    public static final int GL_ES_VERSION_UNDEFINED = 0;
    public static final int INPUT_FEATURE_FIVE_WAY_NAV = 2;
    public static final int INPUT_FEATURE_HARD_KEYBOARD = 1;
    public int reqGlEsVersion;
    public int reqInputFeatures;
    public int reqKeyboardType;
    public int reqNavigation;
    public int reqTouchScreen;

    public ConfigurationInfo() {
    }

    public ConfigurationInfo(android.content.pm.ConfigurationInfo p0) {
        reqTouchScreen = p0.reqTouchScreen;
        reqKeyboardType = p0.reqKeyboardType;
        reqNavigation = p0.reqNavigation;
        reqInputFeatures = p0.reqInputFeatures;
        reqGlEsVersion = p0.reqGlEsVersion;
    }

    public int describeContents() {
        return 0;
    }

    /** {@code major.minor} of {@link #reqGlEsVersion} (major in the upper 16 bits). */
    public String getGlEsVersion() {
        int major = (reqGlEsVersion & 0xffff0000) >> 16;
        int minor = reqGlEsVersion & 0x0000ffff;
        return major + "." + minor;
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeInt(reqTouchScreen);
        p0.writeInt(reqKeyboardType);
        p0.writeInt(reqNavigation);
        p0.writeInt(reqInputFeatures);
        p0.writeInt(reqGlEsVersion);
    }

    @Override
    public String toString() {
        return "ConfigurationInfo{" + Integer.toHexString(System.identityHashCode(this))
                + " touchscreen = " + reqTouchScreen + " inputMethod = " + reqKeyboardType
                + " navigation = " + reqNavigation + " reqInputFeatures = " + reqInputFeatures
                + " reqGlEsVersion = 0x" + Integer.toHexString(reqGlEsVersion) + "}";
    }
}
