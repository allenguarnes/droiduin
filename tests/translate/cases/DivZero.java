// Division and remainder by zero: int/long throw ArithmeticException (caught),
// float/double give Infinity/NaN. Also literal divisors and MIN / -1.
public class DivZero {
    static int div(int a, int b) { return a / b; }
    static int rem(int a, int b) { return a % b; }
    static long divL(long a, long b) { return a / b; }
    static long remL(long a, long b) { return a % b; }

    public static void main(String[] args) {
        int zero = args.length;
        long zeroL = args.length;
        try {
            System.out.println(div(1, zero));
        } catch (ArithmeticException e) {
            System.out.println("int div: " + e.getClass().getName());
        }
        try {
            System.out.println(rem(1, zero));
        } catch (ArithmeticException e) {
            System.out.println("int rem: " + e.getClass().getName());
        }
        try {
            System.out.println(divL(1L, zeroL));
        } catch (ArithmeticException e) {
            System.out.println("long div: " + e.getClass().getName());
        }
        try {
            System.out.println(remL(1L, zeroL));
        } catch (ArithmeticException e) {
            System.out.println("long rem: " + e.getClass().getName());
        }
        try {
            int x = 5;
            x /= zero;
            System.out.println(x);
        } catch (ArithmeticException e) {
            System.out.println("2addr div: " + e.getClass().getName());
        }
        // An exception thrown mid-expression leaves earlier side effects.
        int[] counter = {0};
        try {
            counter[0]++;
            int r = counter[0] / zero;
            counter[0] = r;
        } catch (ArithmeticException e) {
            System.out.println("counter " + counter[0]);
        }
        System.out.println(1.0 / zero + " " + -1.0 / zero + " " + 0.0 / zero + " " + 1.0f / zero + " " + 1.0 % zero);
        System.out.println(5.5 % 2 + " " + -5.5 % 2 + " " + 5.5f % -2f + " " + Double.MAX_VALUE % 0.1);
        System.out.println(7 / 2 + " " + -7 / 2 + " " + 7 / -2 + " " + 7 % 3 + " " + -7 % 3 + " " + 7 % -3 + " " + -7 % -3);
        System.out.println(-7L / 2 + " " + -7L % 3 + " " + Math.floorDiv(-7, 2) + " " + Math.floorMod(-7, 3) + " " + Math.floorMod(-7L, 3L));
        int v = -1000003;
        System.out.println(v / 3 + " " + v % 3 + " " + v / 127 + " " + v % 127 + " " + v / -128 + " " + v / 32767 + " " + v % -32768 + " " + v / 1);
        System.out.println(Integer.MIN_VALUE / -1 + " " + Integer.MIN_VALUE % -1 + " " + Long.MIN_VALUE / -1L);
        int m1 = -1 + zero;
        System.out.println(Integer.MIN_VALUE / m1 + " " + Long.MIN_VALUE / (long) m1 + " " + Long.MIN_VALUE % (long) m1);
        // Division inside a loop guarded by a check on the divisor.
        int ok = 0, bad = 0;
        for (int d = -2; d <= 2; d++) {
            try {
                ok += 100 / d;
            } catch (ArithmeticException e) {
                bad++;
            }
        }
        System.out.println("ok " + ok + " bad " + bad);
    }
}
