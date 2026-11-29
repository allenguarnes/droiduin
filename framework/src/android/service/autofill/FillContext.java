package android.service.autofill;

/** One fill request's structure and the field focused when it was made. */
public final class FillContext implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.service.autofill.FillContext> CREATOR = null;

    private final int mRequestId;
    private final android.app.assist.AssistStructure mStructure;
    private final android.view.autofill.AutofillId mFocusedId;

    @droiduin.Internal
    public FillContext(int requestId, android.app.assist.AssistStructure structure,
            android.view.autofill.AutofillId focusedId) {
        mRequestId = requestId;
        mStructure = structure;
        mFocusedId = focusedId;
    }
    public int describeContents() {
        return 0;
    }
    public android.view.autofill.AutofillId getFocusedId() {
        return mFocusedId;
    }
    public int getRequestId() {
        return mRequestId;
    }
    public android.app.assist.AssistStructure getStructure() {
        return mStructure;
    }
    @Override
    public String toString() {
        return "FillContext [reqId=" + mRequestId + ", focusedId=" + mFocusedId + "]";
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.service.autofill.FillContext#writeToParcel(android.os.Parcel,int)");
    }
}
