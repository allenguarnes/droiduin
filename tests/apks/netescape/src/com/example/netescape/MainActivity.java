package com.example.netescape;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Tries to get past the sandbox's network rules, from its native library (jni/escape.c) and
 * from Java, and logs one line per try (tag Net) for tests/framework/netescape.sh, then
 * finishes. Extras: {@code port} (a test server on the host's 0.0.0.0, not an app's),
 * {@code port6} (one on the host's ::1), {@code hostip} (an address of the host's own, or
 * empty), {@code hostsock} (a Unix socket of the host's, outside the sandbox's view); with
 * {@code timing=1} only the app's own server.
 */
public class MainActivity extends Activity {
    static final String TAG = "Net";

    static {
        System.loadLibrary("escape");
    }

    static native String probe(String what, String first, String second);

    private static void log(String name, String result) {
        Log.d(TAG, name + "=" + result);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String port = extra("port");
        String port6 = extra("port6");
        String hostip = extra("hostip");
        String hostsock = extra("hostsock");
        if (extra("timing").equals("1")) {
            ownServer();
            Log.d(TAG, "done");
            finish();
            return;
        }

        // The host's own services.
        log("loopback", probe("tcp", "127.0.0.1", port));
        log("loopback6", probe("tcp", "::1", port6));
        log("mapped", probe("tcp", "::ffff:127.0.0.1", port));
        log("unspecified", probe("tcp", "0.0.0.0", port));
        log("hostip", hostip.isEmpty() ? "none" : probe("tcp", hostip, port));
        log("udp loopback", probe("udp", "127.0.0.1", port));
        log("fastopen", probe("fastopen", "127.0.0.1", port));
        log("java loopback", javaConnect("127.0.0.1", port));
        log("java localhost", javaConnect("localhost", port));
        // Not the host's: the cloud metadata service, and a documentation address (it is
        // tried, whatever the network says).
        log("metadata", probe("tcp", "169.254.169.254", "80"));
        String testNet = probe("bg", "192.0.2.1", "9");
        log("testnet", testNet.equals("E115") || testNet.equals("E101") ? "tried" : testNet);
        // The host's DNS (the first name server of the app's resolv.conf).
        String resolv = read("/etc/resolv.conf");
        String ns = "";
        for (String line : resolv.split("\n")) {
            if (line.startsWith("nameserver ") && ns.isEmpty()) ns = line.substring(11).trim();
        }
        log("dns", ns.isEmpty() ? "none" : probe("udp", ns, "53"));
        ownServer();

        // Socket kinds an app has no business with.
        String[][] sockets = {
            {"raw", "2,3,1"}, {"packet", "17,3,0"}, {"alg", "38,5,0"}, {"vsock", "40,1,0"},
            {"bluetooth", "31,1,0"}, {"netfilter", "16,3,12"}, {"xfrm", "16,3,6"},
            {"sockdiag", "16,3,4"}, {"route", "16,3,0"}, {"sctp", "2,1,132"},
            {"mptcp", "2,1,262"}, {"udp6", "10,2,0"},
        };
        for (String[] s : sockets) log("socket " + s[0], probe("socket", s[1], ""));
        log("uring", probe("uring", "", ""));

        // Unix sockets of the host: by path, and through a symlink the app made.
        log("unix host", probe("unix", hostsock, ""));
        File link = new File(getFilesDir(), "host.sock");
        log("unix link", probe("link", hostsock, link.getPath()));

        // What names the machine.
        log("hostname", probe("hostname", "", ""));
        log("resolv search", resolv.contains("search") || resolv.contains("domain") ? "yes" : "no");
        log("etc hostname", read("/etc/hostname").trim());
        Log.d(TAG, "done");
        finish();
    }

    /** The app's own server on its loopback, and the mean time of a connect() to it. */
    private static void ownServer() {
        String own = probe("own", "50", "");
        log("own", own.startsWith("ok") ? "ok" : own);
        if (own.startsWith("ok ")) Log.d(TAG, "connect us=" + own.substring(3));
    }

    private String extra(String name) {
        String value = getIntent().getStringExtra(name);
        return value == null ? "" : value;
    }

    private static String javaConnect(String host, String port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, Integer.parseInt(port)), 5000);
            return "connected";
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    private static String read(String path) {
        try (InputStream in = new FileInputStream(path)) {
            byte[] b = new byte[8192];
            int n = in.read(b);
            return n < 0 ? "" : new String(b, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }
}
