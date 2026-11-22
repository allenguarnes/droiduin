package android.content.pm;

/** A launcher's view of a user profile: Droiduin has one, the full system user. */
public final class LauncherUserInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.LauncherUserInfo> CREATOR =
            new android.os.Parcelable.Creator<android.content.pm.LauncherUserInfo>() {
                @Override
                public LauncherUserInfo createFromParcel(android.os.Parcel source) {
                    return new LauncherUserInfo(source.readString(), source.readInt());
                }

                @Override
                public LauncherUserInfo[] newArray(int size) {
                    return new LauncherUserInfo[size];
                }
            };
    public static final String PRIVATE_SPACE_ENTRYPOINT_HIDDEN = "private_space_entrypoint_hidden";

    private final String mUserType;
    private final int mUserSerialNumber;

    LauncherUserInfo(String userType, int userSerialNumber) {
        mUserType = userType;
        mUserSerialNumber = userSerialNumber;
    }

    public int describeContents() {
        return 0;
    }

    /** No per-user configuration (AOSP sets one only for a private space). */
    public android.os.Bundle getUserConfig() {
        return new android.os.Bundle();
    }

    public int getUserSerialNumber() {
        return mUserSerialNumber;
    }

    public String getUserType() {
        return mUserType;
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(mUserType);
        p0.writeInt(mUserSerialNumber);
    }
}
