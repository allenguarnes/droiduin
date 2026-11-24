package android.view.inputmethod;

/**
 * Rich content (an image, a GIF) an input method commits. The input method shares the app's
 * process and file access here, so there is no URI permission to grant or release.
 */
public final class InputContentInfo implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.inputmethod.InputContentInfo> CREATOR =
            new android.os.Parcelable.Creator<InputContentInfo>() {
        @Override
        public InputContentInfo createFromParcel(android.os.Parcel in) {
            final android.net.Uri contentUri = android.net.Uri.CREATOR.createFromParcel(in);
            final android.content.ClipDescription description =
                    android.content.ClipDescription.CREATOR.createFromParcel(in);
            final android.net.Uri linkUri = in.readInt() != 0
                    ? android.net.Uri.CREATOR.createFromParcel(in) : null;
            return new InputContentInfo(contentUri, description, linkUri);
        }

        @Override
        public InputContentInfo[] newArray(int size) {
            return new InputContentInfo[size];
        }
    };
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
        mContentUri.writeToParcel(p0, p1);
        mDescription.writeToParcel(p0, p1);
        if (mLinkUri != null) {
            p0.writeInt(1);
            mLinkUri.writeToParcel(p0, p1);
        } else {
            p0.writeInt(0);
        }
    }

    private static final class InvalidParameterException extends IllegalArgumentException {
        InvalidParameterException(String message) {
            super(message);
        }
    }
}
