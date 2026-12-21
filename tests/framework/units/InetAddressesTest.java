import android.net.InetAddresses;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;

/**
 * android.net.InetAddresses against CTS's InetAddressesTest cases: literals only (never a
 * lookup), IPv4 as four decimal parts, IPv6 with embedded IPv4 and scope ids, no brackets.
 */
public class InetAddressesTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static void valid(String s, String expected) throws Exception {
        check(InetAddresses.isNumericAddress(s), "numeric: " + s);
        InetAddress a = InetAddresses.parseNumericAddress(s);
        check(a.equals(InetAddress.getByName(expected)), s + " -> " + a + ", not " + expected);
    }

    public static void main(String[] args) throws Exception {
        valid("1.2.3.4", "1.2.3.4");
        valid("2001:4860:800d::68", "2001:4860:800d::68");
        valid("1234:5678::9ABC:DEF0", "1234:5678::9abc:def0");
        valid("2001:cdba:9abc:5678::", "2001:cdba:9abc:5678::");
        valid("::2001:cdba:9abc:5678", "::2001:cdba:9abc:5678");
        valid("64:ff9b::1.2.3.4", "64:ff9b::102:304");
        valid("::9abc:5678", "::9abc:5678");
        valid("::", "::");
        valid("::1", "::1");
        valid("1:2:3:4:5:6:7:8", "1:2:3:4:5:6:7:8");
        valid("1:2:3:4:5:6:1.2.3.4", "1:2:3:4:5:6:102:304");
        valid("0177.00.00.01", "177.0.0.1"); // decimal, never octal
        valid("192.0.2.1", "192.0.2.1");
        valid("2001:db8::1:2", "2001:db8::1:2");
        check(InetAddresses.parseNumericAddress("::ffff:127.0.0.1") instanceof Inet4Address,
                "a mapped IPv4 address is IPv4");
        Inet6Address scoped = (Inet6Address) InetAddresses.parseNumericAddress("fe80::1%2");
        check(scoped.getScopeId() == 2, "numeric scope");
        check(InetAddresses.parseNumericAddress("fe80::1%lo") != null, "interface scope");
        check(InetAddresses.parseNumericAddress("").isLoopbackAddress(), "empty: ::1, as libcore");

        String[] invalid = {
            "", " ", "\t", "\n", "1.2.3.4.", "1.2.3", "1.2", "1", "1234", "0",
            "0x1.0x2.0x3.0x4", "0x7f.0x00.0x00.0x01", "0256.00.00.01", "fred", "www.google.com",
            "[fe80::6:2222]", "[::1]", "1.2.3.256", "-1.2.3.4", "1..2.3", ".1.2.3",
            ":::", "1:::2", "1::2::3", ":1::2", "1::2:", "1:2:3:4:5:6:7:8:9", "1:2:3:4:5:6:7",
            "1:2:3:4:5:6:7::8", "12345::1", "g::1", "::1.2.3", "1.2.3.4::", "::1.2.3.4:5",
            "fe80::1%", "fe80::1%no-such-interface0", "2001:db8::1%lo", "localhost",
        };
        for (String s : invalid) {
            check(!InetAddresses.isNumericAddress(s), "not numeric: '" + s + "'");
            if (s.isEmpty()) {
                continue;
            }
            try {
                InetAddresses.parseNumericAddress(s);
                throw new AssertionError("parsed: '" + s + "'");
            } catch (IllegalArgumentException expected) {
            }
        }
        System.out.println("InetAddressesTest ok");
    }
}
