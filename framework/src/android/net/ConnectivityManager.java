package android.net;

/**
 * The {@code connectivity} service, inert: it reports one network, the host's connection,
 * always connected, validated and unmetered (an Ethernet network). Callbacks whose request it
 * satisfies hear {@code onAvailable} and {@code onCapabilitiesChanged} once, on their handler
 * (the main thread by default), and nothing after: no network changes are watched.
 */
public class ConnectivityManager {
    @Deprecated public static final String ACTION_BACKGROUND_DATA_SETTING_CHANGED = "android.net.conn.BACKGROUND_DATA_SETTING_CHANGED";
    public static final String ACTION_CAPTIVE_PORTAL_SIGN_IN = "android.net.conn.CAPTIVE_PORTAL";
    public static final String ACTION_RESTRICT_BACKGROUND_CHANGED = "android.net.conn.RESTRICT_BACKGROUND_CHANGED";
    @Deprecated public static final String CONNECTIVITY_ACTION = "android.net.conn.CONNECTIVITY_CHANGE";
    @Deprecated public static final int DEFAULT_NETWORK_PREFERENCE = 1;
    public static final String EXTRA_CAPTIVE_PORTAL = "android.net.extra.CAPTIVE_PORTAL";
    public static final String EXTRA_CAPTIVE_PORTAL_URL = "android.net.extra.CAPTIVE_PORTAL_URL";
    @Deprecated public static final String EXTRA_EXTRA_INFO = "extraInfo";
    @Deprecated public static final String EXTRA_IS_FAILOVER = "isFailover";
    public static final String EXTRA_NETWORK = "android.net.extra.NETWORK";
    @Deprecated public static final String EXTRA_NETWORK_INFO = "networkInfo";
    public static final String EXTRA_NETWORK_REQUEST = "android.net.extra.NETWORK_REQUEST";
    @Deprecated public static final String EXTRA_NETWORK_TYPE = "networkType";
    public static final String EXTRA_NO_CONNECTIVITY = "noConnectivity";
    @Deprecated public static final String EXTRA_OTHER_NETWORK_INFO = "otherNetwork";
    public static final String EXTRA_REASON = "reason";
    public static final int MULTIPATH_PREFERENCE_HANDOVER = 1;
    public static final int MULTIPATH_PREFERENCE_PERFORMANCE = 4;
    public static final int MULTIPATH_PREFERENCE_RELIABILITY = 2;
    public static final int RESTRICT_BACKGROUND_STATUS_DISABLED = 1;
    public static final int RESTRICT_BACKGROUND_STATUS_ENABLED = 3;
    public static final int RESTRICT_BACKGROUND_STATUS_WHITELISTED = 2;
    @Deprecated public static final int TYPE_BLUETOOTH = 7;
    @Deprecated public static final int TYPE_DUMMY = 8;
    @Deprecated public static final int TYPE_ETHERNET = 9;
    @Deprecated public static final int TYPE_MOBILE = 0;
    @Deprecated public static final int TYPE_MOBILE_DUN = 4;
    @Deprecated public static final int TYPE_MOBILE_HIPRI = 5;
    @Deprecated public static final int TYPE_MOBILE_MMS = 2;
    @Deprecated public static final int TYPE_MOBILE_SUPL = 3;
    @Deprecated public static final int TYPE_VPN = 17;
    @Deprecated public static final int TYPE_WIFI = 1;
    @Deprecated public static final int TYPE_WIMAX = 6;
    private ConnectivityManager() {
    }
    public void addDefaultNetworkActiveListener(android.net.ConnectivityManager.OnNetworkActiveListener p0) {
    }
    public boolean bindProcessToNetwork(android.net.Network p0) {
        mBound = p0;
        return true;
    }
    public android.net.SocketKeepalive createSocketKeepalive(android.net.Network p0, android.net.IpSecManager.UdpEncapsulationSocket p1, java.net.InetAddress p2, java.net.InetAddress p3, java.util.concurrent.Executor p4, android.net.SocketKeepalive.Callback p5) {
        throw new droiduin.NotImplemented("android.net.ConnectivityManager#createSocketKeepalive(android.net.Network,android.net.IpSecManager.UdpEncapsulationSocket,java.net.InetAddress,java.net.InetAddress,java.util.concurrent.Executor,android.net.SocketKeepalive.Callback)");
    }
    public android.net.Network getActiveNetwork() {
        return NETWORK;
    }
    @Deprecated public android.net.NetworkInfo getActiveNetworkInfo() {
        return info();
    }
    @Deprecated public android.net.NetworkInfo[] getAllNetworkInfo() {
        return new NetworkInfo[] {info()};
    }
    @Deprecated public android.net.Network[] getAllNetworks() {
        return new Network[] {NETWORK};
    }
    @Deprecated public boolean getBackgroundDataSetting() {
        return true;
    }
    public android.net.Network getBoundNetworkForProcess() {
        return mBound;
    }
    public int getConnectionOwnerUid(int p0, java.net.InetSocketAddress p1, java.net.InetSocketAddress p2) {
        return android.os.Process.INVALID_UID;
    }
    public android.net.ProxyInfo getDefaultProxy() {
        return null;
    }
    public android.net.LinkProperties getLinkProperties(android.net.Network p0) {
        return null; // no addresses or routes are reported
    }
    public int getMultipathPreference(android.net.Network p0) {
        return 0;
    }
    public android.net.NetworkCapabilities getNetworkCapabilities(android.net.Network p0) {
        return NETWORK.equals(p0) ? capabilities() : null;
    }
    @Deprecated public android.net.NetworkInfo getNetworkInfo(int p0) {
        return p0 == TYPE_ETHERNET ? info() : null;
    }
    @Deprecated public android.net.NetworkInfo getNetworkInfo(android.net.Network p0) {
        return NETWORK.equals(p0) ? info() : null;
    }
    @Deprecated public int getNetworkPreference() {
        return TYPE_ETHERNET;
    }
    public byte[] getNetworkWatchlistConfigHash() {
        return null;
    }
    @Deprecated public static android.net.Network getProcessDefaultNetwork() {
        return get().mBound;
    }
    public int getRestrictBackgroundStatus() {
        return RESTRICT_BACKGROUND_STATUS_DISABLED;
    }
    public boolean isActiveNetworkMetered() {
        return false;
    }
    public boolean isDefaultNetworkActive() {
        return true;
    }
    @Deprecated public static boolean isNetworkTypeValid(int p0) {
        return p0 >= TYPE_MOBILE && p0 <= TYPE_VPN;
    }
    public void registerBestMatchingNetworkCallback(android.net.NetworkRequest p0, android.net.ConnectivityManager.NetworkCallback p1, android.os.Handler p2) {
        register(p0, p1, p2);
    }
    public void registerDefaultNetworkCallback(android.net.ConnectivityManager.NetworkCallback p0) {
        register(null, p0, null);
    }
    public void registerDefaultNetworkCallback(android.net.ConnectivityManager.NetworkCallback p0, android.os.Handler p1) {
        register(null, p0, p1);
    }
    public void registerNetworkCallback(android.net.NetworkRequest p0, android.net.ConnectivityManager.NetworkCallback p1) {
        register(p0, p1, null);
    }
    public void registerNetworkCallback(android.net.NetworkRequest p0, android.net.ConnectivityManager.NetworkCallback p1, android.os.Handler p2) {
        register(p0, p1, p2);
    }
    public void registerNetworkCallback(android.net.NetworkRequest p0, android.app.PendingIntent p1) {
    }
    public void releaseNetworkRequest(android.app.PendingIntent p0) {
    }
    public void removeDefaultNetworkActiveListener(android.net.ConnectivityManager.OnNetworkActiveListener p0) {
    }
    @Deprecated public void reportBadNetwork(android.net.Network p0) {
    }
    public void reportNetworkConnectivity(android.net.Network p0, boolean p1) {
    }
    public boolean requestBandwidthUpdate(android.net.Network p0) {
        return true;
    }
    public void requestNetwork(android.net.NetworkRequest p0, android.net.ConnectivityManager.NetworkCallback p1) {
        register(p0, p1, null);
    }
    public void requestNetwork(android.net.NetworkRequest p0, android.net.ConnectivityManager.NetworkCallback p1, android.os.Handler p2) {
        register(p0, p1, p2);
    }
    public void requestNetwork(android.net.NetworkRequest p0, android.net.ConnectivityManager.NetworkCallback p1, int p2) {
        register(p0, p1, null);
    }
    public void requestNetwork(android.net.NetworkRequest p0, android.net.ConnectivityManager.NetworkCallback p1, android.os.Handler p2, int p3) {
        register(p0, p1, p2);
    }
    public void requestNetwork(android.net.NetworkRequest p0, android.app.PendingIntent p1) {
    }
    @Deprecated public void setNetworkPreference(int p0) {
    }
    @Deprecated public static boolean setProcessDefaultNetwork(android.net.Network p0) {
        return get().bindProcessToNetwork(p0);
    }
    public void unregisterNetworkCallback(android.net.ConnectivityManager.NetworkCallback p0) {
        synchronized (mCallbacks) {
            if (!mCallbacks.remove(p0)) {
                throw new IllegalArgumentException("NetworkCallback was not registered");
            }
        }
    }
    public void unregisterNetworkCallback(android.app.PendingIntent p0) {
    }
    public static class NetworkCallback {
        public static final int FLAG_INCLUDE_LOCATION_INFO = 1;
        public NetworkCallback() {
        }
        public NetworkCallback(int p0) {
        }
        public void onAvailable(android.net.Network p0) {
        }
        public void onBlockedStatusChanged(android.net.Network p0, boolean p1) {
        }
        public void onCapabilitiesChanged(android.net.Network p0, android.net.NetworkCapabilities p1) {
        }
        public void onLinkPropertiesChanged(android.net.Network p0, android.net.LinkProperties p1) {
        }
        public void onLosing(android.net.Network p0, int p1) {
        }
        public void onLost(android.net.Network p0) {
        }
        public void onUnavailable() {
        }
    }
    public static interface OnNetworkActiveListener {
        public void onNetworkActive();
    }

