package android.content.pm.verify.domain;

/** One app's web hosts and their link-handling states ({@link DomainVerificationManager}). */
public final class DomainVerificationUserState implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.content.pm.verify.domain.DomainVerificationUserState> CREATOR =
            new android.os.Parcelable.Creator<DomainVerificationUserState>() {
                @Override
                public DomainVerificationUserState createFromParcel(android.os.Parcel in) {
                    String packageName = in.readString();
                    int n = in.readInt();
                    java.util.LinkedHashMap<String, Integer> states =
                            new java.util.LinkedHashMap<>();
                    for (int i = 0; i < n; i++) {
                        states.put(in.readString(), in.readInt());
                    }
                    return new DomainVerificationUserState(packageName, states,
                            in.readInt() != 0);
                }

                @Override
                public DomainVerificationUserState[] newArray(int size) {
                    return new DomainVerificationUserState[size];
                }
            };
    public static final int DOMAIN_STATE_NONE = 0;
    public static final int DOMAIN_STATE_SELECTED = 1;
    public static final int DOMAIN_STATE_VERIFIED = 2;

    private final String mPackageName;
    private final java.util.Map<String, Integer> mStates;
    private final boolean mLinkHandlingAllowed;

    DomainVerificationUserState(String packageName, java.util.Map<String, Integer> states,
            boolean linkHandlingAllowed) {
        mPackageName = packageName;
        mStates = java.util.Collections.unmodifiableMap(states);
        mLinkHandlingAllowed = linkHandlingAllowed;
    }

    public int describeContents() {
        return 0;
    }

    public java.util.Map<java.lang.String, java.lang.Integer> getHostToStateMap() {
        return mStates;
    }

    public String getPackageName() {
        return mPackageName;
    }

    public android.os.UserHandle getUser() {
        return android.os.UserHandle.SYSTEM;
    }

    /** Whether the user lets the app open its links at all ("Open supported links"). */
    public boolean isLinkHandlingAllowed() {
        return mLinkHandlingAllowed;
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeString(mPackageName);
        p0.writeInt(mStates.size());
        for (java.util.Map.Entry<String, Integer> e : mStates.entrySet()) {
            p0.writeString(e.getKey());
            p0.writeInt(e.getValue());
        }
        p0.writeInt(mLinkHandlingAllowed ? 1 : 0);
    }
}
