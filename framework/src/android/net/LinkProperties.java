package android.net;

import java.util.ArrayList;

/**
 * A network's link: interface name, addresses, name servers, search domains, MTU and routes,
 * as set ({@link HostNetwork} reports no routes). No HTTP proxy, private DNS or NAT64.
 */
public final class LinkProperties implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.net.LinkProperties> CREATOR =
            new android.os.Parcelable.Creator<android.net.LinkProperties>() {
                @Override
                public LinkProperties createFromParcel(android.os.Parcel in) {
                    LinkProperties lp = new LinkProperties();
                    lp.setInterfaceName(in.readString());
                    int addrCount = in.readInt();
                    for (int i = 0; i < addrCount; i++) {
                        lp.mAddresses.add(LinkAddress.CREATOR.createFromParcel(in));
                    }
                    int dnsCount = in.readInt();
                    for (int i = 0; i < dnsCount; i++) {
                        byte[] raw = in.createByteArray();
                        if (raw != null) {
                            try {
                                lp.mDns.add(java.net.InetAddress.getByAddress(raw));
                            } catch (java.net.UnknownHostException ignored) {
                            }
                        }
                    }
                    int routeCount = in.readInt();
                    for (int i = 0; i < routeCount; i++) {
                        RouteInfo r = in.readParcelable(RouteInfo.class.getClassLoader());
                        if (r != null) {
                            lp.mRoutes.add(r);
                        }
                    }
                    lp.setDomains(in.readString());
                    lp.setMtu(in.readInt());
                    lp.setHttpProxy(in.readParcelable(ProxyInfo.class.getClassLoader()));
                    lp.setNat64Prefix(in.readParcelable(IpPrefix.class.getClassLoader()));
                    byte[] dhcp = in.createByteArray();
                    if (dhcp != null) {
                        try {
                            java.net.InetAddress a = java.net.InetAddress.getByAddress(dhcp);
                            if (a instanceof java.net.Inet4Address v4) {
                                lp.setDhcpServerAddress(v4);
                            }
                        } catch (java.net.UnknownHostException ignored) {
                        }
                    }
                    return lp;
                }

                @Override
                public LinkProperties[] newArray(int size) {
                    return new LinkProperties[size];
                }
            };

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
    public void writeToParcel(android.os.Parcel dest, int flags) {
        dest.writeString(mIface);
        dest.writeInt(mAddresses.size());
        for (LinkAddress a : mAddresses) {
            a.writeToParcel(dest, flags);
        }
        dest.writeInt(mDns.size());
        for (java.net.InetAddress d : mDns) {
            dest.writeByteArray(d != null ? d.getAddress() : null);
        }
        dest.writeInt(mRoutes.size());
        for (RouteInfo r : mRoutes) {
            dest.writeParcelable(r, flags);
        }
        dest.writeString(mDomains);
        dest.writeInt(mMtu);
        dest.writeParcelable(mHttpProxy, flags);
        dest.writeParcelable(mNat64Prefix, flags);
        dest.writeByteArray(mDhcpServer != null ? mDhcpServer.getAddress() : null);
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
