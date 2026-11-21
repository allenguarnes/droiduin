// Calls with many and mixed-width arguments: wide (long/double) parameters
// take register pairs, and more than five argument registers forces the
// /range invoke forms. Static, instance, interface and constructor calls.
public class ManyArgs {
    interface Sink { String take(long a, int b, double c, char d, float e, short f, byte g, boolean h, Object i, long j); }

    final String desc;

    ManyArgs(int a, long b, double c, String d, float e, char f, boolean g) {
        desc = a + "/" + b + "/" + c + "/" + d + "/" + e + "/" + f + "/" + g;
    }

    static long sum(int a, long b, int c, long d, int e, long f, int g, long h) {
        return a + b + c + d + e + f + g + h;
    }

    static double mix(double a, int b, double c, int d, float e, long f) {
        return a * b + c * d + e - f;
    }

    String inst(long a, long b, long c, long d) {
        return desc + "|" + (a - b) + "|" + (c * d);
    }

    static String all(boolean z, byte b, char c, short s, int i, long l, float f, double d, Object o, String str, int[] arr) {
        return z + "," + b + "," + c + "," + s + "," + i + "," + l + "," + f + "," + d + "," + o + "," + str + "," + arr.length;
    }

    static long twentyArgs(int a1, int a2, int a3, int a4, int a5, int a6, int a7, int a8, int a9, int a10,
                           long b1, long b2, long b3, long b4, long b5, double c1, double c2, double c3, double c4, double c5) {
        return a1 + a2 * 2 + a3 * 3 + a4 * 4 + a5 * 5 + a6 * 6 + a7 * 7 + a8 * 8 + a9 * 9 + a10 * 10
                + b1 + b2 + b3 + b4 + b5 + (long) (c1 + c2 + c3 + c4 + c5);
    }

    // Locals beyond 256 registers would need the /16 and /from16 move forms.
    static long manyLocals(int seed) {
        long a0 = seed, a1 = a0 * 3 + 1, a2 = a1 * 3 + 1, a3 = a2 * 3 + 1, a4 = a3 * 3 + 1, a5 = a4 * 3 + 1, a6 = a5 * 3 + 1, a7 = a6 * 3 + 1;
        double d0 = seed / 2.0, d1 = d0 + a1, d2 = d1 + a2, d3 = d2 + a3, d4 = d3 + a4, d5 = d4 + a5, d6 = d5 + a6, d7 = d6 + a7;
        int i0 = seed, i1 = i0 ^ 5, i2 = i1 ^ 6, i3 = i2 ^ 7, i4 = i3 ^ 8, i5 = i4 ^ 9, i6 = i5 ^ 10, i7 = i6 ^ 11;
        Object o0 = "o", o1 = o0 + "1", o2 = o1 + "2", o3 = o2 + "3";
        return a0 + a1 + a2 + a3 + a4 + a5 + a6 + a7 + (long) (d0 + d1 + d2 + d3 + d4 + d5 + d6 + d7)
                + i0 + i1 + i2 + i3 + i4 + i5 + i6 + i7 + o3.toString().length();
    }

    public static void main(String[] args) {
        System.out.println(sum(1, 2L, 3, 4L, 5, 6L, 7, 8L) + " " + sum(Integer.MAX_VALUE, Long.MAX_VALUE, 1, 1, 0, 0, 0, 0));
        System.out.println(mix(1.5, 2, 2.5, 3, 0.25f, 1L));
        ManyArgs m = new ManyArgs(-1, 1L << 33, 0.1, "s", 2.5f, 'c', true);
        System.out.println(m.inst(10, 3, 1L << 20, 1L << 20));
        System.out.println(all(true, (byte) -2, 'x', (short) -3, 4, -5L, 6.5f, -7.25, null, "str", new int[3]));
        System.out.println(twentyArgs(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 100L, 200L, 300L, 400L, 1L << 40, 0.5, 0.5, 1.0, 2.0, 3.0));
        Sink s = new Sink() {
            public String take(long a, int b, double c, char d, float e, short f, byte g, boolean h, Object i, long j) {
                return a + ";" + b + ";" + c + ";" + d + ";" + e + ";" + f + ";" + g + ";" + h + ";" + i + ";" + j;
            }
        };
        System.out.println(s.take(Long.MIN_VALUE, -1, Double.NaN, 'é', -0f, Short.MIN_VALUE, Byte.MAX_VALUE, false, s.getClass().getSimpleName().isEmpty(), Long.MAX_VALUE));
        System.out.println(manyLocals(1) + " " + manyLocals(-7));
        // Results of wide calls fed directly into other wide calls.
        System.out.println(sum((int) sum(1, 1, 1, 1, 1, 1, 1, 1), sum(2, 2, 2, 2, 2, 2, 2, 2), 0, 0, 0, 0, 0, (long) mix(1, 1, 1, 1, 1, 1)));
    }
}
