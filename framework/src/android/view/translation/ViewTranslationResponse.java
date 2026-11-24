package android.view.translation;

import android.view.autofill.AutofillId;

/** A view's translation: values by key ({@code ViewTranslationRequest.ID_TEXT} for its text). */
public final class ViewTranslationResponse implements android.os.Parcelable {
    private final AutofillId mAutofillId;
    private final java.util.Map<String, TranslationResponseValue> mValues;

    ViewTranslationResponse(AutofillId autofillId,
            java.util.Map<String, TranslationResponseValue> values) {
        mAutofillId = java.util.Objects.requireNonNull(autofillId);
        mValues = values;
    }

    public AutofillId getAutofillId() {
        return mAutofillId;
    }

    public java.util.Set<String> getKeys() {
        return mValues.keySet();
    }

    public TranslationResponseValue getValue(String key) {
        java.util.Objects.requireNonNull(key, "key should not be null");
        if (!mValues.containsKey(key)) {
            throw new IllegalArgumentException("Response does not contain value for key=" + key);
        }
        return mValues.get(key);
    }

    @Override
    public String toString() {
        return "ViewTranslationResponse { autofillId = " + mAutofillId
                + ", translationResponseValues = " + mValues + " }";
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(android.os.Parcel parcel, int flags) {
        mAutofillId.writeToParcel(parcel, flags);
        parcel.writeInt(mValues.size());
        for (java.util.Map.Entry<String, TranslationResponseValue> e : mValues.entrySet()) {
            parcel.writeString(e.getKey());
            e.getValue().writeToParcel(parcel, flags);
        }
    }

    public static final android.os.Parcelable.Creator<ViewTranslationResponse> CREATOR =
            new android.os.Parcelable.Creator<>() {
                @Override
                public ViewTranslationResponse createFromParcel(android.os.Parcel parcel) {
                    AutofillId id = AutofillId.CREATOR.createFromParcel(parcel);
                    java.util.Map<String, TranslationResponseValue> values = new java.util.HashMap<>();
                    for (int n = parcel.readInt(); n > 0; n--) {
                        String key = parcel.readString();
                        values.put(key, TranslationResponseValue.CREATOR.createFromParcel(parcel));
                    }
                    return new ViewTranslationResponse(id, values);
                }

                @Override
                public ViewTranslationResponse[] newArray(int size) {
                    return new ViewTranslationResponse[size];
                }
            };

    public static final class Builder {
        private final AutofillId mAutofillId;
        private final java.util.Map<String, TranslationResponseValue> mValues =
                new java.util.HashMap<>();
        private boolean mBuilt;

        public Builder(AutofillId autofillId) {
            mAutofillId = java.util.Objects.requireNonNull(autofillId,
                    "autofillId should not be null");
        }

        public ViewTranslationResponse build() {
            if (mBuilt) {
                throw new IllegalStateException(
                        "This Builder should not be reused. Use a new Builder instance instead");
            }
            mBuilt = true;
            return new ViewTranslationResponse(mAutofillId, new java.util.HashMap<>(mValues));
        }

        public Builder setValue(String key, TranslationResponseValue value) {
            java.util.Objects.requireNonNull(key, "key should not be null");
            java.util.Objects.requireNonNull(value, "value should not be null");
            mValues.put(key, value);
            return this;
        }
    }
}
