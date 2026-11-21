// byte/short truncation: int-to-byte, int-to-short, compound assignment,
// increments past the range, aget-byte/aget-short sign extension.
public class Truncation {
    static byte sb;
    static short ss;
    byte ib;
    short is;

    static byte b(int x) { return (byte) x; }
    static short s(int x) { return (short) x; }

    public static void main(String[] args) {
        int[] vals = {0, 1, 127, 128, 255, 256, -1, -128, -129, 32767, 32768, 65535, 65536, Integer.MAX_VALUE, Integer.MIN_VALUE};
        for (int v : vals) System.out.println(v + " -> b " + b(v) + " s " + s(v) + " c " + (int) (char) v);
        byte x = 127;
        x++;
        System.out.println("byte 127++ " + x);
        x += 200;
        System.out.println("byte += 200 " + x);
        x *= 3;
        System.out.println("byte *= 3 " + x);
        x >>= 1;
        System.out.println("byte >>= 1 " + x);
        x >>>= 1;
        System.out.println("byte >>>= 1 " + x);
        short y = Short.MAX_VALUE;
        y++;
        System.out.println("short max++ " + y);
        y -= 1;
        System.out.println("short -= 1 " + y);
        y <<= 4;
        System.out.println("short <<= 4 " + y);
        byte[] ba = {-1, 0, 1, (byte) 0x80, (byte) 0xff};
        short[] sa = {-1, 0, (short) 0x8000, (short) 0xffff};
        for (byte e : ba) System.out.print(e + " " + (e & 0xff) + "; ");
        System.out.println();
        for (short e : sa) System.out.print(e + " " + (e & 0xffff) + "; ");
        System.out.println();
        ba[0] += 1;
        ba[3]--;
        sa[2]++;
        System.out.println(ba[0] + " " + ba[3] + " " + sa[2]);
        sb = (byte) 200;
        ss = (short) 40000;
        Truncation t = new Truncation();
        t.ib = sb;
        t.ib -= 100;
        t.is = ss;
        t.is *= 2;
        System.out.println(sb + " " + ss + " " + t.ib + " " + t.is);
        byte m = (byte) (sb * ss);
        short n = (short) (sb * ss);
        System.out.println(m + " " + n);
        long big = 0x1234567890L;
        System.out.println((byte) big + " " + (short) big + " " + (int) big + " " + (char) big);
        System.out.println((byte) 300.7 + " " + (short) -70000.5f + " " + (byte) Double.NaN + " " + (short) Float.POSITIVE_INFINITY);
        // byte as switch key and as array index.
        int[] counts = new int[256];
        for (byte e : new byte[] {1, 1, -1, 5, -1, -1}) counts[e & 0xff]++;
        System.out.println(counts[1] + " " + counts[255] + " " + counts[5]);
        for (byte e : new byte[] {-128, -1, 0, 1, 127}) {
            switch (e) {
                case -128: System.out.println("min"); break;
                case -1: System.out.println("minus one"); break;
                case 127: System.out.println("max"); break;
                default: System.out.println("small " + e);
            }
        }
    }
}
