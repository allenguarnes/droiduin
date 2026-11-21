import java.util.Arrays;

// Varargs: zero/one/many arguments, explicit arrays, null, primitive
// varargs, Object... receiving an array, and overload resolution.
public class Varargs {
    static String ints(int... xs) { return xs == null ? "null" : xs.length + Arrays.toString(xs); }
    static String objs(Object... xs) { return xs == null ? "null" : xs.length + Arrays.deepToString(xs); }
    static String mixed(String head, long... rest) { return head + rest.length + Arrays.toString(rest); }
    static String doubles(double... ds) { double s = 0; for (double d : ds) s += d; return ds.length + ":" + s; }
    static String chars(char... cs) { return new String(cs); }

    static String over(int x) { return "int"; }
    static String over(long x) { return "long"; }
    static String over(int... x) { return "int..."; }
    static String over(Integer x) { return "Integer"; }
    static String over(Object... x) { return "Object..."; }

    @SafeVarargs
    static <T> T last(T... ts) { return ts[ts.length - 1]; }

    public static void main(String[] args) {
        System.out.println(ints() + " " + ints(1) + " " + ints(1, 2, 3) + " " + ints(new int[] {9, 8}) + " " + ints((int[]) null));
        System.out.println(objs() + " " + objs("a") + " " + objs("a", 1, 2.5, 'c', null));
        System.out.println(objs((Object[]) new String[] {"x", "y"}) + " " + objs((Object) new String[] {"x", "y"}) + " " + objs((Object[]) null));
        System.out.println(objs(null, null) + " " + objs(new int[] {1, 2}));
        System.out.println(mixed("h") + " " + mixed("h", 1) + " " + mixed("h", 1, Long.MAX_VALUE, -1));
        System.out.println(doubles() + " " + doubles(1, 2.5f, 3L) + " " + chars('o', 'k'));
        byte b = 1;
        short s = 2;
        long l = 3;
        System.out.println(over(1) + " " + over(b) + " " + over(s) + " " + over(l) + " " + over(Integer.valueOf(1)) + " " + over("s") + " " + over(1.5));
        System.out.println(last("a", "b", "c") + " " + last(1, 2) + " " + last(1, "two"));
        System.out.println(String.format(java.util.Locale.ROOT, "%d-%s-%.2f-%c-%b", 42, "s", 3.14159, 'x', null));
        System.out.println(String.join("|", "a", "b", "c") + " " + Arrays.asList(1, 2, 3).size() + " " + Arrays.asList(new int[] {1, 2, 3}).size());
        // Large varargs call (many args: invoke-range territory).
        System.out.println(ints(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20));
    }
}
