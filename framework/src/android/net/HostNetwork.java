package android.net;

import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * The host's network state, which {@link ConnectivityManager} and
 * {@link android.net.wifi.WifiManager} report: the link of the default route (the local
 * address a connected UDP socket gets, so policy routing such as WireGuard's counts; no packet
 * is sent), its transport, addresses and resolver, and the Wi-Fi radio and connection
 * (natives in {@code crates/droiduin/src/natives/network}).
 *
 * <p>The first reading subscribes to the kernel's link, address and route notifications; one
 * daemon thread then re-reads the state after each burst of changes and tells the listeners
 * when it differs. While a Droiduin VPN covers a sandboxed app, its link ({@code tun0}) is the
 * default one, whatever the destination, as Android makes a VPN the default network of the
 * apps it covers (its transport is VPN over the host's). Without natives (a plain JVM) the
 * default link counts as Ethernet, Wi-Fi as absent, and nothing is watched. Resolver changes alone (no link or route change) are not
 * noticed.
 */
@droiduin.Internal
public final class HostNetwork {
    private static final String TAG = "HostNetwork";
    /** Public addresses whose route picks the default link; nothing is sent to them. */
    private static final String[] PROBES = {"8.8.8.8", "2001:4860:4860::8888"};

    /** One reading of the host. */
    @droiduin.Internal
    public static final class State {
        /** The default route's link; null when offline. */
        public final String iface;
        /** {@code TRANSPORT_*} bits of the default link (VPN plus what it likely runs over). */
        final long transports;
        final List<LinkAddress> addresses;
        final int mtu;
        final List<InetAddress> dns;
        final String domains;
        /** A wireless link exists and no rfkill switch blocks it. */
        public final boolean wifiEnabled;
        /** The connected wireless link; null when Wi-Fi isn't connected. */
        public final String wifiIface;
        /** {@code [ssid, bssid, MHz, dBm, tx Mbps, rx Mbps]} of the Wi-Fi network, entries null when unknown. */
        public final String[] wifiLink;
        /** The Wi-Fi link's first IPv4 address, or null. */
        public final java.net.Inet4Address wifiAddress;

        State(String iface, long transports, List<LinkAddress> addresses, int mtu,
                List<InetAddress> dns, String domains, boolean wifiEnabled, String wifiIface,
                String[] wifiLink, java.net.Inet4Address wifiAddress) {
            this.iface = iface;
            this.transports = transports;
            this.addresses = addresses;
            this.mtu = mtu;
            this.dns = dns;
            this.domains = domains;
            this.wifiEnabled = wifiEnabled;
            this.wifiIface = wifiIface;
            this.wifiLink = wifiLink;
            this.wifiAddress = wifiAddress;
        }

        boolean has(int transport) {
            return (transports & (1L << transport)) != 0;
        }

        /** The default network's capabilities (unmetered: the host's metering isn't known). */
        NetworkCapabilities capabilities() {
            NetworkCapabilities caps = new NetworkCapabilities();
            caps.mTransports = transports;
            for (int cap : new int[] {NetworkCapabilities.NET_CAPABILITY_INTERNET,
                    NetworkCapabilities.NET_CAPABILITY_NOT_METERED,
                    NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED,
                    NetworkCapabilities.NET_CAPABILITY_TRUSTED,
                    NetworkCapabilities.NET_CAPABILITY_VALIDATED,
                    NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING,
                    NetworkCapabilities.NET_CAPABILITY_FOREGROUND,
                    NetworkCapabilities.NET_CAPABILITY_NOT_CONGESTED,
                    NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED}) {
                caps.mCapabilities |= 1L << cap;
            }
            if (!has(NetworkCapabilities.TRANSPORT_VPN)) {
                caps.mCapabilities |= 1L << NetworkCapabilities.NET_CAPABILITY_NOT_VPN;
            }
            return caps;
        }

        /** The default network's link properties (no routes are reported). */
        LinkProperties linkProperties() {
            LinkProperties lp = new LinkProperties();
            lp.setInterfaceName(iface);
            lp.setLinkAddresses(addresses);
            lp.setMtu(mtu);
            lp.setDnsServers(dns);
            lp.setDomains(domains);
            return lp;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof State s && Objects.equals(iface, s.iface)
                    && transports == s.transports && addresses.equals(s.addresses)
                    && mtu == s.mtu && dns.equals(s.dns) && Objects.equals(domains, s.domains)
                    && wifiEnabled == s.wifiEnabled && Objects.equals(wifiIface, s.wifiIface)
                    && java.util.Arrays.equals(wifiLink, s.wifiLink)
                    && Objects.equals(wifiAddress, s.wifiAddress);
        }

        @Override
        public int hashCode() {
            return Objects.hash(iface, transports, wifiEnabled, wifiIface);
        }
    }

    private static State sState;
    private static boolean sWatching;
    private static final ArrayList<BiConsumer<State, State>> sListeners = new ArrayList<>();

    private HostNetwork() {}

    /** The current state: kept current by the watcher, else read now. */
    public static synchronized State current() {
        if (!sWatching) {
            sWatching = watch();
            sState = read();
        }
        return sState;
    }

    /**
     * Calls {@code listener} with the old and new state, on the watcher thread, whenever the
     * state changes.
     */
    public static synchronized void addListener(BiConsumer<State, State> listener) {
        sListeners.add(listener);
        current();
    }

    /** Starts the watcher thread; false without natives or rtnetlink. */
    private static boolean watch() {
        try {
            if (!nSubscribe()) {
                return false;
            }
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
        Thread thread = new Thread(() -> {
            while (nWait()) {
                State next = read();
                State old;
                ArrayList<BiConsumer<State, State>> listeners;
                synchronized (HostNetwork.class) {
                    old = sState;
                    if (next.equals(old)) {
                        continue;
                    }
                    sState = next;
                    listeners = new ArrayList<>(sListeners);
                }
                if (android.util.Log.DIAGNOSTICS) {
                    android.util.Log.i(TAG, "Default network " + (next.iface != null ? next.iface
                            : "none") + ", Wi-Fi " + (next.wifiEnabled ? "on" : "off")
                            + (next.wifiIface != null ? " (connected)" : ""));
                }
                for (BiConsumer<State, State> listener : listeners) {
                    listener.accept(old, next);
                }
            }
            synchronized (HostNetwork.class) {
                sWatching = false;
            }
        }, "HostNetwork");
        thread.setDaemon(true);
        thread.start();
        return true;
    }

    /** Reads the host's state now. */
    static State read() {
        NetworkInterface link = defaultLink();
        String iface = link != null ? link.getName() : null;
        boolean natives = true;
        long transports = 0;
        if (iface != null) {
            int transport;
            try {
                transport = nTransport(iface);
            } catch (UnsatisfiedLinkError e) {
                natives = false;
                transport = NetworkCapabilities.TRANSPORT_ETHERNET;
            }
            if (transport < 0) {
                iface = null; // the route's link is down (no carrier)
            } else {
                transports = 1L << transport;
                if (transport == NetworkCapabilities.TRANSPORT_VPN) {
                    int under = nUnderlying();
                    if (under >= 0) {
                        transports |= 1L << under;
                    }
                }
            }
        }
        ArrayList<LinkAddress> addresses = new ArrayList<>();
        int mtu = 0;
        ArrayList<InetAddress> dns = new ArrayList<>();
        String domains = null;
        if (iface != null) {
            for (InterfaceAddress a : link.getInterfaceAddresses()) {
                addresses.add(new LinkAddress(a.getAddress(), a.getNetworkPrefixLength()));
            }
            try {
                mtu = link.getMTU();
            } catch (java.io.IOException e) {
                // Unknown: 0, as LinkProperties reports.
            }
            String[] resolver = natives ? nResolver() : new String[] {""};
            domains = resolver[0].isEmpty() ? null : resolver[0];
            for (int i = 1; i < resolver.length; i++) {
                try {
                    dns.add(InetAddress.getByName(resolver[i]));
                } catch (java.net.UnknownHostException e) {
                    // Not an address literal.
                }
            }
        }
        if (!natives) {
            return new State(iface, transports, addresses, mtu, dns, domains, false, null, null,
                    null);
        }
        String wifiIface = iface != null && (transports
                & (1L << NetworkCapabilities.TRANSPORT_WIFI)) != 0
                && (transports & (1L << NetworkCapabilities.TRANSPORT_VPN)) == 0
                ? iface : nWifiInterface();
        String[] wifiLink = null;
        java.net.Inet4Address wifiAddress = null;
        if (wifiIface != null) {
            wifiLink = nWifiLink(wifiIface);
            try {
                NetworkInterface wifi = NetworkInterface.getByName(wifiIface);
                if (wifi != null) {
                    for (InetAddress a : java.util.Collections.list(wifi.getInetAddresses())) {
                        if (a instanceof java.net.Inet4Address v4) {
                            wifiAddress = v4;
                            break;
                        }
                    }
                }
            } catch (java.net.SocketException e) {
                // No address.
            }
        }
        return new State(iface, transports, addresses, mtu, dns, domains, nWifiEnabled(),
                wifiIface, wifiLink, wifiAddress);
    }

    /**
     * The link the default route leaves through (the covering Droiduin VPN's, if any), or
     * null when there is none.
     */
    private static NetworkInterface defaultLink() {
        String vpn;
        try {
            vpn = nVpnLink();
        } catch (UnsatisfiedLinkError e) {
            vpn = null;
        }
        if (vpn != null) {
            try {
                NetworkInterface link = NetworkInterface.getByName(vpn);
                if (link != null) {
                    return link;
                }
            } catch (java.net.SocketException e) {
                // Not shown (yet): the probes find the way.
            }
        }
        for (String probe : PROBES) {
            try (DatagramSocket socket = new DatagramSocket()) {
                socket.connect(new InetSocketAddress(InetAddress.getByName(probe), 53));
                InetAddress local = socket.getLocalAddress();
                if (local != null && !local.isAnyLocalAddress()) {
                    NetworkInterface link = NetworkInterface.getByInetAddress(local);
                    if (link != null) {
                        return link;
                    }
                }
            } catch (java.io.IOException | java.io.UncheckedIOException e) {
                // No route for this family.
            }
        }
        return null;
    }

    private static native int nTransport(String iface);
    private static native int nUnderlying();
    private static native boolean nWifiEnabled();
    private static native String nWifiInterface();
    private static native String[] nWifiLink(String iface);
    private static native String[] nResolver();
    private static native String nVpnLink();
    private static native boolean nSubscribe();
    private static native boolean nWait();
}
