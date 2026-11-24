package android.view.contentcapture;

/** A content capture session's id: a number, unique in the process. */
public final class ContentCaptureSessionId implements android.os.Parcelable {
    private final int mValue;

    ContentCaptureSessionId(int value) {
        mValue = value;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(android.os.Parcel parcel, int flags) {
        parcel.writeInt(mValue);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ContentCaptureSessionId other && other.mValue == mValue;
    }

    @Override
    public int hashCode() {
        return Integer.hashCode(mValue);
    }

    @Override
    public String toString() {
        return Integer.toString(mValue);
    }

    public static final android.os.Parcelable.Creator<ContentCaptureSessionId> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public ContentCaptureSessionId createFromParcel(android.os.Parcel parcel) {
                    return new ContentCaptureSessionId(parcel.readInt());
                }

                @Override
                public ContentCaptureSessionId[] newArray(int size) {
                    return new ContentCaptureSessionId[size];
                }
            };
}