    /** The one network. */
    private static final Network NETWORK = new Network(100);
    private static ConnectivityManager sInstance;

    private final java.util.ArrayList<NetworkCallback> mCallbacks = new java.util.ArrayList<>();
    private volatile Network mBound;

    /** The process's connectivity service. */
    @droiduin.Internal
    public static synchronized ConnectivityManager get() {
        if (sInstance == null) {
            sInstance = new ConnectivityManager();
        }
        return sInstance;
    }

    private static NetworkCapabilities capabilities() {
        NetworkCapabilities caps = new NetworkCapabilities();
        caps.mTransports = 1L << NetworkCapabilities.TRANSPORT_ETHERNET;
        for (int cap : new int[] {NetworkCapabilities.NET_CAPABILITY_INTERNET,
                NetworkCapabilities.NET_CAPABILITY_NOT_METERED,
                NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED,
                NetworkCapabilities.NET_CAPABILITY_TRUSTED,
                NetworkCapabilities.NET_CAPABILITY_NOT_VPN,
                NetworkCapabilities.NET_CAPABILITY_VALIDATED,
                NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING,
                NetworkCapabilities.NET_CAPABILITY_FOREGROUND,
                NetworkCapabilities.NET_CAPABILITY_NOT_CONGESTED,
                NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED}) {
            caps.mCapabilities |= 1L << cap;
        }
        return caps;
    }

