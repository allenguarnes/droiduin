package android.view.inputmethod;

/** Text around the selection, with the selection and the text's offset in the editor. */
public final class SurroundingText implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.view.inputmethod.SurroundingText> CREATOR = null;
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
        throw new droiduin.NotImplemented("android.view.inputmethod.SurroundingText#writeToParcel(android.os.Parcel,int)");
    }
}
