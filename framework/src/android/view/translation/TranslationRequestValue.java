package android.view.translation;

/** One value to translate: text. */
public final class TranslationRequestValue implements android.os.Parcelable {
    private final CharSequence mText;

    TranslationRequestValue(CharSequence text) {
        mText = text;
    }

    public static TranslationRequestValue forText(CharSequence text) {
        return new TranslationRequestValue(java.util.Objects.requireNonNull(text, "text cannot be null"));
    }

    public CharSequence getText() {
        return mText;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof TranslationRequestValue other && java.util.Objects.equals(mText, other.mText);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hashCode(mText);
    }

    @Override
    public String toString() {
        return "TranslationRequestValue { text = " + mText + " }";
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(android.os.Parcel parcel, int flags) {
        android.text.TextUtils.writeToParcel(mText, parcel, flags);
    }

    public static final android.os.Parcelable.Creator<TranslationRequestValue> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public TranslationRequestValue createFromParcel(android.os.Parcel parcel) {
                    return new TranslationRequestValue(
                            android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(parcel));
                }

                @Override
                public TranslationRequestValue[] newArray(int size) {
                    return new TranslationRequestValue[size];
                }
            };
}
