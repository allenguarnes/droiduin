package android.net;

/** The deprecated description of a network's type and state. */
@Deprecated public class NetworkInfo implements android.os.Parcelable {
    @Deprecated public static final android.os.Parcelable.Creator<android.net.NetworkInfo> CREATOR = null;
    @Deprecated public NetworkInfo(int p0, int p1, String p2, String p3) {
        mType = p0;
        mSubtype = p1;
        mTypeName = p2;
        mSubtypeName = p3;
    }
    @Deprecated public int describeContents() {
        return 0;
    }
    @Deprecated public android.net.NetworkInfo.DetailedState getDetailedState() {
        return mDetailedState;
    }
    @Deprecated public String getExtraInfo() {
        return mExtraInfo;
    }
    @Deprecated public String getReason() {
        return mReason;
    }
    @Deprecated public android.net.NetworkInfo.State getState() {
        return switch (mDetailedState) {
            case CONNECTED -> State.CONNECTED;
            case IDLE, DISCONNECTED, FAILED, BLOCKED -> State.DISCONNECTED;
            case DISCONNECTING -> State.DISCONNECTING;
            case SUSPENDED -> State.SUSPENDED;
            default -> State.CONNECTING;
        };
    }
    @Deprecated public int getSubtype() {
        return mSubtype;
    }
    @Deprecated public String getSubtypeName() {
        return mSubtypeName;
    }
    @Deprecated public int getType() {
        return mType;
    }
    @Deprecated public String getTypeName() {
        return mTypeName;
    }
    @Deprecated public boolean isAvailable() {
        return true;
    }
    @Deprecated public boolean isConnected() {
        return mDetailedState == DetailedState.CONNECTED;
    }
    @Deprecated public boolean isConnectedOrConnecting() {
        return getState() == State.CONNECTED || getState() == State.CONNECTING;
    }
    @Deprecated public boolean isFailover() {
        return false;
    }
    @Deprecated public boolean isRoaming() {
        return false;
    }
    @Deprecated public void setDetailedState(android.net.NetworkInfo.DetailedState p0, String p1, String p2) {
        mDetailedState = p0;
        mReason = p1;
        mExtraInfo = p2;
    }
    @Deprecated public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.net.NetworkInfo#writeToParcel(android.os.Parcel,int)");
    }
    @Deprecated public enum DetailedState {
        @Deprecated AUTHENTICATING, @Deprecated BLOCKED, @Deprecated CAPTIVE_PORTAL_CHECK, @Deprecated CONNECTED, @Deprecated CONNECTING, @Deprecated DISCONNECTED, @Deprecated DISCONNECTING, @Deprecated FAILED, @Deprecated IDLE, @Deprecated OBTAINING_IPADDR, @Deprecated SCANNING, @Deprecated SUSPENDED, @Deprecated VERIFYING_POOR_LINK;
    }
    @Deprecated public enum State {
        @Deprecated CONNECTED, @Deprecated CONNECTING, @Deprecated DISCONNECTED, @Deprecated DISCONNECTING, @Deprecated SUSPENDED, @Deprecated UNKNOWN;
    }

    private final int mType;
    private final int mSubtype;
    private final String mTypeName;
    private final String mSubtypeName;
    private DetailedState mDetailedState = DetailedState.IDLE;
    private String mReason;
    private String mExtraInfo;

    @Override
    public String toString() {
        return "[type: " + mTypeName + ", state: " + getState() + "/" + mDetailedState + "]";
    }
}
