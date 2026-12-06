package android.net.wifi;

/**
 * The {@code wifi} service, mirroring the host's Wi-Fi ({@link android.net.HostNetwork}):
 * enabled when the host has a wireless link whose radio no rfkill switch blocks, and
 * connected while a wireless link is up. The connection info carries the network's SSID and
 * BSSID only when the app holds the location permission Android asks for (fine from API 29,
 * coarse or fine before), with real data (not "Allow privately") and location on; otherwise
 * they are redacted as on Android. {@link #WIFI_STATE_CHANGED_ACTION} and
 * {@link #NETWORK_STATE_CHANGED_ACTION} (sticky) reach the app's receivers when the radio or the
 * connection changes, and to {@link WifiStateChangedListener}s when the radio does. Apps can't
 * control Wi-Fi (as from Android 10): scans find nothing, no band or chip feature is reported
 * as supported (no TDLS, Passpoint, soft AP, Aware, RTT, WPA3...), calls that would change
 * state return false and do nothing, network suggestions are refused as for an app whose
 * "change Wi-Fi" access is off ({@code STATUS_NETWORK_SUGGESTIONS_ERROR_APP_DISALLOWED}), a
 * local-only hotspot fails, and calls reserved for settings, device owners or privileged apps
 * throw the service's {@code SecurityException}. Permissions are checked as the Wi-Fi service
 * checks them. Wi-Fi and multicast locks only keep their reference counts.
 */
public class WifiManager {
    public static final String ACTION_PICK_WIFI_NETWORK = "android.net.wifi.PICK_WIFI_NETWORK";
    public static final int ACTION_REMOVE_SUGGESTION_DISCONNECT = 2;
    public static final int ACTION_REMOVE_SUGGESTION_LINGER = 1;
    public static final String ACTION_REQUEST_SCAN_ALWAYS_AVAILABLE = "android.net.wifi.action.REQUEST_SCAN_ALWAYS_AVAILABLE";
    public static final String ACTION_WIFI_NETWORK_SUGGESTION_POST_CONNECTION = "android.net.wifi.action.WIFI_NETWORK_SUGGESTION_POST_CONNECTION";
    public static final String ACTION_WIFI_SCAN_AVAILABILITY_CHANGED = "android.net.wifi.action.WIFI_SCAN_AVAILABILITY_CHANGED";
    public static final String CHANNEL_DATA_KEY_FREQUENCY_MHZ = "CHANNEL_DATA_KEY_FREQUENCY_MHZ";
    public static final String CHANNEL_DATA_KEY_NUM_AP = "CHANNEL_DATA_KEY_NUM_AP";
    @Deprecated public static final int ERROR_AUTHENTICATING = 1;
    @Deprecated public static final String EXTRA_BSSID = "bssid";
    public static final String EXTRA_NETWORK_INFO = "networkInfo";
    public static final String EXTRA_NETWORK_SUGGESTION = "android.net.wifi.extra.NETWORK_SUGGESTION";
    public static final String EXTRA_NEW_RSSI = "newRssi";
    @Deprecated public static final String EXTRA_NEW_STATE = "newState";
    public static final String EXTRA_PREVIOUS_WIFI_STATE = "previous_wifi_state";
    public static final String EXTRA_RESULTS_UPDATED = "resultsUpdated";
    public static final String EXTRA_SCAN_AVAILABLE = "android.net.wifi.extra.SCAN_AVAILABLE";
    @Deprecated public static final String EXTRA_SUPPLICANT_CONNECTED = "connected";
    @Deprecated public static final String EXTRA_SUPPLICANT_ERROR = "supplicantError";
    @Deprecated public static final String EXTRA_WIFI_INFO = "wifiInfo";
    public static final String EXTRA_WIFI_STATE = "wifi_state";
    public static final int FLAG_SEND_DHCP_HOSTNAME_RESTRICTION_OPEN = 1;
    public static final int FLAG_SEND_DHCP_HOSTNAME_RESTRICTION_SECURE = 2;
    public static final String NETWORK_IDS_CHANGED_ACTION = "android.net.wifi.NETWORK_IDS_CHANGED";
    public static final String NETWORK_STATE_CHANGED_ACTION = "android.net.wifi.STATE_CHANGE";
    public static final int ROAMING_MODE_AGGRESSIVE = 2;
    public static final int ROAMING_MODE_NONE = 0;
    public static final int ROAMING_MODE_NORMAL = 1;
    public static final String RSSI_CHANGED_ACTION = "android.net.wifi.RSSI_CHANGED";
    public static final String SCAN_RESULTS_AVAILABLE_ACTION = "android.net.wifi.SCAN_RESULTS";
    public static final int STATUS_LOCAL_ONLY_CONNECTION_FAILURE_ASSOCIATION = 1;
    public static final int STATUS_LOCAL_ONLY_CONNECTION_FAILURE_AUTHENTICATION = 2;
    public static final int STATUS_LOCAL_ONLY_CONNECTION_FAILURE_IP_PROVISIONING = 3;
    public static final int STATUS_LOCAL_ONLY_CONNECTION_FAILURE_NOT_FOUND = 4;
    public static final int STATUS_LOCAL_ONLY_CONNECTION_FAILURE_NO_RESPONSE = 5;
    public static final int STATUS_LOCAL_ONLY_CONNECTION_FAILURE_UNKNOWN = 0;
    public static final int STATUS_LOCAL_ONLY_CONNECTION_FAILURE_USER_REJECT = 6;
    public static final int STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_DUPLICATE = 3;
    public static final int STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_EXCEEDS_MAX_PER_APP = 4;
    public static final int STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_INVALID = 7;
    public static final int STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_NOT_ALLOWED = 6;
    public static final int STATUS_NETWORK_SUGGESTIONS_ERROR_APP_DISALLOWED = 2;
    public static final int STATUS_NETWORK_SUGGESTIONS_ERROR_INTERNAL = 1;
    public static final int STATUS_NETWORK_SUGGESTIONS_ERROR_REMOVE_INVALID = 5;
    public static final int STATUS_NETWORK_SUGGESTIONS_ERROR_RESTRICTED_BY_ADMIN = 8;
    public static final int STATUS_NETWORK_SUGGESTIONS_SUCCESS = 0;
    public static final int STATUS_SUGGESTION_APPROVAL_APPROVED_BY_CARRIER_PRIVILEGE = 4;
    public static final int STATUS_SUGGESTION_APPROVAL_APPROVED_BY_USER = 2;
    public static final int STATUS_SUGGESTION_APPROVAL_PENDING = 1;
    public static final int STATUS_SUGGESTION_APPROVAL_REJECTED_BY_USER = 3;
    public static final int STATUS_SUGGESTION_APPROVAL_UNKNOWN = 0;
    public static final int STATUS_SUGGESTION_CONNECTION_FAILURE_ASSOCIATION = 1;
    public static final int STATUS_SUGGESTION_CONNECTION_FAILURE_AUTHENTICATION = 2;
    public static final int STATUS_SUGGESTION_CONNECTION_FAILURE_IP_PROVISIONING = 3;
    public static final int STATUS_SUGGESTION_CONNECTION_FAILURE_UNKNOWN = 0;
    @Deprecated public static final String SUPPLICANT_CONNECTION_CHANGE_ACTION = "android.net.wifi.supplicant.CONNECTION_CHANGE";
    @Deprecated public static final String SUPPLICANT_STATE_CHANGED_ACTION = "android.net.wifi.supplicant.STATE_CHANGE";
    public static final String UNKNOWN_SSID = "<unknown ssid>";
    public static final int WIFI_INTERFACE_TYPE_AP = 1;
    public static final int WIFI_INTERFACE_TYPE_AWARE = 2;
    public static final int WIFI_INTERFACE_TYPE_DIRECT = 3;
    public static final int WIFI_INTERFACE_TYPE_STA = 0;
    @Deprecated public static final int WIFI_MODE_FULL = 1;
    @Deprecated public static final int WIFI_MODE_FULL_HIGH_PERF = 3;
    public static final int WIFI_MODE_FULL_LOW_LATENCY = 4;
    @Deprecated public static final int WIFI_MODE_SCAN_ONLY = 2;
    public static final int WIFI_MULTI_INTERNET_MODE_DBS_AP = 1;
    public static final int WIFI_MULTI_INTERNET_MODE_DISABLED = 0;
    public static final int WIFI_MULTI_INTERNET_MODE_MULTI_AP = 2;
    public static final String WIFI_STATE_CHANGED_ACTION = "android.net.wifi.WIFI_STATE_CHANGED";
    public static final int WIFI_STATE_DISABLED = 1;
    public static final int WIFI_STATE_DISABLING = 0;
    public static final int WIFI_STATE_ENABLED = 3;
    public static final int WIFI_STATE_ENABLING = 2;
    public static final int WIFI_STATE_UNKNOWN = 4;
    @Deprecated public static final int WPS_AUTH_FAILURE = 6;
    @Deprecated public static final int WPS_OVERLAP_ERROR = 3;
    @Deprecated public static final int WPS_TIMED_OUT = 7;
    @Deprecated public static final int WPS_TKIP_ONLY_PROHIBITED = 5;
    @Deprecated public static final int WPS_WEP_PROHIBITED = 4;
    WifiManager(android.content.Context context) {
        mContext = context;
    }

