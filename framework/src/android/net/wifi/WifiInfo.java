package android.net.wifi;

/**
 * The connection info of the inert Wi-Fi manager: always disconnected (unknown SSID, no BSSID,
 * network id -1, invalid RSSI, unknown link speed and frequency).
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
        return null;
    }
    public int getCurrentSecurityType() {
        return SECURITY_TYPE_UNKNOWN;
    }
    public static android.net.NetworkInfo.DetailedState getDetailedStateOf(android.net.wifi.SupplicantState p0) {
        throw new droiduin.NotImplemented("android.net.wifi.WifiInfo#getDetailedStateOf(android.net.wifi.SupplicantState)");
    }
    public int getFrequency() {
        return -1;
    }
    public boolean getHiddenSSID() {
        return false;
    }
    public java.util.List<android.net.wifi.ScanResult.InformationElement> getInformationElements() {
        return java.util.Collections.emptyList();
    }
    @Deprecated public int getIpAddress() {
        return 0;
    }
    public int getLinkSpeed() {
        return LINK_SPEED_UNKNOWN;
    }
    public String getMacAddress() {
        return "02:00:00:00:00:00";
    }
    public int getMaxSupportedRxLinkSpeedMbps() {
        return LINK_SPEED_UNKNOWN;
    }
    public int getMaxSupportedTxLinkSpeedMbps() {
        return LINK_SPEED_UNKNOWN;
    }
    public int getNetworkId() {
        return -1;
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
        return -127; // AOSP INVALID_RSSI
    }
    public int getRxLinkSpeedMbps() {
        return LINK_SPEED_UNKNOWN;
    }
    public String getSSID() {
        return WifiManager.UNKNOWN_SSID;
    }
    public int getSubscriptionId() {
        return -1; // SubscriptionManager.INVALID_SUBSCRIPTION_ID
    }
    public android.net.wifi.SupplicantState getSupplicantState() {
        return android.net.wifi.SupplicantState.DISCONNECTED;
    }
    public int getTxLinkSpeedMbps() {
        return LINK_SPEED_UNKNOWN;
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
