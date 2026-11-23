package android.content;

/**
 * A URI the app kept with {@code ContentResolver.takePersistableUriPermission}
 * ({@code droiduin.app.HostDocuments}). Not parcelable here: nothing crosses processes.
 */
public final class UriPermission implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.UriPermission> CREATOR = null;
    public static final long INVALID_TIME = -9223372036854775808L;

    private final android.net.Uri mUri;
    private final int mModeFlags;
    private final long mPersistedTime;

    UriPermission() {
        this(null, 0, INVALID_TIME);
    }

    /** A kept {@code uri} with its {@code Intent.FLAG_GRANT_*_URI_PERMISSION} flags. */
    @droiduin.Internal
    public UriPermission(android.net.Uri uri, int modeFlags, long persistedTime) {
        mUri = uri;
        mModeFlags = modeFlags;
        mPersistedTime = persistedTime;
    }
    public int describeContents() {
        return 0;
    }
    public long getPersistedTime() {
        return mPersistedTime;
    }
    public android.net.Uri getUri() {
        return mUri;
    }
    public boolean isReadPermission() {
        return (mModeFlags & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0;
    }
    public boolean isWritePermission() {
        return (mModeFlags & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != 0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.content.UriPermission#writeToParcel(android.os.Parcel,int)");
    }
    @Override
    public String toString() {
        return "UriPermission {uri=" + mUri + ", modeFlags=" + mModeFlags + ", persistedTime="
                + mPersistedTime + "}";
    }
}
