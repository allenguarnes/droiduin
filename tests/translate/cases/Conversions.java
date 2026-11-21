// Every numeric conversion (i2l, i2f, i2d, l2i, l2f, l2d, f2i, f2l, f2d,
// d2i, d2l, d2f, i2b, i2c, i2s) at edge values: NaN, infinities, overflow,
// rounding toward zero, and precision loss.
public class Conversions {
    public static void main(String[] args) {
        int[] ints = {0, 1, -1, Integer.MAX_VALUE, Integer.MIN_VALUE, 16777217, -16777217, 123456789};
        for (int i : ints) {
            System.out.println("int " + i + ": l " + (long) i + " f " + (float) i + " d " + (double) i
                    + " b " + (byte) i + " c " + (int) (char) i + " s " + (short) i);
        }
        long[] longs = {0L, -1L, Long.MAX_VALUE, Long.MIN_VALUE, 0x100000000L, 0xffffffffL, 9007199254740993L, -9007199254740993L, 0x80000000L};
        for (long l : longs) {
            System.out.println("long " + l + ": i " + (int) l + " f " + (float) l + " d " + (double) l);
        }
        float[] floats = {0f, -0f, 0.5f, -0.5f, 1.9999999f, -1.9999999f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY,
            2.1474836E9f, -2.1474836E9f, 9.223372E18f, -9.223372E18f, Float.MAX_VALUE, Float.MIN_VALUE, 1e10f};
        for (float f : floats) {
            System.out.println("float " + f + ": i " + (int) f + " l " + (long) f + " d " + (double) f);
        }
        double[] doubles = {0.0, -0.0, 0.5, -0.5, 2147483647.9, -2147483648.9, 2147483648.0, -2147483649.0, Double.NaN,
            Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 9.223372036854776E18, -9.3e18, 1e40, -1e40, Double.MIN_VALUE, 3.4028235677973366E38, 0.1};
        for (double d : doubles) {
            System.out.println("double " + d + ": i " + (int) d + " l " + (long) d + " f " + (float) d);
        }
        // Chains of conversions.
        double d = 1e20;
        System.out.println((int) (long) d + " " + (long) (int) d + " " + (byte) (int) 300.0 + " " + (char) (int) -1.5 + "|" + (int) (char) (int) -1.5);
        float f = 16777216f;
        System.out.println((f + 1) + " " + (int) (f + 1) + " " + ((double) f + 1) + " " + (long) (f * f));
        // Implicit widening in mixed arithmetic.
        int i = 7;
        long l = 3;
        float ff = 2.5f;
        double dd = 1.25;
        System.out.println((i / l) + " " + (i / ff) + " " + (l * ff) + " " + (ff + dd) + " " + (i + 'a') + " " + (l + 'a'));
        // Conversions via boxed APIs.
        Long boxedL = 5000000000L;
        System.out.println(boxedL.intValue() + " " + boxedL.floatValue() + " " + Double.valueOf(-1.5).longValue() + " " + Float.valueOf(1e20f).intValue());
        System.out.println(Integer.toHexString((int) -0.0) + " " + Long.toHexString((long) Double.NaN) + " " + (short) 1e5 + " " + (char) 1e5 + "|" + (int) (char) 1e5);
    }
}
