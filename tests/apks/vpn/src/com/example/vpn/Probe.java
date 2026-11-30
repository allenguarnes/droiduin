package com.example.vpn;

import android.app.Activity;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.util.Log;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * com.example.vpn.PROBE: logs (tag "Net") what the app's network looks like with the test
 * VPN up: whether resolv.conf names the VPN's DNS server, whether ConnectivityManager reports
 * a VPN and tun0 shows, and whether a UDP socket connected to 10.9.9.7 leaves through the
 * tunnel (its local address is the VPN's; nothing is sent). With the "covered" extra it also
 * resolves echo.vpn.test and echo (the search domain), echoes UDP and connects over TCP
 * through the tunnel. The "resolve" extra (comma-separated names) resolves each name (for a real
 * VPN app such as a DNS filter). Then "done".
 */
public class Probe extends Activity {
    private static final String TAG = "Net";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final boolean covered = getIntent().hasExtra("covered");
        new Thread(() -> {
            try {
                String resolv = new String(Files.readAllBytes(Paths.get("/etc/resolv.conf")),
                        StandardCharsets.UTF_8);
                // Droiduin's resolver asks the VPN's DNS servers; resolv.conf names the
                // VPN's search domain.
                Log.d(TAG, "resolv vpn=" + resolv.contains("search vpn.test"));
            } catch (Exception e) {
                Log.d(TAG, "resolv failed " + e);
            }
            ConnectivityManager cm = getSystemService(ConnectivityManager.class);
            NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
            Log.d(TAG, "transport vpn=" + (caps != null
                    && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) + " not_vpn="
                    + (caps != null
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)));
            try {
                Log.d(TAG, "tun0=" + (NetworkInterface.getByName("tun0") != null));
            } catch (Exception e) {
                Log.d(TAG, "tun0 failed " + e);
            }
            try (DatagramSocket s = new DatagramSocket()) {
                s.setSoTimeout(5000);
                s.connect(InetAddress.getByName("10.9.9.7"), 7);
                Log.d(TAG, "udp tunnel="
                        + "10.9.0.2".equals(s.getLocalAddress().getHostAddress()));
                if (covered) {
                    byte[] ping = "ping".getBytes(StandardCharsets.US_ASCII);
                    s.send(new DatagramPacket(ping, ping.length));
                    DatagramPacket got = new DatagramPacket(new byte[64], 64);
                    s.receive(got);
                    Log.d(TAG, "udp echo " + new String(got.getData(), 0, got.getLength(),
                            StandardCharsets.US_ASCII));
                }
            } catch (Exception e) {
                Log.d(TAG, "udp failed " + e);
            }
            if (covered) {
                // An unconnected socket: a datagram to Droiduin's resolver first, then one
                // into the tunnel, which must not leave through the host.
                try (DatagramSocket u = new DatagramSocket()) {
                    u.setSoTimeout(5000);
                    byte[] dns = new byte[12];
                    u.send(new DatagramPacket(dns, dns.length,
                            new InetSocketAddress(InetAddress.getByName("127.0.0.53"), 53)));
                    byte[] ping = "ping2".getBytes(StandardCharsets.US_ASCII);
                    u.send(new DatagramPacket(ping, ping.length,
                            new InetSocketAddress(InetAddress.getByName("10.9.9.7"), 7)));
                    DatagramPacket got = new DatagramPacket(new byte[64], 64);
                    u.receive(got);
                    Log.d(TAG, "udp unconnected echo " + new String(got.getData(), 0,
                            got.getLength(), StandardCharsets.US_ASCII));
                } catch (Exception e) {
                    Log.d(TAG, "udp unconnected failed " + e);
                }
                for (String name : new String[] {"echo.vpn.test", "echo"}) {
                    try {
                        Log.d(TAG, "dns " + name + "="
                                + InetAddress.getByName(name).getHostAddress());
                    } catch (Exception e) {
                        Log.d(TAG, "dns " + name + " failed " + e);
                    }
                }
                try (Socket t = new Socket()) {
                    t.connect(new InetSocketAddress(InetAddress.getByName("10.9.9.7"), 80), 5000);
                    Log.d(TAG, "tcp connected");
                } catch (Exception e) {
                    Log.d(TAG, "tcp failed " + e);
                }
            }
            String resolve = getIntent().getStringExtra("resolve");
            for (String name : resolve != null ? resolve.split(",") : new String[0]) {
                try {
                    StringBuilder all = new StringBuilder();
                    for (InetAddress a : InetAddress.getAllByName(name)) {
                        all.append(all.length() > 0 ? " " : "").append(a.getHostAddress());
                    }
                    Log.d(TAG, "resolve " + name + "=" + all);
                } catch (Exception e) {
                    Log.d(TAG, "resolve " + name + " failed " + e);
                }
            }
            Log.d(TAG, "done");
            runOnUiThread(this::finish);
        }, "probe").start();
    }
}
