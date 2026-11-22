package android.os;

/**
 * An Android user. Droiduin runs every app as user 0 (the system user, uid
 * {@link Process#FIRST_APPLICATION_UID}); the hidden {@code myUserId}/{@code of}/
 * {@code getIdentifier}/{@code SYSTEM}/{@code CURRENT} members exist because apps and
 * libraries reach them by reflection. Uids map to users as on Android (uid / 100000).
 */
public final class UserHandle implements android.os.Parcelable {
    private static final int PER_USER_RANGE = 100000;
    @droiduin.Internal
    public static final int USER_SYSTEM = 0;
    @droiduin.Internal
    public static final int USER_CURRENT = -2;
    @droiduin.Internal
    public static final UserHandle SYSTEM = new UserHandle(USER_SYSTEM);
    @droiduin.Internal
    public static final UserHandle CURRENT = new UserHandle(USER_CURRENT);

    public static final android.os.Parcelable.Creator<android.os.UserHandle> CREATOR =
            new Parcelable.Creator<UserHandle>() {
                @Override
                public UserHandle createFromParcel(Parcel in) {
                    return of(in.readInt());
                }

                @Override
                public UserHandle[] newArray(int size) {
                    return new UserHandle[size];
                }
            };

    private final int mHandle;

    private UserHandle(int handle) {
        mHandle = handle;
    }
    public UserHandle(android.os.Parcel in) {
        mHandle = in.readInt();
    }

    @droiduin.Internal
    public static UserHandle of(int userId) {
        return userId == USER_SYSTEM ? SYSTEM : userId == USER_CURRENT ? CURRENT
                : new UserHandle(userId);
    }
    @droiduin.Internal
    public static int myUserId() {
        return getUserId(Process.myUid());
    }
    @droiduin.Internal
    public static int getUserId(int uid) {
        return uid / PER_USER_RANGE;
    }
    @droiduin.Internal
    public int getIdentifier() {
        return mHandle;
    }
    public int describeContents() {
        return 0;
    }
    public static android.os.UserHandle getUserHandleForUid(int uid) {
        return of(getUserId(uid));
    }
    public static android.os.UserHandle readFromParcel(android.os.Parcel in) {
        int h = in.readInt();
        return h != -10000 ? of(h) : null;
    }
    public void writeToParcel(android.os.Parcel out, int flags) {
        out.writeInt(mHandle);
    }
    public static void writeToParcel(android.os.UserHandle h, android.os.Parcel out) {
        out.writeInt(h != null ? h.mHandle : -10000);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof UserHandle other && other.mHandle == mHandle;
    }

    @Override
    public int hashCode() {
        return mHandle;
    }

    @Override
    public String toString() {
        return "UserHandle{" + mHandle + "}";
    }
}
