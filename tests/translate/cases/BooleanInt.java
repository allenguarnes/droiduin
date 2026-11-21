// Booleans are ints in dex: logic ops, xor, arrays of boolean (aget-boolean),
// boolean fields, boolean returns, and booleans flowing into int contexts.
public class BooleanInt {
    static boolean sflag;
    boolean iflag;
    static boolean[] flags = new boolean[4];

    static boolean isOdd(int x) { return (x & 1) != 0; }
    static boolean not(boolean b) { return !b; }
    static int toInt(boolean b) { return b ? 1 : 0; }
    static boolean xor(boolean a, boolean b) { return a ^ b; }

    public static void main(String[] args) {
        for (int i = 0; i < 4; i++) {
            boolean b = isOdd(i);
            System.out.println(i + " odd=" + b + " not=" + not(b) + " int=" + toInt(b));
        }
        boolean[][] tt = {{false, false}, {false, true}, {true, false}, {true, true}};
        for (boolean[] p : tt) {
            boolean a = p[0], b = p[1];
            System.out.println(a + "," + b + ": & " + (a & b) + " | " + (a | b) + " ^ " + (a ^ b)
                    + " && " + (a && b) + " || " + (a || b) + " == " + (a == b) + " != " + (a != b)
                    + " xor() " + xor(a, b));
        }
        sflag = true;
        sflag &= false;
        sflag |= true;
        sflag ^= true;
        System.out.println("sflag " + sflag);
        BooleanInt o = new BooleanInt();
        o.iflag = !o.iflag;
        o.iflag ^= sflag;
        System.out.println("iflag " + o.iflag);
        for (int i = 0; i < flags.length; i++) flags[i] = i % 3 == 0;
        int count = 0;
        for (boolean f : flags) if (f) count++;
        System.out.println("flags " + java.util.Arrays.toString(flags) + " count " + count);
        flags[1] ^= true;
        flags[2] |= flags[1];
        System.out.println("flags " + java.util.Arrays.toString(flags));
        // Boolean in conditions mixed with int comparisons.
        boolean ok = count > 1;
        int n = ok ? 10 : 20;
        System.out.println("n " + n);
        Boolean boxed = ok;
        System.out.println("boxed " + boxed + " " + (boxed == Boolean.TRUE) + " " + Boolean.compare(ok, false));
        // Boolean.hashCode, parse, toString.
        System.out.println(Boolean.hashCode(true) + " " + Boolean.hashCode(false) + " " + Boolean.parseBoolean("TRUE"));
        // A boolean computed in a loop and used as a condition later.
        boolean seen = false;
        for (int i = 0; i < 10; i++) seen |= i == 7;
        System.out.println("seen " + seen);
        boolean def = (new boolean[1])[0];
        System.out.println("default " + def);
    }
}
