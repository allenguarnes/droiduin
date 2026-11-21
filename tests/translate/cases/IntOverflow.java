// Two's-complement wraparound for int and long: add, sub, mul, neg, inc,
// MIN_VALUE / -1, Math.abs(MIN_VALUE), and the *Exact methods throwing.
public class IntOverflow {
    static int add(int a, int b) { return a + b; }
    static int mul(int a, int b) { return a * b; }
    static long addL(long a, long b) { return a + b; }
    static long mulL(long a, long b) { return a * b; }

    public static void main(String[] args) {
        int max = Integer.MAX_VALUE, min = Integer.MIN_VALUE;
        System.out.println(add(max, 1) + " " + add(min, -1) + " " + (max + max) + " " + (min + min));
        System.out.println(mul(max, 2) + " " + mul(65536, 65536) + " " + mul(46341, 46341) + " " + mul(min, -1));
        System.out.println(-min + " " + (min / -1) + " " + (min % -1) + " " + Math.abs(min));
        int i = max;
        i++;
        System.out.println(i);
        i--;
        System.out.println(i);
        i += 1000;
        System.out.println(i);
        i *= 7;
        System.out.println(i);
        long lmax = Long.MAX_VALUE, lmin = Long.MIN_VALUE;
        System.out.println(addL(lmax, 1) + " " + addL(lmin, -1) + " " + mulL(lmax, 3) + " " + mulL(lmin, -1));
        System.out.println(-lmin + " " + (lmin / -1) + " " + (lmin % -1) + " " + Math.abs(lmin));
        System.out.println((long) max * max + " " + (long) (max * max) + " " + max * 2L);
        // Literal operands: add-int/lit8, lit16, rsub-int, mul-int/lit*.
        int v = 1000000;
        System.out.println((v + 127) + " " + (v - 128) + " " + (v * 32767) + " " + (5 - v) + " " + (1000 - v) + " " + (v * -32768));
        System.out.println((v & 0xff) + " " + (v | 0x7fff) + " " + (v ^ -1) + " " + (~v));
        try {
            Math.addExact(max, 1);
        } catch (ArithmeticException e) {
            System.out.println("addExact: " + e.getClass().getName());
        }
        try {
            Math.multiplyExact(lmax, 2L);
        } catch (ArithmeticException e) {
            System.out.println("multiplyExact: " + e.getClass().getName());
        }
        try {
            Math.toIntExact(1L << 40);
        } catch (ArithmeticException e) {
            System.out.println("toIntExact: " + e.getClass().getName());
        }
        // Hash-style accumulation that overflows constantly.
        int h = 0;
        for (int k = 0; k < 100; k++) h = 31 * h + k;
        long lh = 1125899906842597L;
        for (int k = 0; k < 100; k++) lh = 31 * lh + k;
        System.out.println(h + " " + lh);
        System.out.println(Integer.MAX_VALUE + 1 == Integer.MIN_VALUE);
        System.out.println(Integer.toUnsignedString(-1) + " " + Integer.divideUnsigned(-1, 3) + " " + Integer.remainderUnsigned(-1, 3)
                + " " + Integer.compareUnsigned(-1, 1) + " " + Long.toUnsignedString(-1L) + " " + Long.divideUnsigned(-1L, 10L));
        System.out.println(Integer.bitCount(min) + " " + Integer.numberOfLeadingZeros(1) + " " + Integer.reverse(1) + " " + Integer.highestOneBit(max)
                + " " + Long.numberOfTrailingZeros(lmin) + " " + Integer.rotateLeft(min, 1) + " " + Long.rotateRight(1L, 1));
    }
}
