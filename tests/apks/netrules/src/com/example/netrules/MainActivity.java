package com.example.netrules;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Probes the network over and over for tests/framework/netrules.sh, which changes the IP
 * block rules and the app's network access while it runs: each round connects a TCP socket
 * to {@code 127.0.0.1:<port>} (a test server, recorded as an app's) and sends a datagram from
 * an unconnected UDP socket to {@code <udp>} port 9 (sendto with an address), and logs
 * {@code tcp=<result> udp=<result>} (tag Net) whenever that line changes: {@code ok} or the
 * exception's class.
 */
public class MainActivity extends Activity {
    static final String TAG = "Net";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        final int port = Integer.parseInt(extra("port"));
        final String udp = extra("udp");
        Thread probe = new Thread(new Runnable() {
            @Override
            public void run() {
                String last = null;
                while (true) {
                    String line = "tcp=" + tcp(port) + " udp=" + udp(udp);
                    if (!line.equals(last)) {
                        Log.d(TAG, line);
                        last = line;
                    }
                    try {
                        Thread.sleep(150);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }, "probe");
        probe.setDaemon(true);
        probe.start();
    }

    private static String tcp(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 2000);
            return "ok";
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    private static String udp(String host) {
        try (DatagramSocket s = new DatagramSocket()) {
            byte[] data = "probe".getBytes("UTF-8");
            s.send(new DatagramPacket(data, data.length, InetAddress.getByName(host), 9));
            return "ok";
        } catch (Exception e) {
            return e.getClass().getSimpleName();
        }
    }

    private String extra(String name) {
        String v = getIntent().getStringExtra(name);
        return v == null ? "" : v;
    }
}
