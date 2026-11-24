package android.net;

/** An address on a link with its prefix length ({@link LinkProperties}). */
public class LinkAddress implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.net.LinkAddress> CREATOR = null;

    private final java.net.InetAddress mAddress;
    private final int mPrefixLength;

    LinkAddress(java.net.InetAddress address, int prefixLength) {
        mAddress = address;
        mPrefixLength = prefixLength;
    }
    public int describeContents() {
        return 0;
    }
    public java.net.InetAddress getAddress() {
        return mAddress;
    }
    public int getFlags() {
        return 0x80; // IFA_F_PERMANENT
    }
    public int getPrefixLength() {
        return mPrefixLength;
    }
    public int getScope() {
        // RT_SCOPE_HOST, RT_SCOPE_LINK, RT_SCOPE_UNIVERSE.
        return mAddress.isLoopbackAddress() ? 254 : mAddress.isLinkLocalAddress() ? 253 : 0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.net.LinkAddress#writeToParcel(android.os.Parcel,int)");
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof LinkAddress a && a.mAddress.equals(mAddress)
                && a.mPrefixLength == mPrefixLength;
    }

    @Override
    public int hashCode() {
        return mAddress.hashCode() * 31 + mPrefixLength;
    }

    @Override
    public String toString() {
        return mAddress.getHostAddress() + "/" + mPrefixLength;
    }
}