    @SuppressWarnings("deprecation")
    private static NetworkInfo info() {
        NetworkInfo info = new NetworkInfo(TYPE_ETHERNET, 0, "ETHERNET", "");
        info.setDetailedState(NetworkInfo.DetailedState.CONNECTED, null, null);
        return info;
    }

    /** Registers {@code callback} and, if {@code request} (null: default) is met, reports it. */
    private void register(NetworkRequest request, final NetworkCallback callback,
            android.os.Handler handler) {
        java.util.Objects.requireNonNull(callback, "null NetworkCallback");
        synchronized (mCallbacks) {
            if (mCallbacks.contains(callback)) {
                throw new IllegalArgumentException("NetworkCallback was already registered");
            }
            mCallbacks.add(callback);
        }
        final NetworkCapabilities caps = capabilities();
        if (request != null && !request.canBeSatisfiedBy(caps)) {
            return;
        }
        android.os.Handler h = handler != null ? handler
                : new android.os.Handler(android.os.Looper.getMainLooper());
        h.post(() -> {
            synchronized (mCallbacks) {
                if (!mCallbacks.contains(callback)) {
                    return;
                }
            }
            callback.onAvailable(NETWORK);
            callback.onCapabilitiesChanged(NETWORK, caps);
            callback.onBlockedStatusChanged(NETWORK, false);
        });
    }
}
