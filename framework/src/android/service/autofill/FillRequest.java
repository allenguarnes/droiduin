package android.service.autofill;

/**
 * A fill request: the structures of the session's requests so far (the newest last), the
 * client state of the last response, and flags ({@link #FLAG_MANUAL_REQUEST} when the user
 * asked). Made by Droiduin's session in the service's process (not parcelled).
 */
public final class FillRequest implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.service.autofill.FillRequest> CREATOR = null;
    public static final int FLAG_COMPATIBILITY_MODE_REQUEST = 2;
    public static final int FLAG_MANUAL_REQUEST = 1;
    @Deprecated public static final int FLAG_SUPPORTS_FILL_DIALOG = 64;

    private final int mId;
    private final java.util.List<FillContext> mFillContexts;
    private final android.os.Bundle mClientState;
    private final int mFlags;

    @droiduin.Internal
    public FillRequest(int id, java.util.List<FillContext> fillContexts,
            android.os.Bundle clientState, int flags) {
        mId = id;
        mFillContexts = fillContexts;
        mClientState = clientState;
        mFlags = flags;
    }
    public int describeContents() {
        return 0;
    }
    public android.os.Bundle getClientState() {
        return mClientState;
    }
    public android.content.IntentSender getDelayedFillIntentSender() {
        return null;
    }
    public java.util.List<android.service.autofill.FillContext> getFillContexts() {
        return mFillContexts;
    }
    public int getFlags() {
        return mFlags;
    }
    public java.util.List<java.lang.String> getHints() {
        return java.util.Collections.emptyList();
    }
    public int getId() {
        return mId;
    }
    public android.view.inputmethod.InlineSuggestionsRequest getInlineSuggestionsRequest() {
        return null;
    }
    @Override
    public String toString() {
        return "FillRequest: [id=" + mId + ", flags=" + mFlags + ", fillContexts="
                + mFillContexts.size() + "]";
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.service.autofill.FillRequest#writeToParcel(android.os.Parcel,int)");
    }
}
