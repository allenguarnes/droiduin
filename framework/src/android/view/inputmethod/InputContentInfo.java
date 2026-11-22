package android.view.inputmethod;

/** Rich content (an image, a GIF) an input method commits; permissions are not managed here. */
public final class InputContentInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.inputmethod.InputContentInfo> CREATOR = null;
    private final android.net.Uri mContentUri;
    private final android.content.ClipDescription mDescription;
    private final android.net.Uri mLinkUri;

    public InputContentInfo(android.net.Uri p0, android.content.ClipDescription p1) {
        this(p0, p1, null);
    }
    public InputContentInfo(android.net.Uri p0, android.content.ClipDescription p1, android.net.Uri p2) {
        if (!"content".equals(p0.getScheme())) {
            throw new InvalidParameterException("contentUri must have content scheme");
        }
        mContentUri = p0;
        mDescription = java.util.Objects.requireNonNull(p1);
        mLinkUri = p2;
    }
    public int describeContents() {
        return 0;
    }
    public android.net.Uri getContentUri() {
        return mContentUri;
    }
    public android.content.ClipDescription getDescription() {
        return mDescription;
    }
    public android.net.Uri getLinkUri() {
        return mLinkUri;
    }
    public void releasePermission() {
    }
    public void requestPermission() {
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.view.inputmethod.InputContentInfo#writeToParcel(android.os.Parcel,int)");
    }

    private static final class InvalidParameterException extends IllegalArgumentException {
        InvalidParameterException(String message) {
            super(message);
        }
    }
}
