package android.net;

/**
 * The {@code connectivity} service, mirroring the host ({@link HostNetwork}): one network at
 * most, the host's default route. Its link decides the transport (Wi-Fi, Ethernet, or VPN plus
 * the transport it likely runs over); no default route, or its link down, means no network.
 * It is validated and unmetered (the host's metering isn't known), with the link's addresses,
 * MTU and the host's resolver as link properties (no routes). Each new default link is a new
 * {@link Network}.
 *
 * <p>Callbacks hear changes on their handler, by default Android's {@code ConnectivityThread}
 * (one background looper per process, never the main thread: a callback registered while the
 * main thread is busy hears the network at once, as on Android), as Android sends them:
 * {@code onAvailable}, {@code onCapabilitiesChanged}, {@code onLinkPropertiesChanged},
 * {@code onBlockedStatusChanged} for a network that starts to satisfy them,
 * {@code onLost} when it goes (a default-network callback hears only the new network when
 * the default moves), and the two changed calls for a network that stays. The legacy
 * {@link #CONNECTIVITY_ACTION} broadcast goes to the app's receivers when the network
 * connects, moves or disconnects. It is sticky: the service publishes the current state when
 * it starts (disconnected Ethernet while offline), so a receiver registered later hears it
 * at once.
 *
 * <p>The network's HTTP proxy is the one the user set in the hub's Networking page (Android's
 * Wi-Fi proxy settings, "Manual"; {@link Proxy#current}): {@link #getDefaultProxy} and the
 * link properties report it, and the JVM's {@code http.proxyHost}, {@code http.proxyPort} and
 * {@code http.nonProxyHosts} properties (and their {@code https} twins) follow it, as
 * Android's {@code Proxy.setHttpProxyConfiguration} sets them for every app, so the default
 * {@code ProxySelector} and {@code HttpURLConnection} use it. A change in the hub reaches the
 * running app ({@link #onProxyChanged}): the properties change, link-property callbacks hear
 * it and the sticky {@link Proxy#PROXY_CHANGE_ACTION} broadcast goes out.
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
        synchronized (mLock) {
            return mNetwork;
        }
    }
    @Deprecated public android.net.NetworkInfo getActiveNetworkInfo() {
        synchronized (mLock) {
            return mNetwork != null ? info(legacyType(mState), true) : null;
        }
    }
    @Deprecated public android.net.NetworkInfo[] getAllNetworkInfo() {
        synchronized (mLock) {
            return mNetwork != null ? new NetworkInfo[] {info(legacyType(mState), true)}
                    : new NetworkInfo[0];
        }
    }
    @Deprecated public android.net.Network[] getAllNetworks() {
        synchronized (mLock) {
            return mNetwork != null ? new Network[] {mNetwork} : new Network[0];
        }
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
        synchronized (mLock) {
            return mProxy;
        }
    }
    public android.net.LinkProperties getLinkProperties(android.net.Network p0) {
        synchronized (mLock) {
            return mNetwork != null && mNetwork.equals(p0) ? linkProperties(mState) : null;
        }
    }
    public int getMultipathPreference(android.net.Network p0) {
        return 0;
    }
    public android.net.NetworkCapabilities getNetworkCapabilities(android.net.Network p0) {
        synchronized (mLock) {
            return mNetwork != null && mNetwork.equals(p0) ? mState.capabilities() : null;
        }
    }
    /**
     * Wi-Fi and Ethernet (the device has both) always have an info, disconnected unless
     * connected (Wi-Fi counts as connected while a wireless link is, default or not); VPN
     * only while active; other types (mobile, Bluetooth, ...) none.
     */
    @Deprecated public android.net.NetworkInfo getNetworkInfo(int p0) {
        synchronized (mLock) {
            HostNetwork.State s = mState;
            boolean active = mNetwork != null;
            return switch (p0) {
                case TYPE_WIFI -> info(TYPE_WIFI, s.wifiIface != null);
                case TYPE_ETHERNET -> info(TYPE_ETHERNET,
                        active && s.has(NetworkCapabilities.TRANSPORT_ETHERNET));
                case TYPE_VPN -> active && s.has(NetworkCapabilities.TRANSPORT_VPN)
                        ? info(TYPE_VPN, true) : null;
                default -> null;
            };
        }
    }
    @Deprecated public android.net.NetworkInfo getNetworkInfo(android.net.Network p0) {
        synchronized (mLock) {
            return mNetwork != null && mNetwork.equals(p0)
                    ? info(mState.has(NetworkCapabilities.TRANSPORT_VPN) ? TYPE_VPN
                            : legacyType(mState), true)
                    : null;
        }
    }
    @Deprecated public int getNetworkPreference() {
        return TYPE_WIFI; // Android's default preference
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
        return getActiveNetwork() != null;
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
        synchronized (mLock) {
            if (!mCallbacks.removeIf(r -> r.callback == p0)) {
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

    private static ConnectivityManager sInstance;

    /** A registered callback: its request (null: the default network) and handler. */
    private record Registration(NetworkCallback callback, NetworkRequest request,
            android.os.Handler handler) {
        boolean matches(HostNetwork.State state) {
            return state.iface != null
                    && (request == null || request.canBeSatisfiedBy(state.capabilities()));
        }
    }

    /** Guards the fields below. */
    private final Object mLock = new Object();
    private final java.util.ArrayList<Registration> mCallbacks = new java.util.ArrayList<>();
    private HostNetwork.State mState;
    /** The default network; null while offline. */
    private Network mNetwork;
    /** The handle of the next new network (Android's netIds start at 100). */
    private long mNextHandle = 100;
    private volatile Network mBound;
    /** The HTTP proxy; null for none. */
    private ProxyInfo mProxy;
    /** {@link #defaultHandler}'s; null until first used. */
    private android.os.Handler mDefaultHandler;

    /** The process's connectivity service. */
    @droiduin.Internal
    public static synchronized ConnectivityManager get() {
        if (sInstance == null) {
            sInstance = new ConnectivityManager();
            sInstance.mProxy = Proxy.current();
            sInstance.mState = HostNetwork.current();
            if (sInstance.mState.iface != null) {
                sInstance.mNetwork = new Network(sInstance.mNextHandle++);
            }
            droiduin.app.Broadcasts.stick(broadcastIntent(sInstance.mNetwork, sInstance.mState));
            HostNetwork.addListener((old, next) -> sInstance.onChange(next));
        }
        return sInstance;
    }

    /**
     * Applies the user's HTTP proxy to the JVM's properties and keeps the sticky
     * {@link Proxy#PROXY_CHANGE_ACTION} broadcast describing it, as Android's system has it
     * from boot; the launcher calls this before the app's code runs.
     */
    @droiduin.Internal
    public static void initProxy() {
        ProxyInfo proxy = Proxy.current();
        Proxy.setHttpProxyConfiguration(proxy);
        droiduin.app.Broadcasts.stick(proxyIntent(proxy));
    }

    /**
     * Upcall from the natives' settings watcher (any thread): the user's HTTP proxy may have
     * changed. Applies it (see the class docs) when it did.
     */
    @droiduin.Internal
    public static void onProxyChanged() {
        ProxyInfo proxy = Proxy.current();
        ConnectivityManager cm = get();
        synchronized (cm.mLock) {
            if (java.util.Objects.equals(proxy, cm.mProxy)) {
                return;
            }
            HostNetwork.State state = cm.mState;
            LinkProperties old = cm.linkProperties(state);
            cm.mProxy = proxy;
            Proxy.setHttpProxyConfiguration(proxy);
            Network now = cm.mNetwork;
            LinkProperties lp = cm.linkProperties(state);
            for (Registration r : cm.mCallbacks) {
                if (r.matches(state) && !lp.equals(old)) {
                    cm.post(r, c -> c.onLinkPropertiesChanged(now, lp));
                }
            }
            android.app.Application app = droiduin.app.Services.application();
            if (app != null) {
                app.sendStickyBroadcast(proxyIntent(proxy));
            } else {
                droiduin.app.Broadcasts.stick(proxyIntent(proxy));
            }
        }
    }

    /** The {@link Proxy#PROXY_CHANGE_ACTION} intent for {@code proxy}. */
    private static android.content.Intent proxyIntent(ProxyInfo proxy) {
        android.content.Intent intent = new android.content.Intent(Proxy.PROXY_CHANGE_ACTION);
        intent.putExtra(Proxy.EXTRA_PROXY_INFO, proxy);
        return intent;
    }

    /** {@code state}'s link properties with the HTTP proxy; holds mLock or is starting. */
    private LinkProperties linkProperties(HostNetwork.State state) {
        LinkProperties lp = state.linkProperties();
        lp.setHttpProxy(mProxy);
        return lp;
    }

    /** The legacy {@code TYPE_*} of the default network: a VPN's is what it runs over. */
    private static int legacyType(HostNetwork.State s) {
        if (s.has(NetworkCapabilities.TRANSPORT_WIFI)) {
            return TYPE_WIFI;
        }
        if (s.has(NetworkCapabilities.TRANSPORT_VPN)) {
            return TYPE_VPN;
        }
        return TYPE_ETHERNET;
    }

    @SuppressWarnings("deprecation")
    private static NetworkInfo info(int type, boolean connected) {
        NetworkInfo info = new NetworkInfo(type, 0, switch (type) {
            case TYPE_WIFI -> "WIFI";
            case TYPE_ETHERNET -> "ETHERNET";
            default -> "VPN";
        }, "");
        info.setDetailedState(connected ? NetworkInfo.DetailedState.CONNECTED
                : NetworkInfo.DetailedState.DISCONNECTED, null, null);
        return info;
    }

    /** Registers {@code callback} and, if the network satisfies its request, reports it. */
    private void register(NetworkRequest request, final NetworkCallback callback,
            android.os.Handler handler) {
        java.util.Objects.requireNonNull(callback, "null NetworkCallback");
        Registration r = new Registration(callback, request,
                handler != null ? handler : defaultHandler());
        synchronized (mLock) {
            for (Registration other : mCallbacks) {
                if (other.callback == callback) {
                    throw new IllegalArgumentException("NetworkCallback was already registered");
                }
            }
            mCallbacks.add(r);
            if (r.matches(mState)) {
                available(r, mNetwork, mState);
            }
        }
    }

    /**
     * The handler of callbacks registered without one: AOSP's {@code getDefaultHandler}, on
     * the process's {@code ConnectivityThread}, started on first use.
     */
    private android.os.Handler defaultHandler() {
        synchronized (mLock) {
            if (mDefaultHandler == null) {
                android.os.HandlerThread t = new android.os.HandlerThread("ConnectivityThread");
                t.start();
                mDefaultHandler = new android.os.Handler(t.getLooper());
            }
            return mDefaultHandler;
        }
    }

    /** Posts the calls for a network that starts to satisfy {@code r}; holds mLock. */
    private void available(Registration r, Network network, HostNetwork.State state) {
        NetworkCapabilities caps = state.capabilities();
        LinkProperties lp = linkProperties(state);
        post(r, c -> {
            c.onAvailable(network);
            c.onCapabilitiesChanged(network, caps);
            c.onLinkPropertiesChanged(network, lp);
            c.onBlockedStatusChanged(network, false);
        });
    }

    /** Runs {@code call} on {@code r}'s handler while {@code r} is still registered. */
    private void post(Registration r, java.util.function.Consumer<NetworkCallback> call) {
        r.handler.post(() -> {
            synchronized (mLock) {
                if (!mCallbacks.contains(r)) {
                    return;
                }
            }
            call.accept(r.callback);
        });
    }

    /** The watcher saw the host change: tells the callbacks and the app's receivers. */
    private void onChange(HostNetwork.State next) {
        HostNetwork.State old;
        Network now;
        boolean moved;
        synchronized (mLock) {
            old = mState;
            Network network = mNetwork;
            moved = !java.util.Objects.equals(old.iface, next.iface);
            if (moved) {
                mNetwork = next.iface != null ? new Network(mNextHandle++) : null;
            }
            mState = next;
            now = mNetwork;
            for (Registration r : mCallbacks) {
                boolean was = r.matches(old);
                boolean is = r.matches(next);
                if (was && (!is || (moved && r.request != null))) {
                    final Network gone = network;
                    post(r, c -> c.onLost(gone));
                }
                if (is && (moved || !was)) {
                    available(r, now, next);
                } else if (is) {
                    NetworkCapabilities caps = next.capabilities();
                    if (!caps.equals(old.capabilities())) {
                        post(r, c -> c.onCapabilitiesChanged(now, caps));
                    }
                    LinkProperties lp = linkProperties(next);
                    if (!lp.equals(linkProperties(old))) {
                        post(r, c -> c.onLinkPropertiesChanged(now, lp));
                    }
                }
            }
            // Under the lock, which every posted call takes first: the broadcast is queued
            // before any call of this change runs, so whatever a callback posts (an onLost
            // that finishes the activity) comes after the receivers have it.
            if (moved) {
                broadcast(now, now != null ? next : old);
            }
        }
    }

    /**
     * Sends {@link #CONNECTIVITY_ACTION} for the new network {@code now} described by
     * {@code state}, or (null) for the lost one {@code state} described.
     */
    @SuppressWarnings("deprecation")
    private static void broadcast(Network now, HostNetwork.State state) {
        android.app.Application app = droiduin.app.Services.application();
        if (app != null) {
            app.sendStickyBroadcast(broadcastIntent(now, state));
        }
    }

    /** The {@link #CONNECTIVITY_ACTION} intent {@link #broadcast} sends. */
    @SuppressWarnings("deprecation")
    private static android.content.Intent broadcastIntent(Network now, HostNetwork.State state) {
        android.content.Intent intent = new android.content.Intent(CONNECTIVITY_ACTION);
        NetworkInfo info = info(legacyType(state), now != null);
        intent.putExtra(EXTRA_NETWORK_INFO, info);
        intent.putExtra(EXTRA_NETWORK_TYPE, info.getType());
        if (now == null) {
            intent.putExtra(EXTRA_NO_CONNECTIVITY, true);
        }
        return intent;
    }
}
