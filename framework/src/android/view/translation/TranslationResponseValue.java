package android.view.translation;

/** One translated value: a status, the text, its transliteration and extras. */
public final class TranslationResponseValue implements android.os.Parcelable {
    public static final String EXTRA_DEFINITIONS = "android.view.translation.extra.DEFINITIONS";
    public static final int STATUS_ERROR = 1;
    public static final int STATUS_SUCCESS = 0;

    private final int mStatusCode;
    private final CharSequence mText;
    private final android.os.Bundle mExtras;
    private final CharSequence mTransliteration;

    TranslationResponseValue(int statusCode, CharSequence text, android.os.Bundle extras,
            CharSequence transliteration) {
        if (statusCode != STATUS_SUCCESS && statusCode != STATUS_ERROR) {
            throw new IllegalArgumentException("statusCode was " + statusCode
                    + " but must be one of: STATUS_SUCCESS(0), STATUS_ERROR(1)");
        }
        mStatusCode = statusCode;
        mText = text;
        mExtras = java.util.Objects.requireNonNull(extras);
        mTransliteration = transliteration;
    }

    public static TranslationResponseValue forError() {
        return new Builder(STATUS_ERROR).build();
    }

    public android.os.Bundle getExtras() {
        return mExtras;
    }

    public int getStatusCode() {
        return mStatusCode;
    }

    public CharSequence getText() {
        return mText;
    }

    public CharSequence getTransliteration() {
        return mTransliteration;
    }

    @Override
    public String toString() {
        return "TranslationResponseValue { statusCode = " + mStatusCode + ", text = " + mText
                + ", extras = " + mExtras + ", transliteration = " + mTransliteration + " }";
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(android.os.Parcel parcel, int flags) {
        parcel.writeInt(mStatusCode);
        parcel.writeInt(mText != null ? 1 : 0);
        if (mText != null) {
            android.text.TextUtils.writeToParcel(mText, parcel, flags);
        }
        parcel.writeBundle(mExtras);
        parcel.writeInt(mTransliteration != null ? 1 : 0);
        if (mTransliteration != null) {
            android.text.TextUtils.writeToParcel(mTransliteration, parcel, flags);
        }
    }

    private static CharSequence readText(android.os.Parcel parcel) {
        return parcel.readInt() != 0
                ? android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(parcel) : null;
    }

    public static final android.os.Parcelable.Creator<TranslationResponseValue> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public TranslationResponseValue createFromParcel(android.os.Parcel parcel) {
                    int status = parcel.readInt();
                    CharSequence text = readText(parcel);
                    android.os.Bundle extras = parcel.readBundle();
                    return new TranslationResponseValue(status, text, extras, readText(parcel));
                }

                @Override
                public TranslationResponseValue[] newArray(int size) {
                    return new TranslationResponseValue[size];
                }
            };

    public static final class Builder {
        private final int mStatusCode;
        private CharSequence mText;
        private android.os.Bundle mExtras;
        private CharSequence mTransliteration;
        private boolean mBuilt;

        public Builder(int statusCode) {
            mStatusCode = statusCode;
        }

        public TranslationResponseValue build() {
            check();
            mBuilt = true;
            return new TranslationResponseValue(mStatusCode, mText,
                    mExtras != null ? mExtras : android.os.Bundle.EMPTY, mTransliteration);
        }

        public Builder setExtras(android.os.Bundle value) {
            check();
            mExtras = value;
            return this;
        }

        public Builder setText(CharSequence value) {
            check();
            mText = value;
            return this;
        }

        public Builder setTransliteration(CharSequence value) {
            check();
            mTransliteration = value;
            return this;
        }

        private void check() {
            if (mBuilt) {
                throw new IllegalStateException(
                        "This Builder should not be reused. Use a new Builder instance instead");
            }
        }
    }
}
