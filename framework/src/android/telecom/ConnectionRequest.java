package android.telecom;

/** What a ConnectionService is asked to connect: account, address, extras and video state. */
public final class ConnectionRequest implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.telecom.ConnectionRequest> CREATOR =
            new android.os.Parcelable.Creator<android.telecom.ConnectionRequest>() {
        @Override
        public ConnectionRequest createFromParcel(android.os.Parcel in) {
            return new ConnectionRequest(in.readParcelable(null, PhoneAccountHandle.class),
                    in.readParcelable(null, android.net.Uri.class), in.readBundle(), in.readInt());
        }

        @Override
        public ConnectionRequest[] newArray(int size) {
            return new ConnectionRequest[size];
        }
    };
    private final PhoneAccountHandle mAccountHandle;
    private final android.net.Uri mAddress;
    private final android.os.Bundle mExtras;
    private final int mVideoState;

    public ConnectionRequest(android.telecom.PhoneAccountHandle p0, android.net.Uri p1, android.os.Bundle p2) {
        this(p0, p1, p2, VideoProfile.STATE_AUDIO_ONLY);
    }
    public ConnectionRequest(android.telecom.PhoneAccountHandle p0, android.net.Uri p1, android.os.Bundle p2, int p3) {
        mAccountHandle = p0;
        mAddress = p1;
        mExtras = p2;
        mVideoState = p3;
    }
    public int describeContents() {
        return 0;
    }
    public android.telecom.PhoneAccountHandle getAccountHandle() {
        return mAccountHandle;
    }
    public android.net.Uri getAddress() {
        return mAddress;
    }
    public android.os.Bundle getExtras() {
        return mExtras;
    }
    public java.util.List<android.net.Uri> getParticipants() {
        return null;
    }
    public android.telecom.Connection.RttTextStream getRttTextStream() {
        return null;
    }
    public int getVideoState() {
        return mVideoState;
    }
    public boolean isAdhocConferenceCall() {
        return false;
    }
    public boolean isRequestingRtt() {
        return false;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeParcelable(mAccountHandle, 0);
        p0.writeParcelable(mAddress, 0);
        p0.writeBundle(mExtras);
        p0.writeInt(mVideoState);
    }
}
