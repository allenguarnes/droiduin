package android.app;

/**
 * Why a process of this app died. No exit records are kept here
 * ({@link ActivityManager#getHistoricalProcessExitReasons} is always empty), so instances only
 * come from a {@link android.os.Parcel}; there are no traces.
 */
public final class ApplicationExitInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.app.ApplicationExitInfo> CREATOR =
            new Creator<ApplicationExitInfo>() {
                public ApplicationExitInfo createFromParcel(android.os.Parcel in) {
                    ApplicationExitInfo i = new ApplicationExitInfo();
                    i.mPid = in.readInt();
                    i.mRealUid = in.readInt();
                    i.mPackageUid = in.readInt();
                    i.mDefiningUid = in.readInt();
                    i.mProcessName = in.readString();
                    i.mReason = in.readInt();
                    i.mStatus = in.readInt();
                    i.mImportance = in.readInt();
                    i.mPss = in.readLong();
                    i.mRss = in.readLong();
                    i.mTimestamp = in.readLong();
                    i.mDescription = in.readString();
                    i.mState = in.createByteArray();
                    return i;
                }
                public ApplicationExitInfo[] newArray(int size) {
                    return new ApplicationExitInfo[size];
                }
            };
    private int mDefiningUid;
    private String mDescription;
    private int mImportance;
    private int mPackageUid;
    private int mPid;
    private String mProcessName;
    private long mPss;
    private int mRealUid;
    private int mReason;
    private long mRss;
    private byte[] mState;
    private int mStatus;
    private long mTimestamp;
    public static final int REASON_ANR = 6;
    public static final int REASON_CRASH = 4;
    public static final int REASON_CRASH_NATIVE = 5;
    public static final int REASON_DEPENDENCY_DIED = 12;
    public static final int REASON_EXCESSIVE_RESOURCE_USAGE = 9;
    public static final int REASON_EXIT_SELF = 1;
    public static final int REASON_FREEZER = 14;
    public static final int REASON_INITIALIZATION_FAILURE = 7;
    public static final int REASON_LOW_MEMORY = 3;
    public static final int REASON_OTHER = 13;
    public static final int REASON_PACKAGE_STATE_CHANGE = 15;
    public static final int REASON_PACKAGE_UPDATED = 16;
    public static final int REASON_PERMISSION_CHANGE = 8;
    public static final int REASON_SIGNALED = 2;
    public static final int REASON_UNKNOWN = 0;
    public static final int REASON_USER_REQUESTED = 10;
    public static final int REASON_USER_STOPPED = 11;
    ApplicationExitInfo() {
    }
    public int describeContents() {
        return 0;
    }
    public int getDefiningUid() {
        return mDefiningUid;
    }
    public String getDescription() {
        return mDescription;
    }
    public int getImportance() {
        return mImportance;
    }
    public int getPackageUid() {
        return mPackageUid;
    }
    public int getPid() {
        return mPid;
    }
    public String getProcessName() {
        return mProcessName;
    }
    public byte[] getProcessStateSummary() {
        return mState;
    }
    public long getPss() {
        return mPss;
    }
    public int getRealUid() {
        return mRealUid;
    }
    public int getReason() {
        return mReason;
    }
    public long getRss() {
        return mRss;
    }
    public int getStatus() {
        return mStatus;
    }
    public long getTimestamp() {
        return mTimestamp;
    }
    public java.io.InputStream getTraceInputStream() throws java.io.IOException {
        return null; // no traces are recorded
    }
    public android.os.UserHandle getUserHandle() {
        return android.os.UserHandle.getUserHandleForUid(mRealUid);
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeInt(mPid);
        p0.writeInt(mRealUid);
        p0.writeInt(mPackageUid);
        p0.writeInt(mDefiningUid);
        p0.writeString(mProcessName);
        p0.writeInt(mReason);
        p0.writeInt(mStatus);
        p0.writeInt(mImportance);
        p0.writeLong(mPss);
        p0.writeLong(mRss);
        p0.writeLong(mTimestamp);
        p0.writeString(mDescription);
        p0.writeByteArray(mState);
    }
}
