package com.example.proxy;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.Proxy;
import android.net.ProxyInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;

/**
 * Probes the proxies for tests/framework/proxy.sh, which changes them while the app runs.
 * Logs (tag Proxy):
 * <ul>
 * <li>at start and after each {@code PROXY_CHANGE} broadcast ({@code broadcast <extra>}):
 *   {@code default <getDefaultProxy>}, {@code link <LinkProperties.getHttpProxy>},
 *   {@code props <http.proxyHost>:<http.proxyPort> <http.nonProxyHosts>},
 *   {@code legacy <Proxy.getDefaultHost>:<Proxy.getDefaultPort>}, then for each URL of the
 *   "http" extra {@code http <url> <code> <body>} or {@code http <url> failed <exception>};
 * <li>over and over, whenever it changes: {@code tcp=<line>} from a raw socket connected to
 *   the "tcp" extra's {@code <ip>:<port>} (with a connect timeout, so non-blocking in the
 *   JDK) and {@code plain=<line>} from one connected without a timeout (blocking), or the
 *   exception's class;
 * <li>over and over, whenever it changes: {@code udp=sent} for a datagram sent to the "udp"
 *   extra's {@code <ip>:<port>}, or the exception's class.
 * </ul>
 * A proxy is printed {@code <host>:<port> [<exclusion>,...]}, or {@code none}.
 */
public class MainActivity extends Activity {
    static final String TAG = "Proxy";
    private Handler worker;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        HandlerThread thread = new HandlerThread("probe");
        thread.start();
        worker = new Handler(thread.getLooper());
        final String[] urls = extra("http").isEmpty() ? new String[0] : extra("http").split(",");
        worker.post(() -> report(urls));
        // Sticky: the current proxy arrives at once, as on Android.
        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                ProxyInfo p = intent.getParcelableExtra("android.intent.extra.PROXY_INFO");
                final String line = "broadcast " + describe(p);
                worker.post(() -> {
                    Log.d(TAG, line);
                    report(urls);
                });
            }
        }, new IntentFilter(Proxy.PROXY_CHANGE_ACTION));
        final String udp = extra("udp");
        if (!udp.isEmpty()) {
            Thread probe = new Thread(() -> {
                String last = null;
                while (true) {
                    String line = "udp=" + udp(udp);
                    if (!line.equals(last)) {
                        Log.d(TAG, line);
                        last = line;
                    }
                    try {
                        Thread.sleep(200);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }, "udp");
            probe.setDaemon(true);
            probe.start();
        }
        final String tcp = extra("tcp");
        if (tcp.isEmpty()) {
            return;
        }
        Thread probe = new Thread(() -> {
            String last = null;
            while (true) {
                String line = "tcp=" + tcp(tcp, true) + " plain=" + tcp(tcp, false);
                if (!line.equals(last)) {
                    Log.d(TAG, line);
                    last = line;
                }
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "tcp");
        probe.setDaemon(true);
        probe.start();
    }

    @SuppressWarnings("deprecation")
    private void report(String[] urls) {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Log.d(TAG, "default " + describe(cm.getDefaultProxy()));
        Network network = cm.getActiveNetwork();
        LinkProperties lp = network == null ? null : cm.getLinkProperties(network);
        Log.d(TAG, "link " + (lp == null ? "no network" : describe(lp.getHttpProxy())));
        Log.d(TAG, "props " + System.getProperty("http.proxyHost") + ":"
                + System.getProperty("http.proxyPort") + " "
                + System.getProperty("http.nonProxyHosts"));
        Log.d(TAG, "legacy " + Proxy.getDefaultHost() + ":" + Proxy.getDefaultPort());
        for (String url : urls) {
            Log.d(TAG, "http " + url + " " + fetch(url));
        }
    }

    private static String describe(ProxyInfo p) {
        if (p == null) {
            return "none";
        }
        return p.getHost() + ":" + p.getPort() + " "
                + java.util.Arrays.toString(p.getExclusionList());
    }

    private static String fetch(String url) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(3000);
            c.setReadTimeout(3000);
            int code = c.getResponseCode();
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                return code + " " + in.readLine();
            }
        } catch (Exception e) {
            return "failed " + e.getClass().getSimpleName();
        }
    }

    private static String tcp(String target, boolean timeout) {
        int colon = target.lastIndexOf(':');
        try (Socket s = new Socket()) {
            InetSocketAddress to = new InetSocketAddress(
                    InetAddress.getByName(target.substring(0, colon)),
                    Integer.parseInt(target.substring(colon + 1)));
            if (timeout) {
                s.connect(to, 3000);
            } else {
                s.connect(to);
            }
            s.setSoTimeout(3000);
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(s.getInputStream(), "UTF-8"));
            return in.readLine();
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    private static String udp(String target) {
        int colon = target.lastIndexOf(':');
        try (DatagramSocket s = new DatagramSocket()) {
            byte[] ping = {1};
            s.send(new DatagramPacket(ping, 1, InetAddress.getByName(target.substring(0, colon)),
                    Integer.parseInt(target.substring(colon + 1))));
            return "sent";
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    private String extra(String name) {
        String v = getIntent().getStringExtra(name);
        return v == null ? "" : v;
    }
}
