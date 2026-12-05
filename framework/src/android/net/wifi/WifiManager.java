package android.net.wifi;

/**
 * The {@code wifi} service, mirroring the host's Wi-Fi ({@link android.net.HostNetwork}):
 * enabled when the host has a wireless link whose radio no rfkill switch blocks, and
 * connected while a wireless link is up. The connection info carries the network's SSID and
 * BSSID only when the app holds the location permission Android asks for (fine from API 29,
 * coarse or fine before), with real data (not "Allow privately") and location on; otherwise
 * they are redacted as on Android. {@link #WIFI_STATE_CHANGED_ACTION} and
 * {@link #NETWORK_STATE_CHANGED_ACTION} (sticky) reach the app's receivers when the radio or the
 * connection changes. Apps can't control Wi-Fi (as from Android 10): scans find nothing, no
 * band or feature is reported as supported, and calls that would change state return false
 * and do nothing. Wi-Fi and multicast locks only keep their reference counts.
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
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#addLocalOnlyConnectionFailureListener(java.util.concurrent.Executor,android.net.wifi.WifiManager.LocalOnlyConnectionFailureListener)");
    }
    @Deprecated public int addNetwork(android.net.wifi.WifiConfiguration p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#addNetwork(android.net.wifi.WifiConfiguration)");
    }
    public android.net.wifi.WifiManager.AddNetworkResult addNetworkPrivileged(android.net.wifi.WifiConfiguration p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#addNetworkPrivileged(android.net.wifi.WifiConfiguration)");
    }
    public int addNetworkSuggestions(java.util.List<android.net.wifi.WifiNetworkSuggestion> p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#addNetworkSuggestions(java.util.List)");
    }
    public void addOrUpdatePasspointConfiguration(android.net.wifi.hotspot2.PasspointConfiguration p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#addOrUpdatePasspointConfiguration(android.net.wifi.hotspot2.PasspointConfiguration)");
    }
    public void addSuggestionConnectionStatusListener(java.util.concurrent.Executor p0, android.net.wifi.WifiManager.SuggestionConnectionStatusListener p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#addSuggestionConnectionStatusListener(java.util.concurrent.Executor,android.net.wifi.WifiManager.SuggestionConnectionStatusListener)");
    }
    public void addSuggestionUserApprovalStatusListener(java.util.concurrent.Executor p0, android.net.wifi.WifiManager.SuggestionUserApprovalStatusListener p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#addSuggestionUserApprovalStatusListener(java.util.concurrent.Executor,android.net.wifi.WifiManager.SuggestionUserApprovalStatusListener)");
    }
    public void addWifiStateChangedListener(java.util.concurrent.Executor p0, android.net.wifi.WifiManager.WifiStateChangedListener p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#addWifiStateChangedListener(java.util.concurrent.Executor,android.net.wifi.WifiManager.WifiStateChangedListener)");
    }
    public void allowAutojoinGlobal(boolean p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#allowAutojoinGlobal(boolean)");
    }
    @Deprecated public static int calculateSignalLevel(int p0, int p1) {
        return legacySignalLevel(p0, p1);
    }
    public int calculateSignalLevel(int p0) {
        return legacySignalLevel(p0, getMaxSignalLevel() + 1);
    }
    @Deprecated public void cancelWps(android.net.wifi.WifiManager.WpsCallback p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#cancelWps(android.net.wifi.WifiManager.WpsCallback)");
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
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#disallowCurrentSuggestedNetwork(android.net.wifi.BlockingOption)");
    }
    @Deprecated public boolean disconnect() {
        return false;
    }
    @Deprecated public boolean enableNetwork(int p0, boolean p1) {
        return false;
    }
    public void flushPasspointAnqpCache() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#flushPasspointAnqpCache()");
    }
    public java.util.List<android.net.wifi.WifiAvailableChannel> getAllowedChannels(int p0, int p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#getAllowedChannels(int,int)");
    }
    public java.util.List<android.net.wifi.WifiConfiguration> getCallerConfiguredNetworks() {
        return java.util.Collections.emptyList();
    }
    public void getChannelData(java.util.concurrent.Executor p0, java.util.function.Consumer<java.util.List<android.os.Bundle>> p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#getChannelData(java.util.concurrent.Executor,java.util.function.Consumer)");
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
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#getMaxNumberOfChannelsPerNetworkSpecifierRequest()");
    }
    public int getMaxNumberOfNetworkSuggestionsPerApp() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#getMaxNumberOfNetworkSuggestionsPerApp()");
    }
    public int getMaxSignalLevel() {
        return 4;
    }
    public void getMaxSupportedConcurrentTdlsSessions(java.util.concurrent.Executor p0, java.util.function.Consumer<java.lang.Integer> p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#getMaxSupportedConcurrentTdlsSessions(java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    public java.util.List<android.net.wifi.WifiNetworkSuggestion> getNetworkSuggestions() {
        return java.util.Collections.emptyList();
    }
    public void getNumberOfEnabledTdlsSessions(java.util.concurrent.Executor p0, java.util.function.Consumer<java.lang.Integer> p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#getNumberOfEnabledTdlsSessions(java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    @Deprecated public java.util.List<android.net.wifi.hotspot2.PasspointConfiguration> getPasspointConfigurations() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#getPasspointConfigurations()");
    }
    public void getPerSsidRoamingModes(java.util.concurrent.Executor p0, java.util.function.Consumer<java.util.Map<java.lang.String, java.lang.Integer>> p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#getPerSsidRoamingModes(java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    public java.util.List<android.net.wifi.ScanResult> getScanResults() {
        return java.util.Collections.emptyList();
    }
    public int getStaConcurrencyForMultiInternetMode() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#getStaConcurrencyForMultiInternetMode()");
    }
    public java.util.List<android.net.wifi.WifiAvailableChannel> getUsableChannels(int p0, int p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#getUsableChannels(int,int)");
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
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isAggressiveRoamingModeSupported()");
    }
    public boolean isAutoWakeupEnabled() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isAutoWakeupEnabled()");
    }
    public boolean isBridgedApConcurrencySupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isBridgedApConcurrencySupported()");
    }
    public boolean isCarrierNetworkOffloadEnabled(int p0, boolean p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isCarrierNetworkOffloadEnabled(int,boolean)");
    }
    public boolean isD2dSupportedWhenInfraStaDisabled() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isD2dSupportedWhenInfraStaDisabled()");
    }
    public boolean isDecoratedIdentitySupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isDecoratedIdentitySupported()");
    }
    @Deprecated public boolean isDeviceToApRttSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isDeviceToApRttSupported()");
    }
    public boolean isDualBandSimultaneousSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isDualBandSimultaneousSupported()");
    }
    public boolean isEasyConnectDppAkmSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isEasyConnectDppAkmSupported()");
    }
    public boolean isEasyConnectEnrolleeResponderModeSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isEasyConnectEnrolleeResponderModeSupported()");
    }
    public boolean isEasyConnectSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isEasyConnectSupported()");
    }
    public boolean isEnhancedOpenSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isEnhancedOpenSupported()");
    }
    public boolean isEnhancedPowerReportingSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isEnhancedPowerReportingSupported()");
    }
    public boolean isMakeBeforeBreakWifiSwitchingSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isMakeBeforeBreakWifiSwitchingSupported()");
    }
    public boolean isP2pSupported() {
        return false;
    }
    public boolean isPasspointTermsAndConditionsSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isPasspointTermsAndConditionsSupported()");
    }
    public boolean isPreferredNetworkOffloadSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isPreferredNetworkOffloadSupported()");
    }
    @Deprecated public boolean isScanAlwaysAvailable() {
        return false;
    }
    public boolean isScanThrottleEnabled() {
        return false;
    }
    public boolean isStaApConcurrencySupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isStaApConcurrencySupported()");
    }
    public boolean isStaBridgedApConcurrencySupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isStaBridgedApConcurrencySupported()");
    }
    public boolean isStaConcurrencyForLocalOnlyConnectionsSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isStaConcurrencyForLocalOnlyConnectionsSupported()");
    }
    public boolean isStaConcurrencyForMultiInternetSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isStaConcurrencyForMultiInternetSupported()");
    }
    public void isTdlsOperationCurrentlyAvailable(java.util.concurrent.Executor p0, java.util.function.Consumer<java.lang.Boolean> p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isTdlsOperationCurrentlyAvailable(java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    public boolean isTdlsSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isTdlsSupported()");
    }
    public boolean isTidToLinkMappingNegotiationSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isTidToLinkMappingNegotiationSupported()");
    }
    public boolean isTlsMinimumVersionSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isTlsMinimumVersionSupported()");
    }
    public boolean isTlsV13Supported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isTlsV13Supported()");
    }
    public boolean isTrustOnFirstUseSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isTrustOnFirstUseSupported()");
    }
    public boolean isWapiSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isWapiSupported()");
    }
    public boolean isWepSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isWepSupported()");
    }
    public boolean isWifiDisplayR2Supported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isWifiDisplayR2Supported()");
    }
    public boolean isWifiEnabled() {
        return android.net.HostNetwork.current().wifiEnabled;
    }
    public boolean isWifiPasspointEnabled() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isWifiPasspointEnabled()");
    }
    public boolean isWifiStandardSupported(int p0) {
        return false;
    }
    public boolean isWpa3SaeH2eSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isWpa3SaeH2eSupported()");
    }
    public boolean isWpa3SaePublicKeySupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isWpa3SaePublicKeySupported()");
    }
    public boolean isWpa3SaeSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isWpa3SaeSupported()");
    }
    public boolean isWpa3SuiteBSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isWpa3SuiteBSupported()");
    }
    public boolean isWpaPersonalSupported() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#isWpaPersonalSupported()");
    }
    @Deprecated public boolean pingSupplicant() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#pingSupplicant()");
    }
    public void queryAutojoinGlobal(java.util.concurrent.Executor p0, java.util.function.Consumer<java.lang.Boolean> p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#queryAutojoinGlobal(java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    public void querySendDhcpHostnameRestriction(java.util.concurrent.Executor p0, java.util.function.IntConsumer p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#querySendDhcpHostnameRestriction(java.util.concurrent.Executor,java.util.function.IntConsumer)");
    }
    @Deprecated public boolean reassociate() {
        return false;
    }
    @Deprecated public boolean reconnect() {
        return false;
    }
    public void registerScanResultsCallback(java.util.concurrent.Executor p0, android.net.wifi.WifiManager.ScanResultsCallback p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#registerScanResultsCallback(java.util.concurrent.Executor,android.net.wifi.WifiManager.ScanResultsCallback)");
    }
    public void registerSubsystemRestartTrackingCallback(java.util.concurrent.Executor p0, android.net.wifi.WifiManager.SubsystemRestartTrackingCallback p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#registerSubsystemRestartTrackingCallback(java.util.concurrent.Executor,android.net.wifi.WifiManager.SubsystemRestartTrackingCallback)");
    }
    public void removeLocalOnlyConnectionFailureListener(android.net.wifi.WifiManager.LocalOnlyConnectionFailureListener p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#removeLocalOnlyConnectionFailureListener(android.net.wifi.WifiManager.LocalOnlyConnectionFailureListener)");
    }
    @Deprecated public boolean removeNetwork(int p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#removeNetwork(int)");
    }
    public int removeNetworkSuggestions(java.util.List<android.net.wifi.WifiNetworkSuggestion> p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#removeNetworkSuggestions(java.util.List)");
    }
    public int removeNetworkSuggestions(java.util.List<android.net.wifi.WifiNetworkSuggestion> p0, int p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#removeNetworkSuggestions(java.util.List,int)");
    }
    public boolean removeNonCallerConfiguredNetworks() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#removeNonCallerConfiguredNetworks()");
    }
    @Deprecated public void removePasspointConfiguration(String p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#removePasspointConfiguration(java.lang.String)");
    }
    public void removePerSsidRoamingMode(android.net.wifi.WifiSsid p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#removePerSsidRoamingMode(android.net.wifi.WifiSsid)");
    }
    public void removeSuggestionConnectionStatusListener(android.net.wifi.WifiManager.SuggestionConnectionStatusListener p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#removeSuggestionConnectionStatusListener(android.net.wifi.WifiManager.SuggestionConnectionStatusListener)");
    }
    public void removeSuggestionUserApprovalStatusListener(android.net.wifi.WifiManager.SuggestionUserApprovalStatusListener p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#removeSuggestionUserApprovalStatusListener(android.net.wifi.WifiManager.SuggestionUserApprovalStatusListener)");
    }
    public void removeWifiStateChangedListener(android.net.wifi.WifiManager.WifiStateChangedListener p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#removeWifiStateChangedListener(android.net.wifi.WifiManager.WifiStateChangedListener)");
    }
    public void reportCreateInterfaceImpact(int p0, boolean p1, java.util.concurrent.Executor p2, java.util.function.BiConsumer<java.lang.Boolean, java.util.Set<android.net.wifi.WifiManager.InterfaceCreationImpact>> p3) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#reportCreateInterfaceImpact(int,boolean,java.util.concurrent.Executor,java.util.function.BiConsumer)");
    }
    @Deprecated public boolean saveConfiguration() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#saveConfiguration()");
    }
    public void setPerSsidRoamingMode(android.net.wifi.WifiSsid p0, int p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#setPerSsidRoamingMode(android.net.wifi.WifiSsid,int)");
    }
    public void setSendDhcpHostnameRestriction(int p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#setSendDhcpHostnameRestriction(int)");
    }
    public void setTdlsEnabled(java.net.InetAddress p0, boolean p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#setTdlsEnabled(java.net.InetAddress,boolean)");
    }
    public void setTdlsEnabled(java.net.InetAddress p0, boolean p1, java.util.concurrent.Executor p2, java.util.function.Consumer<java.lang.Boolean> p3) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#setTdlsEnabled(java.net.InetAddress,boolean,java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    public void setTdlsEnabledWithMacAddress(String p0, boolean p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#setTdlsEnabledWithMacAddress(java.lang.String,boolean)");
    }
    public void setTdlsEnabledWithMacAddress(String p0, boolean p1, java.util.concurrent.Executor p2, java.util.function.Consumer<java.lang.Boolean> p3) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#setTdlsEnabledWithMacAddress(java.lang.String,boolean,java.util.concurrent.Executor,java.util.function.Consumer)");
    }
    @Deprecated public boolean setWifiEnabled(boolean p0) {
        return false; // as for apps targeting Q and later
    }
    public void startLocalOnlyHotspot(android.net.wifi.WifiManager.LocalOnlyHotspotCallback p0, android.os.Handler p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#startLocalOnlyHotspot(android.net.wifi.WifiManager.LocalOnlyHotspotCallback,android.os.Handler)");
    }
    public void startLocalOnlyHotspotWithConfiguration(android.net.wifi.SoftApConfiguration p0, java.util.concurrent.Executor p1, android.net.wifi.WifiManager.LocalOnlyHotspotCallback p2) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#startLocalOnlyHotspotWithConfiguration(android.net.wifi.SoftApConfiguration,java.util.concurrent.Executor,android.net.wifi.WifiManager.LocalOnlyHotspotCallback)");
    }
    @Deprecated public boolean startScan() {
        return false;
    }
    @Deprecated public void startWps(android.net.wifi.WpsInfo p0, android.net.wifi.WifiManager.WpsCallback p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#startWps(android.net.wifi.WpsInfo,android.net.wifi.WifiManager.WpsCallback)");
    }
    public void unregisterScanResultsCallback(android.net.wifi.WifiManager.ScanResultsCallback p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#unregisterScanResultsCallback(android.net.wifi.WifiManager.ScanResultsCallback)");
    }
    public void unregisterSubsystemRestartTrackingCallback(android.net.wifi.WifiManager.SubsystemRestartTrackingCallback p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#unregisterSubsystemRestartTrackingCallback(android.net.wifi.WifiManager.SubsystemRestartTrackingCallback)");
    }
    @Deprecated public int updateNetwork(android.net.wifi.WifiConfiguration p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#updateNetwork(android.net.wifi.WifiConfiguration)");
    }
    public boolean validateSoftApConfiguration(android.net.wifi.SoftApConfiguration p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiManager#validateSoftApConfiguration(android.net.wifi.SoftApConfiguration)");
    }
    public static final class AddNetworkResult implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.net.wifi.WifiManager.AddNetworkResult> CREATOR = null;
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
            throw new droiduin.NotImplemented("android.net.wifi.WifiManager.AddNetworkResult#<init>(int,int)");
        }
        public int describeContents() {
            throw new droiduin.NotImplemented("android.net.wifi.WifiManager.AddNetworkResult#describeContents()");
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.net.wifi.WifiManager.AddNetworkResult#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static class InterfaceCreationImpact {
        public InterfaceCreationImpact(int p0, java.util.Set<java.lang.String> p1) {
            throw new droiduin.NotImplemented("android.net.wifi.WifiManager.InterfaceCreationImpact#<init>(int,java.util.Set)");
        }
        public int getInterfaceType() {
            throw new droiduin.NotImplemented("android.net.wifi.WifiManager.InterfaceCreationImpact#getInterfaceType()");
        }
        public java.util.Set<java.lang.String> getPackages() {
            throw new droiduin.NotImplemented("android.net.wifi.WifiManager.InterfaceCreationImpact#getPackages()");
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
            throw new droiduin.NotImplemented("android.net.wifi.WifiManager.LocalOnlyHotspotCallback#<init>()");
        }
        public void onFailed(int p0) {
            throw new droiduin.NotImplemented("android.net.wifi.WifiManager.LocalOnlyHotspotCallback#onFailed(int)");
        }
        public void onStarted(android.net.wifi.WifiManager.LocalOnlyHotspotReservation p0) {
            throw new droiduin.NotImplemented("android.net.wifi.WifiManager.LocalOnlyHotspotCallback#onStarted(android.net.wifi.WifiManager.LocalOnlyHotspotReservation)");
        }
        public void onStopped() {
            throw new droiduin.NotImplemented("android.net.wifi.WifiManager.LocalOnlyHotspotCallback#onStopped()");
        }
    }
    public class LocalOnlyHotspotReservation implements java.lang.AutoCloseable {
        LocalOnlyHotspotReservation() {
        }
        public void close() {
            throw new droiduin.NotImplemented("android.net.wifi.WifiManager.LocalOnlyHotspotReservation#close()");
        }
        public android.net.wifi.SoftApConfiguration getSoftApConfiguration() {
            throw new droiduin.NotImplemented("android.net.wifi.WifiManager.LocalOnlyHotspotReservation#getSoftApConfiguration()");
        }
        @Deprecated public android.net.wifi.WifiConfiguration getWifiConfiguration() {
            throw new droiduin.NotImplemented("android.net.wifi.WifiManager.LocalOnlyHotspotReservation#getWifiConfiguration()");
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