    private final android.content.Context mContext;
    private static boolean sWatching;
    /** {@link #addWifiStateChangedListener} listeners (by identity) and their executors. */
    private static final java.util.Map<WifiStateChangedListener, java.util.concurrent.Executor>
            sStateListeners = new java.util.IdentityHashMap<>();

    /** The Wi-Fi manager of {@code context}. */
    @droiduin.Internal
    public static WifiManager create(android.content.Context context) {
        synchronized (WifiManager.class) {
            if (!sWatching) {
                sWatching = true;
                // The current state, sticky for receivers registered from now on.
                android.net.HostNetwork.State s = android.net.HostNetwork.current();
                droiduin.app.Broadcasts.stick(stateIntent(s, WIFI_STATE_UNKNOWN));
                droiduin.app.Broadcasts.stick(networkIntent(s));
                android.net.HostNetwork.addListener(WifiManager::onChange);
            }
        }
        return new WifiManager(context);
    }

    private static int state(android.net.HostNetwork.State s) {
        return s.wifiEnabled ? WIFI_STATE_ENABLED : WIFI_STATE_DISABLED;
    }

    /** Sends the Wi-Fi broadcasts (sticky, as Android's Wi-Fi service does) for a change. */
    @SuppressWarnings("deprecation")
    private static void onChange(android.net.HostNetwork.State old,
            android.net.HostNetwork.State next) {
        android.app.Application app = droiduin.app.Services.application();
        if (app == null) {
            return;
        }
        if (old.wifiEnabled != next.wifiEnabled) {
            app.sendStickyBroadcast(stateIntent(next, state(old)));
            synchronized (sStateListeners) {
                sStateListeners.forEach((listener, executor) ->
                        executor.execute(listener::onWifiStateChanged));
            }
        }
        if ((old.wifiIface != null) != (next.wifiIface != null)) {
            app.sendStickyBroadcast(networkIntent(next));
        }
    }

    private static android.content.Intent stateIntent(android.net.HostNetwork.State s,
            int previous) {
        android.content.Intent intent = new android.content.Intent(WIFI_STATE_CHANGED_ACTION);
        intent.putExtra(EXTRA_WIFI_STATE, state(s));
        intent.putExtra(EXTRA_PREVIOUS_WIFI_STATE, previous);
        return intent;
    }

