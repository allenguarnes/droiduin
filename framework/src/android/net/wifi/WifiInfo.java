package android.net.wifi;

/**
 * The Wi-Fi connection {@link WifiManager#getConnectionInfo} reports: disconnected (unknown
 * SSID, no BSSID, network id -1, invalid RSSI, unknown link speed and frequency), or the
 * host's Wi-Fi link with what nl80211 tells about it. The SSID, BSSID and network id are
 * redacted as Android does when the app may not see them. The MAC address is always Android's
 * stand-in.
 */
public class WifiInfo implements android.os.Parcelable, android.net.TransportInfo {
    public static final String FREQUENCY_UNITS = "MHz";
    public static final String LINK_SPEED_UNITS = "Mbps";
    public static final int LINK_SPEED_UNKNOWN = -1;
    public static final int SECURITY_TYPE_DPP = 13;
    public static final int SECURITY_TYPE_EAP = 3;
    public static final int SECURITY_TYPE_EAP_WPA3_ENTERPRISE = 9;
    public static final int SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT = 5;
    public static final int SECURITY_TYPE_OPEN = 0;
    public static final int SECURITY_TYPE_OSEN = 10;
    public static final int SECURITY_TYPE_OWE = 6;
    public static final int SECURITY_TYPE_PASSPOINT_R1_R2 = 11;
    public static final int SECURITY_TYPE_PASSPOINT_R3 = 12;
    public static final int SECURITY_TYPE_PSK = 2;
    public static final int SECURITY_TYPE_SAE = 4;
    public static final int SECURITY_TYPE_UNKNOWN = -1;
    public static final int SECURITY_TYPE_WAPI_CERT = 8;
    public static final int SECURITY_TYPE_WAPI_PSK = 7;
    public static final int SECURITY_TYPE_WEP = 1;
    WifiInfo() {
    }

    /** A connected info; {@code ssid}/{@code bssid} null when redacted, -1 for unknown numbers. */
    WifiInfo(String ssid, String bssid, int networkId, int frequency, int rssi, int txMbps,
            int rxMbps, int ipAddress) {
        mConnected = true;
        mSsid = ssid != null ? ssid : WifiManager.UNKNOWN_SSID;
        mBssid = bssid != null ? bssid : DEFAULT_MAC;
        mNetworkId = networkId;
        mFrequency = frequency;
        mRssi = rssi;
        mTxMbps = txMbps;
        mRxMbps = rxMbps;
        mIpAddress = ipAddress;
    }

    /** Android's stand-in for a hidden MAC address or BSSID. */
    static final String DEFAULT_MAC = "02:00:00:00:00:00";
    private static final int INVALID_RSSI = -127;
    private boolean mConnected;
    private String mSsid = WifiManager.UNKNOWN_SSID;
    private String mBssid;
    private int mNetworkId = -1;
    private int mFrequency = -1;
    private int mRssi = INVALID_RSSI;
    private int mTxMbps = LINK_SPEED_UNKNOWN;
    private int mRxMbps = LINK_SPEED_UNKNOWN;
    private int mIpAddress;

