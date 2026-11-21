// Wide (register-pair) arithmetic: long/double ops, cmp-long, bit ops,
// wide locals mixed with narrow ones, and wide values across calls.
public class LongMath {
    static long fib(int n) {
        long a = 0, b = 1;
        for (int i = 0; i < n; i++) { long t = a + b; a = b; b = t; }
        return a;
    }

    static int cmp(long a, long b) { return a < b ? -1 : a == b ? 0 : 1; }

    static double poly(double x, double... cs) {
        double r = 0;
        for (double c : cs) r = r * x + c;
        return r;
    }

    public static void main(String[] args) {
        System.out.println(fib(50) + " " + fib(90) + " " + fib(93));
        long[] vals = {Long.MIN_VALUE, -1, 0, 1, Long.MAX_VALUE};
        for (long a : vals) {
            StringBuilder sb = new StringBuilder();
            for (long b : vals) sb.append(cmp(a, b)).append(Long.compare(a, b) == cmp(a, b) ? "" : "!").append(' ');
            System.out.println(sb);
        }
        long x = 0x0123456789abcdefL;
        System.out.println((x & 0xffff0000ffffL) + " " + (x | 0xf) + " " + (x ^ -1L) + " " + ~x + " " + -x);
        System.out.println(Long.toHexString(x * 0x9e3779b97f4a7c15L) + " " + Long.bitCount(x) + " " + Long.reverseBytes(x) + " " + Long.signum(-x));
        // int and long in the same expressions, with the same variable slots reused.
        int i = 1000;
        long l = i;
        l *= i;
        l *= i;
        i = (int) (l >>> 10);
        System.out.println(l + " " + i);
        double d = l;
        d /= 3;
        float f = (float) d;
        System.out.println(d + " " + f + " " + (long) (d * 3));
        System.out.println(poly(2.0, 1, 2, 3, 4) + " " + poly(0.5) + " " + poly(-1.5, 2.5));
        System.out.println(Math.sqrt(2) + " " + Math.pow(2, 0.5) + " " + StrictMath.sin(1) + " " + Math.exp(1) + " " + Math.log10(1000) + " " + Math.hypot(3, 4));
        // long loop counters and comparisons against int.
        long sum = 0;
        for (long k = 0x7ffffff0L; k < 0x80000010L; k++) sum += k & 0xff;
        System.out.println("sum " + sum);
        // Wide fields.
        Acc acc = new Acc();
        for (int k = 0; k < 10; k++) acc.add(k * 1.5, k * 1000000007L);
        System.out.println(acc.dsum + " " + acc.lsum + " " + Acc.count);
        // Long.MIN_VALUE edge cases.
        System.out.println(Long.MIN_VALUE - 1 + " " + Math.negateExact(5L) + " " + (Long.MIN_VALUE == -Long.MIN_VALUE) + " " + Long.hashCode(Long.MIN_VALUE));
        System.out.println(Long.parseLong("-9223372036854775808") + " " + Long.toString(Long.MAX_VALUE, 36) + " " + Long.parseUnsignedLong("18446744073709551615"));
    }

    static class Acc {
        static long count;
        double dsum;
        long lsum;
        void add(double d, long l) { dsum += d; lsum += l; count++; }
    }
}
