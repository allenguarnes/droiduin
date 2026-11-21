import java.util.Arrays;

// Constant array initializers of every primitive type: d8 emits
// fill-array-data payloads (element width 1, 2, 4 and 8 bytes).
public class ArrayInit {
    static final int[] STATIC_INTS = {10, 20, 30, 40, 50, 60, 70, 80};

    public static void main(String[] args) {
        boolean[] z = {true, false, true, true, false, false, true};
        byte[] b = {1, -2, 3, -4, 127, -128, 0, 42};
        short[] s = {1, -2, 300, -400, 32767, -32768, 0, 7};
        char[] c = {'h', 'e', 'l', 'l', 'o', 'é', '￿', '0'};
        int[] i = {1, -2, 300000, -400000, Integer.MAX_VALUE, Integer.MIN_VALUE, 0, 0x3f800000};
        long[] j = {1L, -2L, 3000000000L, -4000000000L, Long.MAX_VALUE, Long.MIN_VALUE, 0L, 0x3ff0000000000000L};
        float[] f = {1.5f, -2.25f, 0f, -0f, Float.NaN, Float.POSITIVE_INFINITY, Float.MIN_VALUE, 3.4028235E38f};
        double[] d = {1.5, -2.25, 0.0, -0.0, Double.NaN, Double.NEGATIVE_INFINITY, Double.MIN_VALUE, 1e308};
        System.out.println(Arrays.toString(z));
        System.out.println(Arrays.toString(b));
        System.out.println(Arrays.toString(s));
        System.out.println(Arrays.toString(c).replace('￿', '?'));
        System.out.println(Arrays.toString(i));
        System.out.println(Arrays.toString(j));
        System.out.println(Arrays.toString(f));
        System.out.println(Arrays.toString(d));
        System.out.println(Arrays.toString(STATIC_INTS));
        // Sum every array so the element types matter.
        int bs = 0; for (byte e : b) bs += e;
        int ss = 0; for (short e : s) ss += e;
        int cs = 0; for (char e : c) cs += e;
        long is = 0; for (int e : i) is += e;
        long js = 0; for (long e : j) js += e;
        double fs = 0; for (float e : f) if (!Float.isNaN(e) && !Float.isInfinite(e)) fs += e;
        System.out.println(bs + " " + ss + " " + cs + " " + is + " " + js + " " + fs);
        // Short initializers (may use plain stores instead of payloads).
        int[] small = {7};
        long[] smallL = {7L, 8L};
        String[] strs = {"a", "b", null, "d"};
        Object[] objs = {1, "two", 3.0, null, 'c'};
        System.out.println(Arrays.toString(small) + Arrays.toString(smallL) + Arrays.toString(strs) + Arrays.toString(objs));
        // Larger table, as in lookup tables.
        int[] table = {
            0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0a, 0x0b, 0x0c, 0x0d, 0x0e, 0x0f,
            0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1a, 0x1b, 0x1c, 0x1d, 0x1e, 0x1f,
            -1, -2, -3, -4, -5, -6, -7, -8, -9, -10, -11, -12, -13, -14, -15, -16,
        };
        long t = 0;
        for (int k = 0; k < table.length; k++) t = t * 31 + table[k];
        System.out.println("table " + table.length + " " + t);
        // Initializer then mutation.
        i[0] += 100;
        c[0]++;
        z[1] = !z[1];
        System.out.println(i[0] + " " + c[0] + " " + z[1]);
        // Empty arrays of each type.
        System.out.println(new boolean[0].length + new byte[0].length + new double[] {}.length);
    }
}