    @Override
    public String toString() {
        return "SSID: " + mSsid + ", BSSID: " + mBssid + ", Supplicant state: "
                + getSupplicantState() + ", RSSI: " + mRssi + ", Link speed: " + mTxMbps
                + "Mbps, Frequency: " + mFrequency + "MHz, Net ID: " + mNetworkId;
    }
    public int describeContents() {
        return 0;
    }
    public java.util.List<android.net.wifi.MloLink> getAffiliatedMloLinks() {
        return java.util.Collections.emptyList();
    }
    public android.net.MacAddress getApMldMacAddress() {
        return null;
    }
    public int getApMloLinkId() {
        return -1;
    }
    public long getApplicableRedactions() {
        throw new droiduin.NotImplemented("android.net.wifi.WifiInfo#getApplicableRedactions()");
    }
    public java.util.List<android.net.wifi.MloLink> getAssociatedMloLinks() {
        return java.util.Collections.emptyList();
    }
    public String getBSSID() {
        return mBssid;
    }
    public int getCurrentSecurityType() {
        return SECURITY_TYPE_UNKNOWN;
    }
    public static android.net.NetworkInfo.DetailedState getDetailedStateOf(android.net.wifi.SupplicantState p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiInfo#getDetailedStateOf(android.net.wifi.SupplicantState)");
    }
    public int getFrequency() {
        return mFrequency;
    }
    public boolean getHiddenSSID() {
        return false;
    }
    public java.util.List<android.net.wifi.ScanResult.InformationElement> getInformationElements() {
        return java.util.Collections.emptyList();
    }
    @Deprecated public int getIpAddress() {
        return mIpAddress;
    }
    public int getLinkSpeed() {
        return mTxMbps;
    }
    public String getMacAddress() {
        return DEFAULT_MAC;
    }
    public int getMaxSupportedRxLinkSpeedMbps() {
        return LINK_SPEED_UNKNOWN;
    }
    public int getMaxSupportedTxLinkSpeedMbps() {
        return LINK_SPEED_UNKNOWN;
    }
    public int getNetworkId() {
        return mNetworkId;
    }
    public String getPasspointFqdn() {
        return null;
    }
    public String getPasspointProviderFriendlyName() {
        return null;
    }
    public String getPasspointUniqueId() {
        return null;
    }
    public int getRssi() {
        return mRssi;
    }
    public int getRxLinkSpeedMbps() {
        return mRxMbps;
    }
    public String getSSID() {
        return mSsid;
    }
    public int getSubscriptionId() {
        return -1; // SubscriptionManager.INVALID_SUBSCRIPTION_ID
    }
    public android.net.wifi.SupplicantState getSupplicantState() {
        return mConnected ? android.net.wifi.SupplicantState.COMPLETED
                : android.net.wifi.SupplicantState.DISCONNECTED;
    }
    public int getTxLinkSpeedMbps() {
        return mTxMbps;
    }
    public int getWifiStandard() {
        return 0; // ScanResult.WIFI_STANDARD_UNKNOWN
    }
    public boolean isRestricted() {
        return false;
    }
    public android.net.wifi.WifiInfo makeCopy(long p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiInfo#makeCopy(long)");
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiInfo#writeToParcel(android.os.Parcel,int)");
    }
    public static final class Builder {
        public Builder() {
            throw new droiduin.NotImplemented("android.net.wifi.WifiInfo.Builder#<init>()");
        }
        public android.net.wifi.WifiInfo build() {
            throw new droiduin.NotImplemented("android.net.wifi.WifiInfo.Builder#build()");
        }
        public android.net.wifi.WifiInfo.Builder setBssid(String p0) {
            throw new droiduin.NotImplemented("android.net.wifi.WifiInfo.Builder#setBssid(java.lang.String)");
        }
        public android.net.wifi.WifiInfo.Builder setCurrentSecurityType(int p0) {
            throw new droiduin.NotImplemented("android.net.wifi.WifiInfo.Builder#setCurrentSecurityType(int)");
        }
        public android.net.wifi.WifiInfo.Builder setNetworkId(int p0) {
            throw new droiduin.NotImplemented("android.net.wifi.WifiInfo.Builder#setNetworkId(int)");
        }
        public android.net.wifi.WifiInfo.Builder setRssi(int p0) {
            throw new droiduin.NotImplemented("android.net.wifi.WifiInfo.Builder#setRssi(int)");
        }
        public android.net.wifi.WifiInfo.Builder setSsid(byte[] p0) {
            throw new droiduin.NotImplemented("android.net.wifi.WifiInfo.Builder#setSsid(byte[])");
        }
        public android.net.wifi.WifiInfo.Builder setSubscriptionId(int p0) {
            throw new droiduin.NotImplemented("android.net.wifi.WifiInfo.Builder#setSubscriptionId(int)");
        }
    }
}
