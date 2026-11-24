package android.view.inputmethod;

/** What an input method asks of {@link ExtractedText}; AOSP's parcel layout. */
public class ExtractedTextRequest implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.inputmethod.ExtractedTextRequest> CREATOR =
            new android.os.Parcelable.Creator<ExtractedTextRequest>() {
        @Override
        public ExtractedTextRequest createFromParcel(android.os.Parcel in) {
            ExtractedTextRequest res = new ExtractedTextRequest();
            res.token = in.readInt();
            res.flags = in.readInt();
            res.hintMaxLines = in.readInt();
            res.hintMaxChars = in.readInt();
            return res;
        }

        @Override
        public ExtractedTextRequest[] newArray(int size) {
            return new ExtractedTextRequest[size];
        }
    };
    public int flags;
    public int hintMaxChars;
    public int hintMaxLines;
    public int token;
    public ExtractedTextRequest() {
    }
    public int describeContents() {
        return 0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeInt(token);
        p0.writeInt(flags);
        p0.writeInt(hintMaxLines);
        p0.writeInt(hintMaxChars);
    }
}
