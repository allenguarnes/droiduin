package android.app.usage;

/** An app's storage use: code, data (including cache) and cache bytes. */
public final class StorageStats implements android.os.Parcelable {
    public static final int APP_DATA_TYPE_FILE_TYPE_APK = 3;
    public static final int APP_DATA_TYPE_FILE_TYPE_CURRENT_PROFILE = 2;
    public static final int APP_DATA_TYPE_FILE_TYPE_DEXOPT_ARTIFACT = 0;
    public static final int APP_DATA_TYPE_FILE_TYPE_DM = 4;
    public static final int APP_DATA_TYPE_FILE_TYPE_REFERENCE_PROFILE = 1;
    public static final int APP_DATA_TYPE_LIB = 5;
    public static final android.os.Parcelable.Creator<android.app.usage.StorageStats> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public StorageStats createFromParcel(android.os.Parcel in) {
                    return new StorageStats(in.readLong(), in.readLong(), in.readLong(),
                            in.readLong());
                }

                @Override
                public StorageStats[] newArray(int size) {
                    return new StorageStats[size];
                }
            };

    private final long mCodeBytes;
    private final long mDataBytes;
    private final long mCacheBytes;
    private final long mExternalCacheBytes;

    StorageStats(long codeBytes, long dataBytes, long cacheBytes, long externalCacheBytes) {
        mCodeBytes = codeBytes;
        mDataBytes = dataBytes;
        mCacheBytes = cacheBytes;
        mExternalCacheBytes = externalCacheBytes;
    }

    public int describeContents() {
        return 0;
    }
    public long getAppBytes() {
        return mCodeBytes;
    }
    /** Only the APK is known: the other types have no files here. */
    public long getAppBytesByDataType(int p0) {
        return p0 == APP_DATA_TYPE_FILE_TYPE_APK ? mCodeBytes : 0;
    }
    public long getCacheBytes() {
        return mCacheBytes;
    }
    public long getDataBytes() {
        return mDataBytes;
    }
    public long getExternalCacheBytes() {
        return mExternalCacheBytes;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeLong(mCodeBytes);
        p0.writeLong(mDataBytes);
        p0.writeLong(mCacheBytes);
        p0.writeLong(mExternalCacheBytes);
    }
}
