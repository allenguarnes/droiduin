package android.view.translation;

import android.view.autofill.AutofillId;

/** What to translate in one view: values by key ({@link #ID_TEXT} for its text). */
public final class ViewTranslationRequest implements android.os.Parcelable {
    public static final String ID_TEXT = "android:text";

    private final AutofillId mAutofillId;
    private final java.util.Map<String, TranslationRequestValue> mValues;

    ViewTranslationRequest(AutofillId autofillId,
            java.util.Map<String, TranslationRequestValue> values) {
        mAutofillId = java.util.Objects.requireNonNull(autofillId);
        mValues = values;
    }

    public AutofillId getAutofillId() {
        return mAutofillId;
    }

    public java.util.Set<String> getKeys() {
        return mValues.keySet();
    }

    public TranslationRequestValue getValue(String key) {
        java.util.Objects.requireNonNull(key, "key should not be null");
        if (!mValues.containsKey(key)) {
            throw new IllegalArgumentException("Request does not contain value for key=" + key);
        }
        return mValues.get(key);
    }

    @Override
    public String toString() {
        return "ViewTranslationRequest { autofillId = " + mAutofillId
                + ", translationRequestValues = " + mValues + " }";
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(android.os.Parcel parcel, int flags) {
        mAutofillId.writeToParcel(parcel, flags);
        parcel.writeInt(mValues.size());
        for (java.util.Map.Entry<String, TranslationRequestValue> e : mValues.entrySet()) {
            parcel.writeString(e.getKey());
            e.getValue().writeToParcel(parcel, flags);
        }
    }

    public static final android.os.Parcelable.Creator<ViewTranslationRequest> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public ViewTranslationRequest createFromParcel(android.os.Parcel parcel) {
                    AutofillId id = AutofillId.CREATOR.createFromParcel(parcel);
                    java.util.Map<String, TranslationRequestValue> values = new java.util.HashMap<>();
                    for (int n = parcel.readInt(); n > 0; n--) {
                        String key = parcel.readString();
                        values.put(key, TranslationRequestValue.CREATOR.createFromParcel(parcel));
                    }
                    return new ViewTranslationRequest(id, values);
                }

                @Override
                public ViewTranslationRequest[] newArray(int size) {
                    return new ViewTranslationRequest[size];
                }
            };

    public static final class Builder {
        private final AutofillId mAutofillId;
        private final java.util.Map<String, TranslationRequestValue> mValues =
                new java.util.HashMap<>();
        private boolean mBuilt;

        public Builder(AutofillId autofillId) {
            mAutofillId = java.util.Objects.requireNonNull(autofillId,
                    "autofillId should not be null");
        }

        /** A virtual child of {@code autofillId}. */
        public Builder(AutofillId autofillId, long virtualChildId) {
            this(new AutofillId(java.util.Objects.requireNonNull(autofillId,
                    "autofillId should not be null"), virtualChildId, 0));
        }

        public ViewTranslationRequest build() {
            if (mBuilt) {
                throw new IllegalStateException(
                        "This Builder should not be reused. Use a new Builder instance instead");
            }
            mBuilt = true;
            return new ViewTranslationRequest(mAutofillId, new java.util.HashMap<>(mValues));
        }

        public Builder setValue(String key, TranslationRequestValue value) {
            java.util.Objects.requireNonNull(key, "key should not be null");
            java.util.Objects.requireNonNull(value, "value should not be null");
            mValues.put(key, value);
            return this;
        }
    }
}
