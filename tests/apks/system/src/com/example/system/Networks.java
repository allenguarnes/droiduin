package com.example.system;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.NetworkRequest;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.util.Log;

import java.util.ArrayList;

/**
 * {@code -Dsystem.network=1}: the host's network as the app sees it, then its changes, which
 * tests/framework/system.sh makes in a network namespace of its own: the default-network
 * callback, a Wi-Fi-only request (never satisfied there) and the legacy broadcasts. Finishes
 * once the network is lost. The callbacks run on Android's ConnectivityThread (no handler
 * given), so their lines and the receiver's (main thread) interleave in no fixed order.
 */
@SuppressWarnings("deprecation")
final class Networks {
    private static final String TAG = MainActivity.TAG;

    private Networks() {}

    static void run(Activity activity) {
        ConnectivityManager cm = activity.getSystemService(ConnectivityManager.class);
        WifiManager wifi = activity.getSystemService(WifiManager.class);
        WifiInfo info = wifi.getConnectionInfo();
        Log.d(TAG, "net initial active=" + cm.getActiveNetwork()
                + " info=" + cm.getActiveNetworkInfo()
                + " wifi=" + cm.getNetworkInfo(ConnectivityManager.TYPE_WIFI).isConnected()
                + " ethernet=" + cm.getNetworkInfo(ConnectivityManager.TYPE_ETHERNET).isConnected()
                + " mobile=" + cm.getNetworkInfo(ConnectivityManager.TYPE_MOBILE)
                + " all=" + cm.getAllNetworks().length
                + " radio=" + wifi.isWifiEnabled() + "," + wifi.getWifiState()
                + " conn=" + info.getSupplicantState() + "," + info.getNetworkId() + ","
                + info.getSSID() + "," + info.getBSSID() + "," + info.getMacAddress()
                + " set=" + wifi.setWifiEnabled(true)
                + " dhcp=" + wifi.getDhcpInfo());

        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                NetworkInfo ni = intent.getParcelableExtra(ConnectivityManager.EXTRA_NETWORK_INFO);
                Log.d(TAG, "net broadcast connected=" + ni.isConnected()
                        + " type=" + intent.getIntExtra(ConnectivityManager.EXTRA_NETWORK_TYPE, -1)
                        + " none=" + intent.getBooleanExtra(
                                ConnectivityManager.EXTRA_NO_CONNECTIVITY, false)
                        + " initial=" + isInitialStickyBroadcast());
            }
        };
        // Sticky: the state published when the service started (offline) arrives at once.
        Intent sticky = activity.registerReceiver(receiver,
                new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));

        cm.registerNetworkCallback(new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
                new ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(Network network) {
                        Log.d(TAG, "net wifi request available " + network);
                    }
                });
        cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                NetworkInfo active = cm.getActiveNetworkInfo();
                Log.d(TAG, "net available " + network + " active=" + network.equals(
                        cm.getActiveNetwork()) + " type=" + active.getTypeName()
                        + " metered=" + cm.isActiveNetworkMetered()
                        + " thread=" + Thread.currentThread().getName());
            }

            @Override
            public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                Log.d(TAG, "net caps " + network
                        + " ethernet=" + caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                        + " wifi=" + caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        + " vpn=" + caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                        + " internet=" + caps.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        + " notVpn=" + caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                        + " notMetered=" + caps.hasCapability(
                                NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
            }

            @Override
            public void onLinkPropertiesChanged(Network network, LinkProperties lp) {
                Log.d(TAG, "net link " + network + " " + lp.getInterfaceName()
                        + " addrs=" + lp.getLinkAddresses() + " dns=" + lp.getDnsServers()
                        + " domains=" + lp.getDomains() + " mtu=" + lp.getMtu()
                        + " same=" + lp.equals(cm.getLinkProperties(network)));
            }

            @Override
            public void onBlockedStatusChanged(Network network, boolean blocked) {
                Log.d(TAG, "net blocked " + network + " " + blocked);
            }

            @Override
            public void onLost(Network network) {
                Log.d(TAG, "net lost " + network + " active=" + cm.getActiveNetwork()
                        + " caps=" + cm.getNetworkCapabilities(network)
                        + " ethernet=" + cm.getNetworkInfo(ConnectivityManager.TYPE_ETHERNET)
                                .isConnected());
                // After the broadcast that follows.
                new android.os.Handler(activity.getMainLooper()).post(activity::finish);
            }
        });
        Log.d(TAG, "net ready sticky=" + (sticky != null ? sticky.getAction() : null));
    }
}