    @SuppressWarnings("deprecation")
    private static android.content.Intent networkIntent(android.net.HostNetwork.State s) {
        android.net.NetworkInfo info = new android.net.NetworkInfo(
                android.net.ConnectivityManager.TYPE_WIFI, 0, "WIFI", "");
        info.setDetailedState(s.wifiIface != null
                ? android.net.NetworkInfo.DetailedState.CONNECTED
                : android.net.NetworkInfo.DetailedState.DISCONNECTED, null, null);
        android.content.Intent intent = new android.content.Intent(NETWORK_STATE_CHANGED_ACTION);
        intent.putExtra(EXTRA_NETWORK_INFO, info);
        return intent;
    }

    /**
     * Whether the app may see the network's name and BSSID, as Android's location check for
     * Wi-Fi decides; a real (not stand-in) look is recorded for the hub.
     */
    private boolean mayLocate() {
        int target = mContext.getApplicationInfo().targetSdkVersion;
        boolean permitted = granted(android.Manifest.permission.ACCESS_FINE_LOCATION)
                || (target < android.os.Build.VERSION_CODES.Q
                        && granted(android.Manifest.permission.ACCESS_COARSE_LOCATION));
        if (!permitted || droiduin.app.Permissions.isPrivate(mContext,
                droiduin.app.Permissions.LOCATION)) {
            return false;
        }
        android.location.LocationManager location =
                mContext.getSystemService(android.location.LocationManager.class);
        if (location == null || !location.isLocationEnabled()) {
            return false;
        }
        droiduin.app.Permissions.recordAccess(droiduin.app.Permissions.LOCATION);
        return true;
    }

