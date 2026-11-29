package com.example.vpn;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.Arrays;

/**
 * A VPN that answers its own packets: address 10.9.0.2, route 10.9.9.0/24, DNS server
 * 10.9.9.53 with search domain vpn.test, the "disallow" extra's app left out. In the tunnel
 * (IPv4 only) it answers DNS queries for echo.vpn.test (A 10.9.9.7; others NXDOMAIN), echoes
 * UDP to port 7, and answers a TCP SYN with a SYN-ACK. Logs (tag "Vpn") the Builder's rules,
 * the established tunnel, protect() and its own socket's path, each packet kind it answers,
 * and onRevoke. With the "connect" extra ({@code <ip>:<port>}), it also connects a TCP socket
 * of its own there (off the tunnel, as its own sockets are) and logs the first line it reads
 * ({@code own tcp <line>}), for tests/framework/proxy.sh.
 */
public class TestVpn extends VpnService {
    private static final String TAG = MainActivity.TAG;

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        final String disallow = intent != null ? intent.getStringExtra("disallow") : null;
        final String connect = intent != null ? intent.getStringExtra("connect") : null;
        new Thread(() -> run(disallow, connect), "vpn").start();
        return START_NOT_STICKY;
    }

    @Override
    public void onRevoke() {
        Log.d(TAG, "revoked");
        super.onRevoke();
    }

    private void run(String disallow, String connect) {
        Builder b = new Builder().setSession("Test").setMtu(1400).addAddress("10.9.0.2", 32)
                .addRoute("10.9.9.0", 24).addDnsServer("10.9.9.53").addSearchDomain("vpn.test")
                .setBlocking(true);
        try {
            b.addRoute("10.9.9.1", 24);
            Log.d(TAG, "rule: a route with host bits accepted");
        } catch (IllegalArgumentException e) {
            Log.d(TAG, "rule: route with host bits refused");
        }
        try {
            b.addAllowedApplication("no.such.app");
            Log.d(TAG, "rule: unknown app accepted");
        } catch (PackageManager.NameNotFoundException e) {
            Log.d(TAG, "rule: unknown app refused");
        }
        try {
            if (disallow != null) {
                b.addDisallowedApplication(disallow);
                b.addAllowedApplication(disallow);
            }
        } catch (UnsupportedOperationException e) {
            Log.d(TAG, "rule: allowed and disallowed exclusive");
        } catch (PackageManager.NameNotFoundException e) {
            Log.d(TAG, "rule: " + disallow + " not found");
        }
        ParcelFileDescriptor tun = b.establish();
        if (tun == null) {
            Log.d(TAG, "establish returned null");
            return;
        }
        Log.d(TAG, "established");
        boolean protectedOk = false;
        boolean tunnel = false;
        try (DatagramSocket own = new DatagramSocket()) {
            protectedOk = protect(own);
            own.connect(InetAddress.getByName("10.9.9.7"), 7);
            tunnel = "10.9.0.2".equals(own.getLocalAddress().getHostAddress());
        } catch (IOException | RuntimeException e) {
            // No route on the host: not in the tunnel either.
        }
        Log.d(TAG, "protect " + protectedOk + ", own socket tunnel=" + tunnel);
        if (connect != null) {
            int colon = connect.lastIndexOf(':');
            try (java.net.Socket s = new java.net.Socket()) {
                s.connect(new java.net.InetSocketAddress(
                        InetAddress.getByName(connect.substring(0, colon)),
                        Integer.parseInt(connect.substring(colon + 1))), 5000);
                s.setSoTimeout(5000);
                Log.d(TAG, "own tcp " + new java.io.BufferedReader(new java.io.InputStreamReader(
                        s.getInputStream(), "UTF-8")).readLine());
            } catch (IOException | RuntimeException e) {
                Log.d(TAG, "own tcp failed " + e);
            }
        }
        respond(tun);
    }

    /** Answers the tunnel's packets until it fails (revoked). */
    private void respond(ParcelFileDescriptor tun) {
        byte[] buf = new byte[32767];
        try (FileInputStream in = new FileInputStream(tun.getFileDescriptor());
                FileOutputStream out = new FileOutputStream(tun.getFileDescriptor())) {
            while (true) {
                int n = in.read(buf);
                if (n < 0) {
                    break;
                }
                byte[] reply = answer(Arrays.copyOf(buf, n));
                if (reply != null) {
                    out.write(reply);
                }
            }
        } catch (IOException e) {
            Log.d(TAG, "tunnel closed: " + e.getMessage());
        }
    }

    private static byte[] answer(byte[] p) {
        if (p.length < 20 || (p[0] >> 4 & 0xf) != 4) {
            return null;
        }
        int ihl = (p[0] & 0xf) * 4;
        byte[] src = Arrays.copyOfRange(p, 12, 16);
        byte[] dst = Arrays.copyOfRange(p, 16, 20);
        switch (p[9] & 0xff) {
            case 17: {
                int sport = u16(p, ihl);
                int dport = u16(p, ihl + 2);
                byte[] payload = Arrays.copyOfRange(p, ihl + 8, ihl + u16(p, ihl + 4));
                byte[] reply;
                if (dport == 53) {
                    reply = dns(payload);
                } else if (dport == 7) {
                    Log.d(TAG, "answered udp echo");
                    reply = payload;
                } else {
                    return null;
                }
                if (reply == null) {
                    return null;
                }
                byte[] udp = new byte[8 + reply.length];
                put16(udp, 0, dport);
                put16(udp, 2, sport);
                put16(udp, 4, udp.length);
                System.arraycopy(reply, 0, udp, 8, reply.length);
                return ip(dst, src, 17, udp);
            }
            case 6: {
                int flags = p[ihl + 13] & 0xff;
                if ((flags & 0x02) == 0 || (flags & 0x10) != 0) {
                    return null; // only a first SYN
                }
                Log.d(TAG, "answered tcp syn");
                byte[] tcp = new byte[20];
                put16(tcp, 0, u16(p, ihl + 2));
                put16(tcp, 2, u16(p, ihl));
                put32(tcp, 4, 1000);
                put32(tcp, 8, u32(p, ihl + 4) + 1);
                tcp[12] = 0x50;
                tcp[13] = 0x12; // SYN, ACK
                put16(tcp, 14, 65535);
                byte[] pseudo = new byte[12 + tcp.length];
                System.arraycopy(dst, 0, pseudo, 0, 4);
                System.arraycopy(src, 0, pseudo, 4, 4);
                pseudo[9] = 6;
                put16(pseudo, 10, tcp.length);
                System.arraycopy(tcp, 0, pseudo, 12, tcp.length);
                put16(tcp, 16, checksum(pseudo));
                return ip(dst, src, 6, tcp);
            }
            default:
                return null;
        }
    }

    /** The answer to DNS query {@code q}: echo.vpn.test is 10.9.9.7, other names don't exist. */
    private static byte[] dns(byte[] q) {
        if (q.length < 12 || u16(q, 4) != 1) {
            return null;
        }
        StringBuilder name = new StringBuilder();
        int i = 12;
        while (i < q.length && q[i] != 0) {
            int len = q[i] & 0xff;
            if (name.length() > 0) {
                name.append('.');
            }
            name.append(new String(q, i + 1, len, java.nio.charset.StandardCharsets.US_ASCII));
            i += len + 1;
        }
        int type = u16(q, i + 1);
        int end = i + 5;
        boolean known = name.toString().equalsIgnoreCase("echo.vpn.test");
        boolean a = known && type == 1;
        Log.d(TAG, "answered dns " + name + " type " + type);
        ByteArrayOutputStream r = new ByteArrayOutputStream();
        r.write(q, 0, 2);
        r.write(0x81);
        r.write(known ? 0x80 : 0x83);
        r.write(new byte[] {0, 1, 0, a ? (byte) 1 : 0, 0, 0, 0, 0}, 0, 8);
        r.write(q, 12, end - 12);
        if (a) {
            r.write(new byte[] {(byte) 0xc0, 12, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 10, 9, 9, 7},
                    0, 16);
        }
        return r.toByteArray();
    }

    private static byte[] ip(byte[] src, byte[] dst, int protocol, byte[] payload) {
        byte[] p = new byte[20 + payload.length];
        p[0] = 0x45;
        put16(p, 2, p.length);
        p[6] = 0x40; // don't fragment
        p[8] = 64;
        p[9] = (byte) protocol;
        System.arraycopy(src, 0, p, 12, 4);
        System.arraycopy(dst, 0, p, 16, 4);
        put16(p, 10, checksum(Arrays.copyOf(p, 20)));
        System.arraycopy(payload, 0, p, 20, payload.length);
        return p;
    }

    private static int checksum(byte[] b) {
        long sum = 0;
        for (int i = 0; i + 1 < b.length; i += 2) {
            sum += u16(b, i);
        }
        if (b.length % 2 == 1) {
            sum += (b[b.length - 1] & 0xff) << 8;
        }
        while ((sum >> 16) != 0) {
            sum = (sum & 0xffff) + (sum >> 16);
        }
        return (int) (~sum & 0xffff);
    }

    private static int u16(byte[] b, int at) {
        return (b[at] & 0xff) << 8 | (b[at + 1] & 0xff);
    }

    private static long u32(byte[] b, int at) {
        return ((long) u16(b, at) << 16) | u16(b, at + 2);
    }

    private static void put16(byte[] b, int at, int v) {
        b[at] = (byte) (v >> 8);
        b[at + 1] = (byte) v;
    }

    private static void put32(byte[] b, int at, long v) {
        put16(b, at, (int) (v >> 16));
        put16(b, at + 2, (int) v);
    }
}
