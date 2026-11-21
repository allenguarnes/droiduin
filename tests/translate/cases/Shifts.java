// Shift counts are masked: int uses the low 5 bits, long the low 6.
// Includes counts >= 32/64, negative counts, >>> on negatives, and literals.
public class Shifts {
    static int shl(int v, int n) { return v << n; }
    static int shr(int v, int n) { return v >> n; }
    static int ushr(int v, int n) { return v >>> n; }
    static long shl(long v, int n) { return v << n; }
    static long shr(long v, int n) { return v >> n; }
    static long ushr(long v, int n) { return v >>> n; }

    public static void main(String[] args) {
        int[] counts = {0, 1, 31, 32, 33, 63, 64, 65, -1, -31, -32, 100, Integer.MIN_VALUE};
        int iv = 0x80000001;
        long lv = 0x8000000000000001L;
        for (int n : counts) {
            System.out.println(n + ": " + shl(iv, n) + " " + shr(iv, n) + " " + ushr(iv, n)
                    + " | " + shl(lv, n) + " " + shr(lv, n) + " " + ushr(lv, n));
        }
        // Literal counts (shl-int/lit8 etc.), including >= 32 which javac keeps.
        int x = -12345;
        System.out.println((x << 3) + " " + (x >> 3) + " " + (x >>> 3) + " " + (x << 35) + " " + (x >>> 33) + " " + (x >> 40));
        long y = -1234567890123L;
        System.out.println((y << 3) + " " + (y >> 3) + " " + (y >>> 3) + " " + (y << 67) + " " + (y >>> 65) + " " + (y >> 100));
        // Shifting byte/short/char promotes to int first.
        byte b = -8;
        short s = -16;
        char c = '＀';
        System.out.println((b >>> 1) + " " + (byte) (b >>> 1) + " " + (s >> 2) + " " + (s >>> 28) + " " + (c >> 4) + " " + (c << 20));
        b >>>= 1;
        s >>>= 2;
        c >>= 4;
        System.out.println(b + " " + s + " " + (int) c);
        // Long shifted by a long count (javac narrows the count with l2i).
        long cnt = 0x100000003L;
        System.out.println((1L << cnt) + " " + (1 << cnt) + " " + (lv >>> cnt));
        // Compound shifts on fields and arrays.
        int[] arr = {1, -1};
        arr[0] <<= 31;
        arr[1] >>>= 31;
        long[] la = {1L};
        la[0] <<= 63;
        System.out.println(arr[0] + " " + arr[1] + " " + la[0]);
        // Bit tricks used in hashing.
        int h = 0x12345678;
        h ^= (h >>> 20) ^ (h >>> 12);
        h = h ^ (h >>> 7) ^ (h >>> 4);
        System.out.println(h + " " + Long.toHexString(lv >>> 1) + " " + Integer.toBinaryString(iv >> 28));
    }
}
