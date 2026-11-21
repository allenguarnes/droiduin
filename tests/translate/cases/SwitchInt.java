// Dense switches (packed-switch / tableswitch) and sparse switches
// (sparse-switch / lookupswitch), negative keys, fallthrough, nesting,
// extreme keys, and switches that return a value per case.
public class SwitchInt {
    static String dense(int x) {
        switch (x) {
            case 0: return "zero";
            case 1: return "one";
            case 2: return "two";
            case 3: return "three";
            case 4: return "four";
            case 5: return "five";
            default: return "dense-default";
        }
    }

    static String negDense(int x) {
        switch (x) {
            case -3: return "m3";
            case -2: return "m2";
            case -1: return "m1";
            case 0: return "z";
            case 1: return "p1";
            default: return "nd";
        }
    }

    static String sparse(int x) {
        switch (x) {
            case -1000000: return "neg-million";
            case 1: return "one";
            case 100: return "hundred";
            case 10000: return "ten-thousand";
            case Integer.MAX_VALUE: return "max";
            case Integer.MIN_VALUE: return "min";
            default: return "sparse-default";
        }
    }

    static int fallthrough(int x) {
        int r = 0;
        switch (x) {
            case 1: r += 1;
            case 2: r += 10;
            case 3: r += 100; break;
            case 4: r += 1000;
            default: r += 10000;
        }
        return r;
    }

    static String nested(int a, int b) {
        switch (a) {
            case 0:
                switch (b) { case 0: return "00"; case 1: return "01"; default: return "0?"; }
            case 1:
                switch (b) { case 10: return "1-10"; case 20: return "1-20"; default: return "1?"; }
            default:
                return "??";
        }
    }

    static long typed(int x) {
        long r;
        switch (x) {
            case 1: r = 1L << 40; break;
            case 2: r = (long) 2.5e10; break;
            case 3: r = -1; break;
            default: r = x;
        }
        return r;
    }

    public static void main(String[] args) {
        for (int i = -1; i <= 6; i++) System.out.print(dense(i) + " ");
        System.out.println();
        for (int i = -4; i <= 2; i++) System.out.print(negDense(i) + " ");
        System.out.println();
        int[] keys = {-1000000, 0, 1, 2, 100, 10000, 10001, Integer.MAX_VALUE, Integer.MIN_VALUE};
        for (int k : keys) System.out.print(sparse(k) + " ");
        System.out.println();
        for (int i = 0; i <= 5; i++) System.out.print(fallthrough(i) + " ");
        System.out.println();
        System.out.println(nested(0, 1) + " " + nested(1, 20) + " " + nested(1, 3) + " " + nested(5, 5));
        for (int i = 0; i <= 4; i++) System.out.print(typed(i) + " ");
        System.out.println();
        // Switch whose cases are mostly dense with a gap (javac picks a table).
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            switch (i) {
                case 1: case 2: case 3: sb.append('a'); break;
                case 5: case 6: sb.append('b'); break;
                case 9: sb.append('c'); break;
                default: sb.append('.');
            }
        }
        System.out.println(sb);
        // Switch in a loop with continue/break interplay.
        int acc = 0;
        loop:
        for (int i = 0; i < 20; i++) {
            switch (i % 5) {
                case 0: continue;
                case 3: if (i > 15) break loop; acc += 3; break;
                default: acc += 1;
            }
        }
        System.out.println("acc " + acc);
        // Single-case and empty switches.
        switch (args.length) { case 0: System.out.println("no args"); }
        switch (args.length) { default: System.out.println("default only"); }
    }
}
