// Constants whose bit patterns coincide across types: `const v0, 0x3f800000`
// is either int 1065353216 or float 1.0f; `const-wide` is long or double.
public class FloatIntBits {
    static float f(float x) { return x; }
    static int i(int x) { return x; }
    static long l(long x) { return x; }
    static double d(double x) { return x; }

    public static void main(String[] args) {
        System.out.println(f(1.0f) + " " + i(0x3f800000));
        System.out.println(Float.floatToRawIntBits(1.0f) == 0x3f800000);
        System.out.println(Float.intBitsToFloat(0x3f800000));
        System.out.println(f(0f) + " " + i(0) + " " + f(-0f) + " " + i(0x80000000));
        System.out.println(1.0f / f(-0f));
        System.out.println(f(Float.NaN) + " " + i(0x7fc00000) + " " + Float.intBitsToFloat(0x7fc00000));
        System.out.println(f(Float.MIN_VALUE) + " " + i(1) + " " + Float.intBitsToFloat(1));
        System.out.println(f(Float.MAX_VALUE) + " " + i(0x7f7fffff));
        System.out.println(f(Float.POSITIVE_INFINITY) + " " + f(Float.NEGATIVE_INFINITY));
        System.out.println(f(-1.5f) + " " + i(0xbfc00000));
        System.out.println(f(65536.0f) + " " + i(0x47800000));
        System.out.println(f(0.1f) + " " + f(3.4028235E38f));

        System.out.println(d(1.0) + " " + l(0x3ff0000000000000L));
        System.out.println(Double.longBitsToDouble(0x3ff0000000000000L));
        System.out.println(d(0.0) + " " + l(0L) + " " + d(-0.0) + " " + l(0x8000000000000000L));
        System.out.println(d(Double.NaN) + " " + Double.doubleToRawLongBits(Double.NaN));
        System.out.println(d(Double.MIN_VALUE) + " " + l(1L) + " " + Double.longBitsToDouble(1L));
        System.out.println(d(Double.MAX_VALUE) + " " + l(Long.MAX_VALUE) + " " + l(Long.MIN_VALUE));
        System.out.println(d(2.0) + " " + l(0x4000000000000000L));
        System.out.println(d(0.1) + " " + d(1e300) + " " + d(-1e-300));
        System.out.println(l(0x00000000ffffffffL) + " " + l(-1L) + " " + l(0x123456789abcdef0L));
        System.out.println(l(0xffffffff00000000L) + " " + l(4294967296L));

        // Same int constant used as int, float bits, char, short, byte.
        int k = 65;
        char c = 65;
        float fk = 65;
        System.out.println(k + " " + c + " " + fk + " " + (byte) k + " " + (short) k);
        // Constants flowing through locals of different types on different paths.
        for (int sel = 0; sel < 3; sel++) {
            if (sel == 0) {
                float v = 0x3f800000;
                System.out.println("float var " + v);
            } else if (sel == 1) {
                int v = 0x3f800000;
                System.out.println("int var " + v);
            } else {
                float v = 1.0f;
                System.out.println("float 1 " + v + " bits " + Float.floatToIntBits(v));
            }
        }
        // Arrays of floats/doubles holding the same bit patterns.
        float[] fa = {0f, 1.0f, -0f, Float.NaN};
        int[] ia = {0, 0x3f800000, 0x80000000, 0x7fc00000};
        for (int j = 0; j < fa.length; j++) {
            System.out.println(fa[j] + " " + ia[j] + " " + (Float.floatToRawIntBits(fa[j]) == ia[j]));
        }
        double[] da = {0.0, 1.0, -0.0};
        long[] la = {0L, 0x3ff0000000000000L, 0x8000000000000000L};
        for (int j = 0; j < da.length; j++) {
            System.out.println(da[j] + " " + la[j] + " " + (Double.doubleToRawLongBits(da[j]) == la[j]));
        }
    }
}
