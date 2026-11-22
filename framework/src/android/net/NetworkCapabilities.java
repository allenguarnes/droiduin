package android.net;

/** What a network can do: capability and transport bits. */
public final class NetworkCapabilities implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.net.NetworkCapabilities> CREATOR = null;
    public static final int NET_CAPABILITY_CAPTIVE_PORTAL = 17;
    public static final int NET_CAPABILITY_CBS = 5;
    public static final int NET_CAPABILITY_DUN = 2;
    public static final int NET_CAPABILITY_EIMS = 10;
    public static final int NET_CAPABILITY_ENTERPRISE = 29;
    public static final int NET_CAPABILITY_FOREGROUND = 19;
    public static final int NET_CAPABILITY_FOTA = 3;
    public static final int NET_CAPABILITY_HEAD_UNIT = 32;
    public static final int NET_CAPABILITY_IA = 7;
    public static final int NET_CAPABILITY_IMS = 4;
    public static final int NET_CAPABILITY_INTERNET = 12;
    public static final int NET_CAPABILITY_LOCAL_NETWORK = 36;
    public static final int NET_CAPABILITY_MCX = 23;
    public static final int NET_CAPABILITY_MMS = 0;
    public static final int NET_CAPABILITY_MMTEL = 33;
    public static final int NET_CAPABILITY_NOT_BANDWIDTH_CONSTRAINED = 37;
    public static final int NET_CAPABILITY_NOT_CONGESTED = 20;
    public static final int NET_CAPABILITY_NOT_METERED = 11;
    public static final int NET_CAPABILITY_NOT_RESTRICTED = 13;
    public static final int NET_CAPABILITY_NOT_ROAMING = 18;
    public static final int NET_CAPABILITY_NOT_SUSPENDED = 21;
    public static final int NET_CAPABILITY_NOT_VPN = 15;
    public static final int NET_CAPABILITY_PRIORITIZE_BANDWIDTH = 35;
    public static final int NET_CAPABILITY_PRIORITIZE_LATENCY = 34;
    public static final int NET_CAPABILITY_RCS = 8;
    public static final int NET_CAPABILITY_SUPL = 1;
    public static final int NET_CAPABILITY_TEMPORARILY_NOT_METERED = 25;
    public static final int NET_CAPABILITY_TRUSTED = 14;
    public static final int NET_CAPABILITY_VALIDATED = 16;
    public static final int NET_CAPABILITY_WIFI_P2P = 6;
    public static final int NET_CAPABILITY_XCAP = 9;
    public static final int NET_ENTERPRISE_ID_1 = 1;
    public static final int NET_ENTERPRISE_ID_2 = 2;
    public static final int NET_ENTERPRISE_ID_3 = 3;
    public static final int NET_ENTERPRISE_ID_4 = 4;
    public static final int NET_ENTERPRISE_ID_5 = 5;
    public static final int SIGNAL_STRENGTH_UNSPECIFIED = -2147483648;
    public static final int TRANSPORT_BLUETOOTH = 2;
    public static final int TRANSPORT_CELLULAR = 0;
    public static final int TRANSPORT_ETHERNET = 3;
    public static final int TRANSPORT_LOWPAN = 6;
    public static final int TRANSPORT_SATELLITE = 10;
    public static final int TRANSPORT_THREAD = 9;
    public static final int TRANSPORT_USB = 8;
    public static final int TRANSPORT_VPN = 4;
    public static final int TRANSPORT_WIFI = 1;
    public static final int TRANSPORT_WIFI_AWARE = 5;
    public NetworkCapabilities() {
    }
    public NetworkCapabilities(android.net.NetworkCapabilities p0) {
        if (p0 != null) {
            mCapabilities = p0.mCapabilities;
            mTransports = p0.mTransports;
        }
    }
    public int describeContents() {
        return 0;
    }
    public int[] getCapabilities() {
        return bits(mCapabilities);
    }
    public int[] getEnterpriseIds() {
        return new int[0];
    }
    public int getLinkDownstreamBandwidthKbps() {
        return 1_000_000;
    }
    public int getLinkUpstreamBandwidthKbps() {
        return 1_000_000;
    }
    public android.net.NetworkSpecifier getNetworkSpecifier() {
        return null;
    }
    public int getOwnerUid() {
        return -1;
    }
    public int getSignalStrength() {
        return SIGNAL_STRENGTH_UNSPECIFIED;
    }
    public java.util.Set<java.lang.Integer> getSubscriptionIds() {
        return java.util.Collections.emptySet();
    }
    public android.net.TransportInfo getTransportInfo() {
        return null;
    }
    public boolean hasCapability(int p0) {
        return p0 >= 0 && p0 < 64 && (mCapabilities & (1L << p0)) != 0;
    }
    public boolean hasEnterpriseId(int p0) {
        return false;
    }
    public boolean hasTransport(int p0) {
        return p0 >= 0 && p0 < 64 && (mTransports & (1L << p0)) != 0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.net.NetworkCapabilities#writeToParcel(android.os.Parcel,int)");
    }

    /** {@code NET_CAPABILITY_*} bits. */
    long mCapabilities;
    /** {@code TRANSPORT_*} bits. */
    long mTransports;

    static int[] bits(long mask) {
        int[] out = new int[Long.bitCount(mask)];
        for (int i = 0, n = 0; i < 64; i++) {
            if ((mask & (1L << i)) != 0) {
                out[n++] = i;
            }
        }
        return out;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof NetworkCapabilities c && c.mCapabilities == mCapabilities
                && c.mTransports == mTransports;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(mCapabilities) * 31 + Long.hashCode(mTransports);
    }

    @Override
    public String toString() {
        return "[ Transports: " + java.util.Arrays.toString(bits(mTransports))
                + " Capabilities: " + java.util.Arrays.toString(bits(mCapabilities)) + "]";
    }
}
