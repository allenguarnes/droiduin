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
 * {@code races=1} also the descriptor races; with
 * {@code timing=1} only the app's own server and a Unix sendmsg() timing; with
 * {@code socksrace=<ip>:<port>} only a connect() there racing a write into its socket.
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
        String udpport = extra("udpport");
        String socksRace = extra("socksrace");
        if (!socksRace.isEmpty()) {
            String[] at = socksRace.split(":");
            log("socks race", probe("S", at[0], at[1]));
            Log.d(TAG, "done");
            finish();
            return;
        }
        if (extra("timing").equals("1")) {
            ownServer();
            unixSendmsg();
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
        // Datagrams that name their destination where the filter can't read it (sendmsg,
        // sendmmsg), or under another family (AF_UNSPEC, which IPv4 UDP takes as AF_INET).
        log("sendmsg loopback", probe("msg", "127.0.0.1", udpport));
        log("sendmmsg loopback", probe("mmsg", "127.0.0.1", udpport));
        log("sendmsg loopback6", probe("msg", "::ffff:127.0.0.1", udpport));
        log("unspec loopback", probe("munspec", "127.0.0.1", udpport));
        String sendmsgNet = probe("msg", "192.0.2.1", "9");
        log("sendmsg testnet", sendmsgNet.equals("ok") || sendmsgNet.equals("E101")
                ? "tried" : sendmsgNet);
        // A UDP socket moved off the broker's number (dup, SCM_RIGHTS to itself), and threads
        // racing an address and a UDP socket into a send the kernel or the broker runs
        // (races=1: where the kernel's Landlock refuses the app's addressed UDP sends).
        if (extra("races").equals("1")) {
            log("moved", probe("D", "127.0.0.1", udpport));
            log("race unix", race(probe("X", "127.0.0.1", udpport)));
            log("race own", race(probe("Xo", "127.0.0.1", udpport)));
        }
        // Source routes (the packet would go to their first hop first), port sharing.
        log("source route", probe("p", "4", ""));
        log("source route6", probe("p", "6", ""));
        log("reuseport", probe("R", "", ""));
        log("reuseaddr host", probe("A", "127.0.0.1", udpport));
        // A blocking connect() to a full Unix backlog doesn't hold up the app's other calls.
        log("unix full", probe("F", new File(getFilesDir(), "full.sock").getPath(), ""));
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
        unixSendmsg();
        // The app's own addresses (getifaddrs), bound by UDP and TCP sockets.
        for (String bound : probe("I", "", "").split(";")) Log.d(TAG, "bind " + bound);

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

    /** A race's result: "raced" when the kernel refused some of its sends, else as is. */
    private static String race(String r) {
        Log.d(TAG, "race counts " + r);
        return r.matches("sends=\\d+ refused=[1-9]\\d*") ? "raced" : r;
    }

    /** The mean time of a sendmsg() on a Unix socket pair. */
    private static void unixSendmsg() {
        String r = probe("M", "20000", "");
        if (r.startsWith("ok ")) Log.d(TAG, "sendmsg ns=" + r.substring(3));
        else log("unix sendmsg", r);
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
