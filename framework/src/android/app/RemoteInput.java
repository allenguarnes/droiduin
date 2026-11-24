package android.app;

/**
 * A text or choice input attached to a notification action: plain data. Desktop notification
 * servers have no inline reply, so no results are ever delivered; the static result helpers
 * read and write extras bundles of an intent (text results in one, data results in one per
 * MIME type, under AOSP's keys).
 */
public final class RemoteInput implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.app.RemoteInput> CREATOR =
            new android.os.Parcelable.Creator<RemoteInput>() {
                public RemoteInput createFromParcel(android.os.Parcel in) {
                    RemoteInput r = new RemoteInput();
                    r.mResultKey = in.readString();
                    r.mLabel = in.readCharSequence();
                    r.mChoices = in.readCharSequenceArray();
                    r.mAllowFreeForm = in.readInt() != 0;
                    r.mEditChoices = in.readInt();
                    r.mExtras = in.readBundle();
                    r.mDataTypes.addAll(in.createStringArrayList());
                    return r;
                }
                public RemoteInput[] newArray(int size) {
                    return new RemoteInput[size];
                }
            };
    public static final int EDIT_CHOICES_BEFORE_SENDING_AUTO = 0;
    public static final int EDIT_CHOICES_BEFORE_SENDING_DISABLED = 1;
    public static final int EDIT_CHOICES_BEFORE_SENDING_ENABLED = 2;
    public static final String EXTRA_RESULTS_DATA = "android.remoteinput.resultsData";
    public static final String RESULTS_CLIP_LABEL = "android.remoteinput.results";
    public static final int SOURCE_CHOICE = 1;
    public static final int SOURCE_FREE_FORM_INPUT = 0;
    RemoteInput() {
    }
    private String mResultKey;
    private CharSequence mLabel;
    private CharSequence[] mChoices;
    private boolean mAllowFreeForm = true;
    private int mEditChoices;
    private android.os.Bundle mExtras = new android.os.Bundle();
    private final java.util.Set<String> mDataTypes = new java.util.HashSet<>();
    private static final String EXTRA_RESULTS = "android.remoteinput.resultsBundle";
    private static final String EXTRA_SOURCE = "android.remoteinput.resultsSource";
    /** AOSP's prefix of the per-MIME-type data results bundles. */
    private static final String EXTRA_DATA_RESULTS = "android.remoteinput.dataTypeResultsData";
    public static void addDataResultToIntent(android.app.RemoteInput p0, android.content.Intent p1, java.util.Map<java.lang.String, android.net.Uri> p2) {
        for (java.util.Map.Entry<String, android.net.Uri> e : p2.entrySet()) {
            if (e.getKey() == null) {
                continue;
            }
            String key = EXTRA_DATA_RESULTS + e.getKey();
            android.os.Bundle results = p1.getBundleExtra(key);
            if (results == null) {
                results = new android.os.Bundle();
            }
            results.putString(p0.getResultKey(), e.getValue().toString());
            p1.putExtra(key, results);
        }
    }
    public static void addResultsToIntent(android.app.RemoteInput[] p0, android.content.Intent p1, android.os.Bundle p2) {
        android.os.Bundle results = p1.getBundleExtra(EXTRA_RESULTS);
        if (results == null) {
            results = new android.os.Bundle();
        }
        for (RemoteInput input : p0) {
            Object value = p2.get(input.getResultKey());
            if (value instanceof CharSequence) {
                results.putCharSequence(input.getResultKey(), (CharSequence) value);
            }
        }
        p1.putExtra(EXTRA_RESULTS, results);
    }
    public int describeContents() {
        return 0;
    }
    public boolean getAllowFreeFormInput() {
        return mAllowFreeForm;
    }
    public java.util.Set<java.lang.String> getAllowedDataTypes() {
        return mDataTypes;
    }
    public CharSequence[] getChoices() {
        return mChoices;
    }
    public static java.util.Map<java.lang.String, android.net.Uri> getDataResultsFromIntent(android.content.Intent p0, String p1) {
        android.os.Bundle extras = p0.getExtras();
        if (extras == null) {
            return null;
        }
        java.util.Map<String, android.net.Uri> results = new java.util.HashMap<>();
        for (String key : extras.keySet()) {
            if (key.startsWith(EXTRA_DATA_RESULTS) && key.length() > EXTRA_DATA_RESULTS.length()) {
                android.os.Bundle b = extras.getBundle(key);
                String uri = b != null ? b.getString(p1) : null;
                if (uri != null && !uri.isEmpty()) {
                    results.put(key.substring(EXTRA_DATA_RESULTS.length()), android.net.Uri.parse(uri));
                }
            }
        }
        return results.isEmpty() ? null : results;
    }
    public int getEditChoicesBeforeSending() {
        return mEditChoices;
    }
    public android.os.Bundle getExtras() {
        return mExtras;
    }
    public CharSequence getLabel() {
        return mLabel;
    }
    public String getResultKey() {
        return mResultKey;
    }
    public static android.os.Bundle getResultsFromIntent(android.content.Intent p0) {
        return p0.getBundleExtra(EXTRA_RESULTS);
    }
    public static int getResultsSource(android.content.Intent p0) {
        return p0.getIntExtra(EXTRA_SOURCE, SOURCE_FREE_FORM_INPUT);
    }
    public boolean isDataOnly() {
        return !mAllowFreeForm && (mChoices == null || mChoices.length == 0) && !mDataTypes.isEmpty();
    }
    public static void setResultsSource(android.content.Intent p0, int p1) {
        p0.putExtra(EXTRA_SOURCE, p1);
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(mResultKey);
        p0.writeCharSequence(mLabel);
        p0.writeCharSequenceArray(mChoices);
        p0.writeInt(mAllowFreeForm ? 1 : 0);
        p0.writeInt(mEditChoices);
        p0.writeBundle(mExtras);
        p0.writeStringList(new java.util.ArrayList<>(mDataTypes));
    }
    public static final class Builder {
        private final RemoteInput mInput = new RemoteInput();
        public Builder(String p0) {
            if (p0 == null) {
                throw new IllegalArgumentException("Result key can't be null");
            }
            mInput.mResultKey = p0;
        }
        public android.app.RemoteInput.Builder addExtras(android.os.Bundle p0) {
            if (p0 != null) {
                mInput.mExtras.putAll(p0);
            }
            return this;
        }
        public android.app.RemoteInput build() {
            RemoteInput r = new RemoteInput();
            r.mResultKey = mInput.mResultKey;
            r.mLabel = mInput.mLabel;
            r.mChoices = mInput.mChoices;
            r.mAllowFreeForm = mInput.mAllowFreeForm;
            r.mEditChoices = mInput.mEditChoices;
            r.mExtras = new android.os.Bundle(mInput.mExtras);
            r.mDataTypes.addAll(mInput.mDataTypes);
            return r;
        }
        public android.os.Bundle getExtras() {
            return mInput.mExtras;
        }
        public android.app.RemoteInput.Builder setAllowDataType(String p0, boolean p1) {
            if (p1) {
                mInput.mDataTypes.add(p0);
            } else {
                mInput.mDataTypes.remove(p0);
            }
            return this;
        }
        public android.app.RemoteInput.Builder setAllowFreeFormInput(boolean p0) {
            mInput.mAllowFreeForm = p0;
            return this;
        }
        public android.app.RemoteInput.Builder setChoices(CharSequence[] p0) {
            mInput.mChoices = p0;
            return this;
        }
        public android.app.RemoteInput.Builder setEditChoicesBeforeSending(int p0) {
            mInput.mEditChoices = p0;
            return this;
        }
        public android.app.RemoteInput.Builder setLabel(CharSequence p0) {
            mInput.mLabel = p0;
            return this;
        }
    }
}
