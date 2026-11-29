package android.service.autofill;

/**
 * A save request: the session's structures with the values the user entered, the client
 * state of the last response, and the ids of the datasets the user picked.
 */
public final class SaveRequest implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.service.autofill.SaveRequest> CREATOR = null;

    private final java.util.List<FillContext> mFillContexts;
    private final android.os.Bundle mClientState;
    private final java.util.List<String> mDatasetIds;

    @droiduin.Internal
    public SaveRequest(java.util.List<FillContext> fillContexts, android.os.Bundle clientState,
            java.util.List<String> datasetIds) {
        mFillContexts = fillContexts;
        mClientState = clientState;
        mDatasetIds = datasetIds;
    }
    public int describeContents() {
        return 0;
    }
    public android.os.Bundle getClientState() {
        return mClientState;
    }
    public java.util.List<java.lang.String> getDatasetIds() {
        return mDatasetIds;
    }
    public java.util.List<android.service.autofill.FillContext> getFillContexts() {
        return mFillContexts;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.service.autofill.SaveRequest#writeToParcel(android.os.Parcel,int)");
    }
}
