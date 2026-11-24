package android.os;

/** The outcome of a profiling request (AOSP's value class; see {@link ProfilingManager}). */
public final class ProfilingResult implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.ProfilingResult> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public ProfilingResult createFromParcel(android.os.Parcel in) {
                    return new ProfilingResult(in.readInt(), in.readString(), in.readString(),
                            in.readString(), in.readInt());
                }

                @Override
                public ProfilingResult[] newArray(int size) {
                    return new ProfilingResult[size];
                }
            };
    public static final int ERROR_FAILED_EXECUTING = 4;
    public static final int ERROR_FAILED_INVALID_REQUEST = 7;
    public static final int ERROR_FAILED_NO_DISK_SPACE = 6;
    public static final int ERROR_FAILED_POST_PROCESSING = 5;
    public static final int ERROR_FAILED_PROFILING_IN_PROGRESS = 3;
    public static final int ERROR_FAILED_RATE_LIMIT_PROCESS = 2;
    public static final int ERROR_FAILED_RATE_LIMIT_SYSTEM = 1;
    public static final int ERROR_NONE = 0;
    public static final int ERROR_UNKNOWN = 8;

    private final int mErrorCode;
    private final String mResultFilePath;
    private final String mTag;
    private final String mErrorMessage;
    private final int mTriggerType;

    ProfilingResult(int errorCode, String resultFilePath, String tag, String errorMessage,
            int triggerType) {
        mErrorCode = errorCode;
        mResultFilePath = resultFilePath;
        mTag = tag;
        mErrorMessage = errorMessage;
        mTriggerType = triggerType;
    }

    public int describeContents() {
        return 0;
    }

    public int getErrorCode() {
        return mErrorCode;
    }

    public String getErrorMessage() {
        return mErrorMessage;
    }

    public String getResultFilePath() {
        return mResultFilePath;
    }

    public String getTag() {
        return mTag;
    }

    public int getTriggerType() {
        return mTriggerType;
    }

    public void writeToParcel(android.os.Parcel out, int flags) {
        out.writeInt(mErrorCode);
        out.writeString(mResultFilePath);
        out.writeString(mTag);
        out.writeString(mErrorMessage);
        out.writeInt(mTriggerType);
    }
}
