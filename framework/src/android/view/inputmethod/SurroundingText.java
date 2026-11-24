package android.view.inputmethod;

/** Text around the selection, with the selection and the text's offset in the editor. */
public final class SurroundingText implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.inputmethod.SurroundingText> CREATOR =
            new android.os.Parcelable.Creator<SurroundingText>() {
        @Override
        public SurroundingText createFromParcel(android.os.Parcel in) {
            final CharSequence text = android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(in);
            final int selectionHead = in.readInt();
            final int selectionEnd = in.readInt();
            final int offset = in.readInt();
            return new SurroundingText(text == null ? "" : text, selectionHead, selectionEnd,
                    offset);
        }

        @Override
        public SurroundingText[] newArray(int size) {
            return new SurroundingText[size];
        }
    };
    private final CharSequence mText;
    private final int mSelectionStart;
    private final int mSelectionEnd;
    private final int mOffset;

    public SurroundingText(CharSequence text, int selectionStart, int selectionEnd, int offset) {
        mText = java.util.Objects.requireNonNull(text).toString();
        mSelectionStart = selectionStart;
        mSelectionEnd = selectionEnd;
        mOffset = offset;
    }
    public int describeContents() {
        return 0;
    }
    public int getOffset() {
        return mOffset;
    }
    public int getSelectionEnd() {
        return mSelectionEnd;
    }
    public int getSelectionStart() {
        return mSelectionStart;
    }
    public CharSequence getText() {
        return mText;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        android.text.TextUtils.writeToParcel(mText, p0, p1);
        p0.writeInt(mSelectionStart);
        p0.writeInt(mSelectionEnd);
        p0.writeInt(mOffset);
    }
}
