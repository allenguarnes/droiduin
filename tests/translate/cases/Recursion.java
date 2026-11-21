// Recursion: direct, mutual, with wide arguments and returns, deep enough to
// matter, memoized, and a caught StackOverflowError.
public class Recursion {
    static int fib(int n) { return n < 2 ? n : fib(n - 1) + fib(n - 2); }
    static long fact(long n) { return n <= 1 ? 1 : n * fact(n - 1); }
    static double power(double b, int e) { return e == 0 ? 1 : e % 2 == 0 ? square(power(b, e / 2)) : b * power(b, e - 1); }
    static double square(double x) { return x * x; }
    static boolean isEven(int n) { return n == 0 || isOdd(n - 1); }
    static boolean isOdd(int n) { return n != 0 && isEven(n - 1); }
    static int ackermann(int m, int n) {
        if (m == 0) return n + 1;
        if (n == 0) return ackermann(m - 1, 1);
        return ackermann(m - 1, ackermann(m, n - 1));
    }
    static int depth(int n) { return n == 0 ? 0 : 1 + depth(n - 1); }
    static long[] memo = new long[100];
    static long memoFib(int n) {
        if (n < 2) return n;
        if (memo[n] != 0) return memo[n];
        return memo[n] = memoFib(n - 1) + memoFib(n - 2);
    }
    static int infinite(int n) { return infinite(n + 1) + 1; }
    static String hanoi(int n, char from, char to, char via) {
        if (n == 0) return "";
        return hanoi(n - 1, from, via, to) + from + to + " " + hanoi(n - 1, via, to, from);
    }
    static int gcd(int a, int b) { return b == 0 ? a : gcd(b, a % b); }
    static void permute(String prefix, String rest, StringBuilder out) {
        if (rest.isEmpty()) { out.append(prefix).append(' '); return; }
        for (int i = 0; i < rest.length(); i++)
            permute(prefix + rest.charAt(i), rest.substring(0, i) + rest.substring(i + 1), out);
    }

    public static void main(String[] args) {
        System.out.println(fib(20) + " " + fact(20) + " " + fact(21) + " " + power(1.5, 13) + " " + power(2, 62));
        System.out.println(isEven(1000) + " " + isOdd(777) + " " + ackermann(2, 3) + " " + ackermann(3, 3));
        System.out.println(depth(5000) + " " + memoFib(90) + " " + gcd(1071, 462));
        System.out.println(hanoi(3, 'A', 'C', 'B').trim());
        StringBuilder sb = new StringBuilder();
        permute("", "abcd", sb);
        System.out.println(sb.toString().trim());
        try {
            infinite(0);
        } catch (StackOverflowError e) {
            System.out.println("overflow: " + e.getClass().getName());
        }
        System.out.println("after overflow " + fib(10));
    }
}
