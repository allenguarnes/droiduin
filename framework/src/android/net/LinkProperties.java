package android.net;

import java.util.ArrayList;

/**
 * A network's link: interface name, addresses, name servers, search domains, MTU and routes,
 * as set ({@link HostNetwork} reports no routes). No HTTP proxy, private DNS or NAT64.
 */
public final class LinkProperties implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.net.LinkProperties> CREATOR = null;

    private String mIface;
    private final ArrayList<LinkAddress> mAddresses = new ArrayList<>();
    private final ArrayList<java.net.InetAddress> mDns = new ArrayList<>();
    private final ArrayList<RouteInfo> mRoutes = new ArrayList<>();
    private String mDomains;
    private int mMtu;
    private ProxyInfo mHttpProxy;
    private IpPrefix mNat64Prefix;
    private java.net.Inet4Address mDhcpServer;

    public LinkProperties() {
    }
    public boolean addRoute(android.net.RouteInfo p0) {
        if (mRoutes.contains(p0)) {
            return false;
        }
        return mRoutes.add(p0);
    }
    public void clear() {
        mIface = null;
        mAddresses.clear();
        mDns.clear();
        mRoutes.clear();
        mDomains = null;
        mMtu = 0;
        mHttpProxy = null;
        mNat64Prefix = null;
        mDhcpServer = null;
    }
    public int describeContents() {
        return 0;
    }
    public java.net.Inet4Address getDhcpServerAddress() {
        return mDhcpServer;
    }
    public java.util.List<java.net.InetAddress> getDnsServers() {
        return java.util.Collections.unmodifiableList(mDns);
    }
    public String getDomains() {
        return mDomains;
    }
    public android.net.ProxyInfo getHttpProxy() {
        return mHttpProxy;
    }
    public String getInterfaceName() {
        return mIface;
    }
    public java.util.List<android.net.LinkAddress> getLinkAddresses() {
        return java.util.Collections.unmodifiableList(mAddresses);
    }
    public int getMtu() {
        return mMtu;
    }
    public android.net.IpPrefix getNat64Prefix() {
        return mNat64Prefix;
    }
    public String getPrivateDnsServerName() {
        return null;
    }
    public java.util.List<android.net.RouteInfo> getRoutes() {
        return java.util.Collections.unmodifiableList(mRoutes);
    }
    public boolean isPrivateDnsActive() {
        return false;
    }
    public boolean isWakeOnLanSupported() {
        return false;
    }
    public void setDhcpServerAddress(java.net.Inet4Address p0) {
        mDhcpServer = p0;
    }
    public void setDnsServers(java.util.Collection<java.net.InetAddress> p0) {
        mDns.clear();
        mDns.addAll(p0);
    }
    public void setDomains(String p0) {
        mDomains = p0;
    }
    public void setHttpProxy(android.net.ProxyInfo p0) {
        mHttpProxy = p0;
    }
    public void setInterfaceName(String p0) {
        mIface = p0;
    }
    public void setLinkAddresses(java.util.Collection<android.net.LinkAddress> p0) {
        mAddresses.clear();
        mAddresses.addAll(p0);
    }
    public void setMtu(int p0) {
        mMtu = p0;
    }
    public void setNat64Prefix(android.net.IpPrefix p0) {
        mNat64Prefix = p0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.net.LinkProperties#writeToParcel(android.os.Parcel,int)");
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof LinkProperties p && java.util.Objects.equals(p.mIface, mIface)
                && p.mAddresses.equals(mAddresses) && p.mDns.equals(mDns)
                && p.mRoutes.equals(mRoutes) && java.util.Objects.equals(p.mDomains, mDomains)
                && p.mMtu == mMtu && java.util.Objects.equals(p.mHttpProxy, mHttpProxy);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(mIface, mAddresses, mDns, mRoutes, mDomains, mMtu);
    }

    @Override
    public String toString() {
        return "{InterfaceName: " + mIface + " LinkAddresses: " + mAddresses + " DnsAddresses: "
                + mDns + " Domains: " + mDomains + " MTU: " + mMtu + " Routes: " + mRoutes + "}";
    }
}
