package android.view.inputmethod;

/** Text an editor hands an input method's extract view; AOSP's parcel layout. */
public class ExtractedText implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.inputmethod.ExtractedText> CREATOR =
            new android.os.Parcelable.Creator<ExtractedText>() {
        @Override
        public ExtractedText createFromParcel(android.os.Parcel in) {
            ExtractedText res = new ExtractedText();
            res.text = android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
            res.startOffset = in.readInt();
            res.partialStartOffset = in.readInt();
            res.partialEndOffset = in.readInt();
            res.selectionStart = in.readInt();
            res.selectionEnd = in.readInt();
            res.flags = in.readInt();
            res.hint = android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
            return res;
        }

        @Override
        public ExtractedText[] newArray(int size) {
            return new ExtractedText[size];
        }
    };
    public static final int FLAG_SELECTING = 2;
    public static final int FLAG_SINGLE_LINE = 1;
    public int flags;
    public CharSequence hint;
    public int partialEndOffset;
    public int partialStartOffset;
    public int selectionEnd;
    public int selectionStart;
    public int startOffset;
    public CharSequence text;
    public ExtractedText() {
    }
    public int describeContents() {
        return 0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        android.text.TextUtils.writeToParcel(text, p0, p1);
        p0.writeInt(startOffset);
        p0.writeInt(partialStartOffset);
        p0.writeInt(partialEndOffset);
        p0.writeInt(selectionStart);
        p0.writeInt(selectionEnd);
        p0.writeInt(flags);
        android.text.TextUtils.writeToParcel(hint, p0, p1);
    }
}
