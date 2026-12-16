package android.net;

/** An address on a link with its prefix length ({@link LinkProperties}). */
public class LinkAddress implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.net.LinkAddress> CREATOR =
            new android.os.Parcelable.Creator<android.net.LinkAddress>() {
                @Override
                public LinkAddress createFromParcel(android.os.Parcel in) {
                    byte[] raw = in.createByteArray();
                    int prefix = in.readInt();
                    java.net.InetAddress address = null;
                    if (raw != null) {
                        try {
                            address = java.net.InetAddress.getByAddress(raw);
                        } catch (java.net.UnknownHostException ignored) {
                        }
                    }
                    return new LinkAddress(address, prefix);
                }

                @Override
                public LinkAddress[] newArray(int size) {
                    return new LinkAddress[size];
                }
            };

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
    public void writeToParcel(android.os.Parcel dest, int flags) {
        dest.writeByteArray(mAddress != null ? mAddress.getAddress() : null);
        dest.writeInt(mPrefixLength);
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
