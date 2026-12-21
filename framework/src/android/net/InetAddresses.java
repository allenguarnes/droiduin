package android.net;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;

/**
 * Numeric (literal) IP addresses, parsed as Android does (getaddrinfo with
 * {@code AI_NUMERICHOST}, then {@code inet_pton} for IPv4) and never looked up: IPv4 only as
 * four decimal parts (leading zeros read as decimal, no hex, octal or short forms), IPv6 in
 * RFC 4291 text with an optional embedded IPv4 tail and an optional {@code %scope} (a number,
 * or an interface name for link-local addresses). Brackets ({@code [::1]}) are not part of an
 * address. An IPv4-mapped IPv6 address parses to its {@link java.net.Inet4Address}.
 */
public class InetAddresses {
    private InetAddresses() {
    }

    public static boolean isNumericAddress(String address) {
        return parse(address) != null;
    }

    public static InetAddress parseNumericAddress(String address) {
        if (address == null || address.isEmpty()) {
            return loopback6();
        }
        InetAddress a = parse(address);
        if (a == null) {
            throw new IllegalArgumentException("Not a numeric address: " + address);
        }
        return a;
    }

    /** {@code ::1}, as libcore answers an empty address. */
    private static InetAddress loopback6() {
        byte[] b = new byte[16];
        b[15] = 1;
        try {
            return Inet6Address.getByAddress(null, b, -1);
        } catch (UnknownHostException e) {
            throw new AssertionError(e);
        }
    }

    /** The address {@code s} spells, or null if it is not a numeric address. */
    private static InetAddress parse(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        try {
            if (s.indexOf(':') < 0) {
                byte[] v4 = new byte[4];
                return parseIpv4(s, v4, 0) ? InetAddress.getByAddress(v4) : null;
            }
            String scope = null;
            int percent = s.indexOf('%');
            if (percent >= 0) {
                scope = s.substring(percent + 1);
                s = s.substring(0, percent);
                if (scope.isEmpty()) {
                    return null;
                }
            }
            byte[] v6 = parseIpv6(s);
            if (v6 == null) {
                return null;
            }
            if (scope == null) {
                return InetAddress.getByAddress(v6); // a mapped IPv4 address becomes Inet4
            }
            int id = scopeNumber(scope);
            if (id >= 0) {
                return Inet6Address.getByAddress(null, v6, id);
            }
            if (!namedScopeAllowed(v6)) {
                return null;
            }
            NetworkInterface nif = NetworkInterface.getByName(scope);
            // Its index, as bionic's if_nametoindex (the JDK's by-interface form also wants
            // the interface to hold an address of that scope).
            return nif == null || nif.getIndex() <= 0 ? null
                    : Inet6Address.getByAddress(null, v6, nif.getIndex());
        } catch (UnknownHostException | SocketException e) {
            return null;
        }
    }

    /** inet_pton(AF_INET): exactly four decimal parts of at most 255 each. */
    private static boolean parseIpv4(String s, byte[] out, int at) {
        int part = 0;
        int value = 0;
        int digits = 0;
        for (int i = 0; i <= s.length(); i++) {
            char c = i < s.length() ? s.charAt(i) : '.';
            if (c >= '0' && c <= '9') {
                value = value * 10 + (c - '0');
                if (value > 255) {
                    return false;
                }
                digits++;
            } else if (c == '.') {
                if (digits == 0 || part == 4) {
                    return false;
                }
                out[at + part++] = (byte) value;
                value = 0;
                digits = 0;
            } else {
                return false;
            }
        }
        return part == 4;
    }

    /** inet_pton(AF_INET6): 16 bytes, or null. */
    private static byte[] parseIpv6(String s) {
        byte[] out = new byte[16];
        int n = s.length();
        int gap = -1; // byte index where "::" stands
        int at = 0;
        int i = 0;
        if (s.startsWith("::")) {
            gap = 0;
            i = 2;
            if (i == n) {
                return out;
            }
        } else if (s.startsWith(":")) {
            return null;
        }
        while (i < n) {
            int end = i;
            while (end < n && s.charAt(end) != ':') {
                end++;
            }
            String group = s.substring(i, end);
            if (group.isEmpty()) {
                return null;
            }
            if (group.indexOf('.') >= 0) {
                // An IPv4 tail: the last group, in the last four bytes.
                if (end != n || at + 4 > 16 || !parseIpv4(group, out, at)) {
                    return null;
                }
                at += 4;
                break;
            }
            if (group.length() > 4 || at + 2 > 16) {
                return null;
            }
            int v = 0;
            for (int k = 0; k < group.length(); k++) {
                int d = Character.digit(group.charAt(k), 16);
                if (d < 0) {
                    return null;
                }
                v = v << 4 | d;
            }
            out[at++] = (byte) (v >> 8);
            out[at++] = (byte) v;
            if (end == n) {
                break;
            }
            // end is at ':'.
            if (end + 1 < n && s.charAt(end + 1) == ':') {
                if (gap >= 0) {
                    return null; // a second "::"
                }
                gap = at;
                i = end + 2;
                if (i == n) {
                    break;
                }
            } else if (end + 1 == n) {
                return null; // a trailing single ':'
            } else {
                i = end + 1;
            }
        }
        if (gap < 0) {
            return at == 16 ? out : null;
        }
        if (at == 16) {
            return null; // "::" must stand for at least one group
        }
        int tail = at - gap;
        System.arraycopy(out, gap, out, 16 - tail, tail);
        java.util.Arrays.fill(out, gap, 16 - tail, (byte) 0);
        return out;
    }

    /** A decimal scope id, or -1 if {@code scope} is not one. */
    private static int scopeNumber(String scope) {
        long v = 0;
        for (int i = 0; i < scope.length(); i++) {
            char c = scope.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
            v = v * 10 + (c - '0');
            if (v > Integer.MAX_VALUE) {
                return -1;
            }
        }
        return (int) v;
    }

    /** Bionic names a scope by interface only for link-local and node-local addresses. */
    private static boolean namedScopeAllowed(byte[] a) {
        boolean linkLocal = (a[0] & 0xff) == 0xfe && (a[1] & 0xc0) == 0x80;
        boolean multicastLocal = (a[0] & 0xff) == 0xff && ((a[1] & 0x0f) == 1 || (a[1] & 0x0f) == 2);
        return linkLocal || multicastLocal;
    }
}