    private boolean granted(String permission) {
        return mContext.checkSelfPermission(permission)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** Network byte order read little-endian, as Android packs IPv4 addresses in an int. */
    private static int packed(java.net.Inet4Address address) {
        byte[] b = address.getAddress();
        return (b[0] & 0xff) | (b[1] & 0xff) << 8 | (b[2] & 0xff) << 16 | (b[3] & 0xff) << 24;
    }

    private static int number(String s) {
        return s != null ? Integer.parseInt(s) : -1;
    }

    /** The Wi-Fi service's {@code enforceAccessPermission}. */
    private void enforceAccess() {
        mContext.enforceCallingOrSelfPermission(android.Manifest.permission.ACCESS_WIFI_STATE,
                "WifiService");
    }

    /** The Wi-Fi service's {@code enforceChangePermission}. */
    private void enforceChange() {
        mContext.enforceCallingOrSelfPermission(android.Manifest.permission.CHANGE_WIFI_STATE,
                "WifiService");
    }

    private boolean targetsBelow(int sdk) {
        return mContext.getApplicationInfo().targetSdkVersion < sdk;
    }

    /**
     * {@code WifiPermissionsUtil.enforceNearbyDevicesPermission} without its location part
     * (asked only for channel data): {@code NEARBY_WIFI_DEVICES} must be granted.
     */
    private void enforceNearbyDevices() {
        if (!granted(android.Manifest.permission.NEARBY_WIFI_DEVICES)) {
            throw new SecurityException("package=" + mContext.getOpPackageName() + " UID="
                    + android.os.Process.myUid() + " does not have nearby devices permission.");
        }
    }

    /**
     * {@code WifiPermissionsUtil.enforceLocationPermission}: fine location (coarse is enough
     * before API 29) and location on.
     */
    private void enforceLocation(String modeMessage) {
        boolean permitted = granted(android.Manifest.permission.ACCESS_FINE_LOCATION)
                || (targetsBelow(android.os.Build.VERSION_CODES.Q)
                        && granted(android.Manifest.permission.ACCESS_COARSE_LOCATION));
        if (!permitted) {
            throw new SecurityException("UID " + android.os.Process.myUid()
                    + " does not have Coarse/Fine Location permission");
        }
        android.location.LocationManager location =
                mContext.getSystemService(android.location.LocationManager.class);
        if (location == null || !location.isLocationEnabled()) {
            throw new SecurityException(modeMessage);
        }
    }

    /**
     * {@code addOrUpdateNetwork} for an app: configured networks belong to the device's
     * settings, so it fails (as for apps targeting Q and later).
     */
    private int addOrUpdateNetwork() {
        enforceChange();
        return -1;
    }

    /**
     * Usable or allowed channels: the service's checks (location before API 34, nearby devices
     * from it; a known band), then none, as no band is supported.
     */
    private java.util.List<WifiAvailableChannel> usableChannels(int band) {
        if (targetsBelow(android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE)) {
            android.location.LocationManager location =
                    mContext.getSystemService(android.location.LocationManager.class);
            if (location == null || !location.isLocationEnabled()) {
                throw new SecurityException("Location mode is disabled for the device");
            }
            if (!granted(android.Manifest.permission.ACCESS_FINE_LOCATION)) {
                throw new SecurityException("UID " + android.os.Process.myUid()
                        + " does not have location h/w permission");
            }
        } else {
            enforceNearbyDevices();
        }
        switch (band) {
            // WifiScanner's bands: unspecified, 2.4, 5 with DFS, both with DFS, 6,
            // 2.4/5 with DFS/6, 60, all.
            case 0, 1, 6, 7, 8, 15, 16, 31 -> {
            }
            default -> throw new IllegalArgumentException("Unsupported band: " + band);
        }
        return new java.util.ArrayList<>();
    }

    /**
     * A local-only hotspot request after the service's permission checks: there is no soft AP,
     * so the callback hears {@code ERROR_GENERIC} on the executor (the main thread by default).
     */
    private void startLocalOnlyHotspot(java.util.concurrent.Executor executor,
            LocalOnlyHotspotCallback callback, boolean custom) {
        if (!custom) {
            enforceChange();
        }
        if (targetsBelow(android.os.Build.VERSION_CODES.TIRAMISU)) {
            if (custom) {
                throw new SecurityException("WifiService: Permission denied");
            }
            enforceLocation("Location mode is not enabled.");
        } else {
            enforceNearbyDevices();
        }
        java.util.concurrent.Executor target = executor != null ? executor
                : mContext.getMainExecutor();
        if (callback != null) {
            target.execute(() -> callback.onFailed(LocalOnlyHotspotCallback.ERROR_GENERIC));
        }
    }

    /** AOSP's linear RSSI buckets between -100 and -55 dBm. */
    private static int legacySignalLevel(int rssi, int numLevels) {
        if (rssi <= -100) {
            return 0;
        } else if (rssi >= -55) {
            return numLevels - 1;
        }
        return (int) ((float) (rssi + 100) * (numLevels - 1) / 45);
    }
    public void addLocalOnlyConnectionFailureListener(java.util.concurrent.Executor p0, android.net.wifi.WifiManager.LocalOnlyConnectionFailureListener p1) {
        if (p1 == null) throw new IllegalArgumentException("Listener cannot be null");
        if (p0 == null) throw new IllegalArgumentException("Executor cannot be null");
        enforceAccess(); // never called: no local-only connections
    }
    @Deprecated public int addNetwork(android.net.wifi.WifiConfiguration p0) {
        if (p0 == null) {
            return -1;
        }
        p0.networkId = -1;
        return addOrUpdateNetwork();
    }
    public android.net.wifi.WifiManager.AddNetworkResult addNetworkPrivileged(android.net.wifi.WifiConfiguration p0) {
        if (p0 == null) throw new IllegalArgumentException("config cannot be null");
        throw new SecurityException("Caller is not a device owner, profile owner, system app,"
                + " or privileged app");
    }
    public int addNetworkSuggestions(java.util.List<android.net.wifi.WifiNetworkSuggestion> p0) {
        enforceChange();
        return STATUS_NETWORK_SUGGESTIONS_ERROR_APP_DISALLOWED;
    }
    public void addOrUpdatePasspointConfiguration(android.net.wifi.hotspot2.PasspointConfiguration p0) {
        enforceChange();
        throw new IllegalArgumentException(); // as for apps targeting R and later
    }
    public void addSuggestionConnectionStatusListener(java.util.concurrent.Executor p0, android.net.wifi.WifiManager.SuggestionConnectionStatusListener p1) {
        if (p1 == null) throw new IllegalArgumentException("Listener cannot be null");
        if (p0 == null) throw new IllegalArgumentException("Executor cannot be null");
        enforceAccess(); // never called: no suggestions are accepted
    }
    public void addSuggestionUserApprovalStatusListener(java.util.concurrent.Executor p0, android.net.wifi.WifiManager.SuggestionUserApprovalStatusListener p1) {
        if (p1 == null) throw new NullPointerException("Listener cannot be null");
        if (p0 == null) throw new NullPointerException("Executor cannot be null");
        enforceAccess(); // never called: no suggestions are accepted
    }
    public void addWifiStateChangedListener(java.util.concurrent.Executor p0, android.net.wifi.WifiManager.WifiStateChangedListener p1) {
        java.util.Objects.requireNonNull(p0);
        java.util.Objects.requireNonNull(p1);
        enforceAccess();
        synchronized (sStateListeners) {
            sStateListeners.putIfAbsent(p1, p0);
        }
    }
    public void allowAutojoinGlobal(boolean p0) {
        throw new SecurityException("Uid " + android.os.Process.myUid()
                + " is not allowed to set wifi global autojoin");
    }
    @Deprecated public static int calculateSignalLevel(int p0, int p1) {
        return legacySignalLevel(p0, p1);
    }
    public int calculateSignalLevel(int p0) {
        return legacySignalLevel(p0, getMaxSignalLevel() + 1);
    }
    @Deprecated public void cancelWps(android.net.wifi.WifiManager.WpsCallback p0) {
        if (p0 != null) {
            p0.onFailed(0); // ActionListener.FAILURE_INTERNAL_ERROR
        }
    }
    public static int compareSignalLevel(int p0, int p1) {
        return p0 - p1;
    }
    public android.net.wifi.WifiManager.MulticastLock createMulticastLock(String p0) {
        return new MulticastLock(p0);
    }
    public android.net.wifi.WifiManager.WifiLock createWifiLock(int p0, String p1) {
        return new WifiLock(p1);
    }
    @Deprecated public android.net.wifi.WifiManager.WifiLock createWifiLock(String p0) {
        return new WifiLock(p0);
    }
    @Deprecated public boolean disableNetwork(int p0) {
        return false;
    }
    public void disallowCurrentSuggestedNetwork(android.net.wifi.BlockingOption p0) {
        java.util.Objects.requireNonNull(p0, "blockingOption cannot be null");
        enforceChange(); // no network of the app's suggestions is ever current
    }
    @Deprecated public boolean disconnect() {
        return false;
    }
    @Deprecated public boolean enableNetwork(int p0, boolean p1) {
        return false;
    }
    public void flushPasspointAnqpCache() {
        throw new SecurityException("Requires one of the following permissions: "
                + "android.permission.NETWORK_SETTINGS, "
                + "android.permission.NETWORK_MANAGED_PROVISIONING, "
                + "android.permission.NETWORK_CARRIER_PROVISIONING.");
    }
    public java.util.List<android.net.wifi.WifiAvailableChannel> getAllowedChannels(int p0, int p1) {
        return usableChannels(p0);
    }
    public java.util.List<android.net.wifi.WifiConfiguration> getCallerConfiguredNetworks() {
        return java.util.Collections.emptyList();
    }
    public void getChannelData(java.util.concurrent.Executor p0, java.util.function.Consumer<java.util.List<android.os.Bundle>> p1) {
        java.util.Objects.requireNonNull(p0, "executor cannot be null");
        java.util.Objects.requireNonNull(p1, "resultsCallback cannot be null");
        enforceNearbyDevices();
        p0.execute(() -> p1.accept(java.util.Collections.emptyList()));
    }
    @Deprecated public java.util.List<android.net.wifi.WifiConfiguration> getConfiguredNetworks() {
        return java.util.Collections.emptyList();
    }
    @Deprecated public android.net.wifi.WifiInfo getConnectionInfo() {
        android.net.HostNetwork.State s = android.net.HostNetwork.current();
        if (s.wifiIface == null) {
            return new WifiInfo();
        }
        String[] link = s.wifiLink != null ? s.wifiLink : new String[6];
        boolean locate = mayLocate();
        int ip = s.wifiAddress != null ? packed(s.wifiAddress) : 0;
        return new WifiInfo(locate ? link[0] : null, locate ? link[1] : null, locate ? 0 : -1,
                number(link[2]), link[3] != null ? number(link[3]) : -127, number(link[4]),
                number(link[5]), ip);
    }
    /**
     * As Android's Wi-Fi service ({@code WifiServiceImpl.getDhcpInfo}) for the connected Wi-Fi
     * network: its IPv4 address and the first two IPv4 DNS servers, each packed as
     * {@link WifiInfo#getIpAddress}; all zeros without a Wi-Fi connection or IPv4. Android leaves
     * the netmask 0; the gateway, DHCP server and lease are 0 too, as the app's network view
     * reports no routes and no DHCP lease (see {@link android.net.LinkProperties}). Needs
     * {@code ACCESS_WIFI_STATE}.
     */
    @Deprecated public android.net.DhcpInfo getDhcpInfo() {
        mContext.enforceCallingOrSelfPermission(android.Manifest.permission.ACCESS_WIFI_STATE,
                "WifiService");
        android.net.DhcpInfo info = new android.net.DhcpInfo();
        android.net.HostNetwork.State s = android.net.HostNetwork.current();
        if (s.wifiIface == null || s.wifiAddress == null) {
            return info;
        }
        info.ipAddress = packed(s.wifiAddress);
        android.net.ConnectivityManager cm =
                mContext.getSystemService(android.net.ConnectivityManager.class);
        android.net.LinkProperties lp = cm != null
                ? cm.getLinkProperties(cm.getActiveNetwork()) : null;
        int found = 0;
        for (java.net.InetAddress dns : lp != null ? lp.getDnsServers()
                : java.util.List.<java.net.InetAddress>of()) {
            if (dns instanceof java.net.Inet4Address v4) {
                if (found == 0) {
                    info.dns1 = packed(v4);
                } else {
                    info.dns2 = packed(v4);
                }
                if (++found > 1) {
                    break;
                }
            }
        }
        return info;
    }
    public int getMaxNumberOfChannelsPerNetworkSpecifierRequest() {
        return 5; // config_wifiNetworkSpecifierMaxPreferredChannels
    }
    public int getMaxNumberOfNetworkSuggestionsPerApp() {
        android.app.ActivityManager am = mContext.getSystemService(android.app.ActivityManager.class);
        return am != null && am.isLowRamDevice() ? 256 : 1024;
    }
    public int getMaxSignalLevel() {
        return 4;
    }
    public void getMaxSupportedConcurrentTdlsSessions(java.util.concurrent.Executor p0, java.util.function.Consumer<java.lang.Integer> p1) {
        java.util.Objects.requireNonNull(p0, "executor cannot be null");
        java.util.Objects.requireNonNull(p1, "resultsCallback cannot be null");
        p0.execute(() -> p1.accept(-1)); // the HAL can't tell (no TDLS)
    }
    public java.util.List<android.net.wifi.WifiNetworkSuggestion> getNetworkSuggestions() {
        return java.util.Collections.emptyList();
    }
    public void getNumberOfEnabledTdlsSessions(java.util.concurrent.Executor p0, java.util.function.Consumer<java.lang.Integer> p1) {
        java.util.Objects.requireNonNull(p0, "executor cannot be null");
        java.util.Objects.requireNonNull(p1, "resultsCallback cannot be null");
        p0.execute(() -> p1.accept(0));
    }
    @Deprecated public java.util.List<android.net.wifi.hotspot2.PasspointConfiguration> getPasspointConfigurations() {
        return java.util.Collections.emptyList(); // the app installed none
    }
    public void getPerSsidRoamingModes(java.util.concurrent.Executor p0, java.util.function.Consumer<java.util.Map<java.lang.String, java.lang.Integer>> p1) {
        java.util.Objects.requireNonNull(p0, "executor cannot be null");
        java.util.Objects.requireNonNull(p1, "resultsCallback cannot be null");
        throw new SecurityException("Uid=" + android.os.Process.myUid()
                + " is not allowed to get roaming policies");
    }
    public java.util.List<android.net.wifi.ScanResult> getScanResults() {
        return java.util.Collections.emptyList();
    }
    public int getStaConcurrencyForMultiInternetMode() {
        enforceAccess();
        return WIFI_MULTI_INTERNET_MODE_DISABLED;
    }
    public java.util.List<android.net.wifi.WifiAvailableChannel> getUsableChannels(int p0, int p1) {
        return usableChannels(p0);
    }
    public int getWifiState() {
        return state(android.net.HostNetwork.current());
    }
    public boolean is24GHzBandSupported() {
        return false;
    }
    public boolean is5GHzBandSupported() {
        return false;
    }
    public boolean is60GHzBandSupported() {
        return false;
    }
    public boolean is6GHzBandSupported() {
        return false;
    }
    public boolean isAggressiveRoamingModeSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isAutoWakeupEnabled() {
        enforceAccess();
        return false;
    }
    public boolean isBridgedApConcurrencySupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isCarrierNetworkOffloadEnabled(int p0, boolean p1) {
        enforceAccess();
        return true; // the user setting's default
    }
    public boolean isD2dSupportedWhenInfraStaDisabled() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isDecoratedIdentitySupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    @Deprecated public boolean isDeviceToApRttSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isDualBandSimultaneousSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isEasyConnectDppAkmSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isEasyConnectEnrolleeResponderModeSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isEasyConnectSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isEnhancedOpenSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isEnhancedPowerReportingSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isMakeBeforeBreakWifiSwitchingSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isP2pSupported() {
        return false;
    }
    public boolean isPasspointTermsAndConditionsSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isPreferredNetworkOffloadSupported() {
        return false;
    }
    @Deprecated public boolean isScanAlwaysAvailable() {
        return false;
    }
    public boolean isScanThrottleEnabled() {
        return false;
    }
    public boolean isStaApConcurrencySupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isStaBridgedApConcurrencySupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isStaConcurrencyForLocalOnlyConnectionsSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isStaConcurrencyForMultiInternetSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public void isTdlsOperationCurrentlyAvailable(java.util.concurrent.Executor p0, java.util.function.Consumer<java.lang.Boolean> p1) {
        java.util.Objects.requireNonNull(p0, "executor cannot be null");
        java.util.Objects.requireNonNull(p1, "resultsCallback cannot be null");
        p0.execute(() -> p1.accept(false));
    }
    public boolean isTdlsSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isTidToLinkMappingNegotiationSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isTlsMinimumVersionSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isTlsV13Supported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isTrustOnFirstUseSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isWapiSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isWepSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isWifiDisplayR2Supported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isWifiEnabled() {
        return android.net.HostNetwork.current().wifiEnabled;
    }
    public boolean isWifiPasspointEnabled() {
        enforceAccess();
        return false;
    }
    public boolean isWifiStandardSupported(int p0) {
        return false;
    }
    public boolean isWpa3SaeH2eSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isWpa3SaePublicKeySupported() {
        return false; // false on every Android device
    }
    public boolean isWpa3SaeSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isWpa3SuiteBSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    public boolean isWpaPersonalSupported() {
        return false; // no Wi-Fi chip features (see the class comment)
    }
    @Deprecated public boolean pingSupplicant() {
        return isWifiEnabled();
    }
    public void queryAutojoinGlobal(java.util.concurrent.Executor p0, java.util.function.Consumer<java.lang.Boolean> p1) {
        java.util.Objects.requireNonNull(p0, "executor cannot be null");
        java.util.Objects.requireNonNull(p1, "resultsCallback cannot be null");
        throw new SecurityException("Uid " + android.os.Process.myUid()
                + " is not allowed to get wifi global autojoin");
    }
    public void querySendDhcpHostnameRestriction(java.util.concurrent.Executor p0, java.util.function.IntConsumer p1) {
        java.util.Objects.requireNonNull(p0, "executor cannot be null");
        java.util.Objects.requireNonNull(p1, "resultsCallback cannot be null");
        throw new SecurityException("Uid " + android.os.Process.myUid()
                + " is not allowed to query the global dhcp hostname restriction");
    }
    @Deprecated public boolean reassociate() {
        return false;
    }
    @Deprecated public boolean reconnect() {
        return false;
    }
    public void registerScanResultsCallback(java.util.concurrent.Executor p0, android.net.wifi.WifiManager.ScanResultsCallback p1) {
        if (p0 == null) throw new IllegalArgumentException("executor cannot be null");
        if (p1 == null) throw new IllegalArgumentException("callback cannot be null");
        enforceAccess(); // never called: apps can't scan
    }
    public void registerSubsystemRestartTrackingCallback(java.util.concurrent.Executor p0, android.net.wifi.WifiManager.SubsystemRestartTrackingCallback p1) {
        if (p0 == null) throw new IllegalArgumentException("executor must not be null");
        if (p1 == null) throw new IllegalArgumentException("callback must not be null");
        enforceAccess(); // never called: the host's Wi-Fi isn't restarted by us
    }
    public void removeLocalOnlyConnectionFailureListener(android.net.wifi.WifiManager.LocalOnlyConnectionFailureListener p0) {
        if (p0 == null) throw new IllegalArgumentException("Listener cannot be null");
    }
    @Deprecated public boolean removeNetwork(int p0) {
        enforceChange();
        return false;
    }
    public int removeNetworkSuggestions(java.util.List<android.net.wifi.WifiNetworkSuggestion> p0) {
        return removeNetworkSuggestions(p0, ACTION_REMOVE_SUGGESTION_DISCONNECT);
    }
    public int removeNetworkSuggestions(java.util.List<android.net.wifi.WifiNetworkSuggestion> p0, int p1) {
        enforceChange();
        return STATUS_NETWORK_SUGGESTIONS_ERROR_APP_DISALLOWED;
    }
    public boolean removeNonCallerConfiguredNetworks() {
        enforceChange();
        throw new SecurityException("Caller is not device owner or profile owner "
                + "of an organization owned device");
    }
    @Deprecated public void removePasspointConfiguration(String p0) {
        throw new IllegalArgumentException(); // the app installed none
    }
    public void removePerSsidRoamingMode(android.net.wifi.WifiSsid p0) {
        java.util.Objects.requireNonNull(p0, "ssid cannot be null");
        throw new SecurityException("Uid=" + android.os.Process.myUid() + " is not allowed "
                + "to remove roaming policies");
    }
    public void removeSuggestionConnectionStatusListener(android.net.wifi.WifiManager.SuggestionConnectionStatusListener p0) {
        if (p0 == null) throw new IllegalArgumentException("Listener cannot be null");
    }
    public void removeSuggestionUserApprovalStatusListener(android.net.wifi.WifiManager.SuggestionUserApprovalStatusListener p0) {
        if (p0 == null) throw new IllegalArgumentException("Listener cannot be null");
    }
    public void removeWifiStateChangedListener(android.net.wifi.WifiManager.WifiStateChangedListener p0) {
        java.util.Objects.requireNonNull(p0);
        synchronized (sStateListeners) {
            sStateListeners.remove(p0);
        }
    }
    public void reportCreateInterfaceImpact(int p0, boolean p1, java.util.concurrent.Executor p2, java.util.function.BiConsumer<java.lang.Boolean, java.util.Set<android.net.wifi.WifiManager.InterfaceCreationImpact>> p3) {
        java.util.Objects.requireNonNull(p2, "Non-null executor required");
        java.util.Objects.requireNonNull(p3, "Non-null resultCallback required");
        if (p0 != WIFI_INTERFACE_TYPE_STA && p0 != WIFI_INTERFACE_TYPE_AP
                && p0 != WIFI_INTERFACE_TYPE_AWARE && p0 != WIFI_INTERFACE_TYPE_DIRECT) {
            throw new IllegalArgumentException("Invalid interfaceType");
        }
        enforceAccess();
        throw new SecurityException("WifiService Uid " + android.os.Process.myUid()
                + " Missing MANAGE_WIFI_INTERFACES permission");
    }
    @Deprecated public boolean saveConfiguration() {
        return false;
    }
    public void setPerSsidRoamingMode(android.net.wifi.WifiSsid p0, int p1) {
        if (p1 < ROAMING_MODE_NONE || p1 > ROAMING_MODE_AGGRESSIVE) {
            throw new IllegalArgumentException("invalid roaming mode: " + p1);
        }
        java.util.Objects.requireNonNull(p0, "ssid cannot be null");
        if (p1 == ROAMING_MODE_AGGRESSIVE) {
            throw new UnsupportedOperationException("Aggressive roaming mode not supported");
        }
        throw new SecurityException("Uid=" + android.os.Process.myUid()
                + " is not allowed to add roaming policies");
    }
    public void setSendDhcpHostnameRestriction(int p0) {
        if ((p0 & ~(FLAG_SEND_DHCP_HOSTNAME_RESTRICTION_OPEN
                | FLAG_SEND_DHCP_HOSTNAME_RESTRICTION_SECURE)) != 0) {
            throw new IllegalArgumentException("Unknown dhcp hostname restriction flags: " + p0);
        }
        // AOSP's message, "query" included.
        throw new SecurityException("Uid " + android.os.Process.myUid()
                + " is not allowed to query the global dhcp hostname restriction");
    }
    public void setTdlsEnabled(java.net.InetAddress p0, boolean p1) {
        p0.getHostAddress(); // no TDLS link to set up
    }
    public void setTdlsEnabled(java.net.InetAddress p0, boolean p1, java.util.concurrent.Executor p2, java.util.function.Consumer<java.lang.Boolean> p3) {
        java.util.Objects.requireNonNull(p2, "executor cannot be null");
        java.util.Objects.requireNonNull(p3, "resultsCallback cannot be null");
        java.util.Objects.requireNonNull(p0, "remote IP address cannot be null");
        p2.execute(() -> p3.accept(false));
    }
    public void setTdlsEnabledWithMacAddress(String p0, boolean p1) {
        if (p0 == null) {
            throw new IllegalArgumentException("remoteMacAddress cannot be null");
        }
    }
    public void setTdlsEnabledWithMacAddress(String p0, boolean p1, java.util.concurrent.Executor p2, java.util.function.Consumer<java.lang.Boolean> p3) {
        java.util.Objects.requireNonNull(p2, "executor cannot be null");
        java.util.Objects.requireNonNull(p3, "resultsCallback cannot be null");
        java.util.Objects.requireNonNull(p0, "remote Mac address cannot be null");
        p2.execute(() -> p3.accept(false));
    }
    @Deprecated public boolean setWifiEnabled(boolean p0) {
        return false; // as for apps targeting Q and later
    }
    public void startLocalOnlyHotspot(android.net.wifi.WifiManager.LocalOnlyHotspotCallback p0, android.os.Handler p1) {
        startLocalOnlyHotspot(p1 == null ? null : p1::post, p0, false);
    }
    public void startLocalOnlyHotspotWithConfiguration(android.net.wifi.SoftApConfiguration p0, java.util.concurrent.Executor p1, android.net.wifi.WifiManager.LocalOnlyHotspotCallback p2) {
        java.util.Objects.requireNonNull(p0);
        java.util.Objects.requireNonNull(p1);
        java.util.Objects.requireNonNull(p2);
        startLocalOnlyHotspot(p1, p2, true);
    }
    @Deprecated public boolean startScan() {
        return false;
    }
    @Deprecated public void startWps(android.net.wifi.WpsInfo p0, android.net.wifi.WifiManager.WpsCallback p1) {
        if (p1 != null) {
            p1.onFailed(0); // ActionListener.FAILURE_INTERNAL_ERROR
        }
    }
    public void unregisterScanResultsCallback(android.net.wifi.WifiManager.ScanResultsCallback p0) {
        if (p0 == null) throw new IllegalArgumentException("callback cannot be null");
    }
    public void unregisterSubsystemRestartTrackingCallback(android.net.wifi.WifiManager.SubsystemRestartTrackingCallback p0) {
        if (p0 == null) throw new IllegalArgumentException("callback must not be null");
    }
    @Deprecated public int updateNetwork(android.net.wifi.WifiConfiguration p0) {
        if (p0 == null || p0.networkId < 0) {
            return -1;
        }
        return addOrUpdateNetwork();
    }
    public boolean validateSoftApConfiguration(android.net.wifi.SoftApConfiguration p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("WifiManager: config can not be null");
        }
        return false; // no soft AP to run it on
    }
    public static final class AddNetworkResult implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.net.wifi.WifiManager.AddNetworkResult> CREATOR =
                new android.os.Parcelable.Creator<AddNetworkResult>() {
                    @Override
                    public AddNetworkResult createFromParcel(android.os.Parcel in) {
                        return new AddNetworkResult(in.readInt(), in.readInt());
                    }

                    @Override
                    public AddNetworkResult[] newArray(int size) {
                        return new AddNetworkResult[size];
                    }
                };
        public static final int STATUS_ADD_PASSPOINT_FAILURE = 3;
        public static final int STATUS_ADD_WIFI_CONFIG_FAILURE = 4;
        public static final int STATUS_FAILURE_UNKNOWN = 1;
        public static final int STATUS_FAILURE_UPDATE_NETWORK_KEYS = 9;
        public static final int STATUS_INVALID_CONFIGURATION = 5;
        public static final int STATUS_INVALID_CONFIGURATION_ENTERPRISE = 10;
        public static final int STATUS_NO_PERMISSION = 2;
        public static final int STATUS_NO_PERMISSION_MODIFY_CONFIG = 6;
        public static final int STATUS_NO_PERMISSION_MODIFY_MAC_RANDOMIZATION = 8;
        public static final int STATUS_NO_PERMISSION_MODIFY_PROXY_SETTING = 7;
        public static final int STATUS_SUCCESS = 0;
        public final int networkId;
        public final int statusCode;
        public AddNetworkResult(int p0, int p1) {
            statusCode = p0;
            networkId = p1;
        }
        public int describeContents() {
            return 0;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            p0.writeInt(statusCode);
            p0.writeInt(networkId);
        }
    }
    public static class InterfaceCreationImpact {
        private final int mInterfaceType;
        private final java.util.Set<String> mPackages;

        public InterfaceCreationImpact(int p0, java.util.Set<java.lang.String> p1) {
            mInterfaceType = p0;
            mPackages = p1;
        }
        public int getInterfaceType() {
            return mInterfaceType;
        }
        public java.util.Set<java.lang.String> getPackages() {
            return mPackages;
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(mInterfaceType, mPackages);
        }

        @Override
        public boolean equals(Object that) {
            return this == that || (that instanceof InterfaceCreationImpact other
                    && mInterfaceType == other.mInterfaceType
                    && java.util.Objects.equals(mPackages, other.mPackages));
        }
    }
    public static interface LocalOnlyConnectionFailureListener {
        public void onConnectionFailed(android.net.wifi.WifiNetworkSpecifier p0, int p1);
    }
    public static class LocalOnlyHotspotCallback {
        public static final int ERROR_GENERIC = 2;
        public static final int ERROR_INCOMPATIBLE_MODE = 3;
        public static final int ERROR_NO_CHANNEL = 1;
        public static final int ERROR_TETHERING_DISALLOWED = 4;
        public LocalOnlyHotspotCallback() {
        }
        public void onFailed(int p0) {
        }
        public void onStarted(android.net.wifi.WifiManager.LocalOnlyHotspotReservation p0) {
        }
        public void onStopped() {
        }
    }
    public class LocalOnlyHotspotReservation implements java.lang.AutoCloseable {
        LocalOnlyHotspotReservation() {
        }
        public void close() {
            // Never handed out: no hotspot starts.
        }
        public android.net.wifi.SoftApConfiguration getSoftApConfiguration() {
            return null;
        }
        @Deprecated public android.net.wifi.WifiConfiguration getWifiConfiguration() {
            return null;
        }
    }
    public class MulticastLock {
        // The host manages its own radio: the lock only keeps Android's reference counting.
        private final String tag;
        private int count;
        private boolean refCounted = true;
        MulticastLock(String tag) {
            this.tag = tag;
        }
        public synchronized void acquire() {
            count = refCounted ? count + 1 : 1;
        }
        public synchronized boolean isHeld() {
            return count > 0;
        }
        public synchronized void release() {
            if (count == 0 && refCounted) throw new RuntimeException("MulticastLock under-locked " + tag);
            count = refCounted ? count - 1 : 0;
        }
        public synchronized void setReferenceCounted(boolean p0) {
            refCounted = p0;
        }
    }
    public abstract static class ScanResultsCallback {
        public ScanResultsCallback() {
        }
        public abstract void onScanResultsAvailable();
    }
    public abstract static class SubsystemRestartTrackingCallback {
        public SubsystemRestartTrackingCallback() {
        }
        public abstract void onSubsystemRestarted();
        public abstract void onSubsystemRestarting();
    }
    public static interface SuggestionConnectionStatusListener {
        public void onConnectionStatus(android.net.wifi.WifiNetworkSuggestion p0, int p1);
    }
    public static interface SuggestionUserApprovalStatusListener {
        public void onUserApprovalStatusChange(int p0);
    }
    public class WifiLock {
        // The host manages its own radio: the lock only keeps Android's reference counting.
        private final String tag;
        private int count;
        private boolean refCounted = true;
        WifiLock(String tag) {
            this.tag = tag;
        }
        public synchronized void acquire() {
            count = refCounted ? count + 1 : 1;
        }
        public synchronized boolean isHeld() {
            return count > 0;
        }
        public synchronized void release() {
            if (count == 0 && refCounted) throw new RuntimeException("WifiLock under-locked " + tag);
            count = refCounted ? count - 1 : 0;
        }
        public synchronized void setReferenceCounted(boolean p0) {
            refCounted = p0;
        }
        public void setWorkSource(android.os.WorkSource p0) {
        }
    }
    public static interface WifiStateChangedListener {
        public void onWifiStateChanged();
    }
    @Deprecated public abstract static class WpsCallback {
        @Deprecated public WpsCallback() {
        }
        @Deprecated public abstract void onFailed(int p0);
        @Deprecated public abstract void onStarted(String p0);
        @Deprecated public abstract void onSucceeded();
    }
}
