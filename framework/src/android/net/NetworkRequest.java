package android.net;

/** The capabilities and transports a network callback asks for. */
public class NetworkRequest implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.net.NetworkRequest> CREATOR = null;
    private NetworkRequest(NetworkCapabilities caps) {
        mCaps = caps;
    }
    public boolean canBeSatisfiedBy(android.net.NetworkCapabilities p0) {
        return p0 != null && (p0.mCapabilities & mCaps.mCapabilities) == mCaps.mCapabilities
                && (mCaps.mTransports == 0 || (p0.mTransports & mCaps.mTransports) != 0);
    }
    public int describeContents() {
        return 0;
    }
    public int[] getCapabilities() {
        return mCaps.getCapabilities();
    }
    public android.net.NetworkSpecifier getNetworkSpecifier() {
        return null;
    }
    public java.util.Set<java.lang.Integer> getSubscriptionIds() {
        return java.util.Collections.emptySet();
    }
    public int[] getTransportTypes() {
        return NetworkCapabilities.bits(mCaps.mTransports);
    }
    public boolean hasCapability(int p0) {
        return mCaps.hasCapability(p0);
    }
    public boolean hasTransport(int p0) {
        return mCaps.hasTransport(p0);
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.net.NetworkRequest#writeToParcel(android.os.Parcel,int)");
    }
    public static class Builder {
        public Builder() {
            // AOSP's default request: an Internet network that is not restricted, trusted, no VPN.
            mBuilt.mCapabilities = 1L << NetworkCapabilities.NET_CAPABILITY_INTERNET
                    | 1L << NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED
                    | 1L << NetworkCapabilities.NET_CAPABILITY_TRUSTED
                    | 1L << NetworkCapabilities.NET_CAPABILITY_NOT_VPN;
        }
        public Builder(android.net.NetworkRequest p0) {
            mBuilt.mCapabilities = p0.mCaps.mCapabilities;
            mBuilt.mTransports = p0.mCaps.mTransports;
        }
        public android.net.NetworkRequest.Builder addCapability(int p0) {
            mBuilt.mCapabilities |= 1L << p0;
            return this;
        }
        public android.net.NetworkRequest.Builder addTransportType(int p0) {
            mBuilt.mTransports |= 1L << p0;
            return this;
        }
        public android.net.NetworkRequest build() {
            return new NetworkRequest(new NetworkCapabilities(mBuilt));
        }
        public android.net.NetworkRequest.Builder clearCapabilities() {
            mBuilt.mCapabilities = 0;
            return this;
        }
        public android.net.NetworkRequest.Builder removeCapability(int p0) {
            mBuilt.mCapabilities &= ~(1L << p0);
            return this;
        }
        public android.net.NetworkRequest.Builder removeTransportType(int p0) {
            mBuilt.mTransports &= ~(1L << p0);
            return this;
        }
        public android.net.NetworkRequest.Builder setIncludeOtherUidNetworks(boolean p0) {
            return this;
        }
        @Deprecated public android.net.NetworkRequest.Builder setNetworkSpecifier(String p0) {
            return this;
        }
        public android.net.NetworkRequest.Builder setNetworkSpecifier(android.net.NetworkSpecifier p0) {
            return this;
        }
        public android.net.NetworkRequest.Builder setSubscriptionIds(java.util.Set<java.lang.Integer> p0) {
            return this;
        }

        private final NetworkCapabilities mBuilt = new NetworkCapabilities();
    }

    private final NetworkCapabilities mCaps;

    @Override
    public String toString() {
        return "NetworkRequest [ " + mCaps + " ]";
    }
}
