import java.util.ArrayList;
import java.util.List;

// Ternaries mixing null with objects, arrays and boxed values: join points
// where one incoming value is the untyped zero constant.
public class TernaryNull {
    interface Shape { String name(); }
    static class Sq implements Shape { public String name() { return "sq"; } }
    static class Ci implements Shape { public String name() { return "ci"; } }

    static String s(boolean b) { return b ? "yes" : null; }
    static int[] arr(boolean b) { return b ? new int[] {1, 2} : null; }
    static Shape shape(int k) { return k == 0 ? null : k == 1 ? new Sq() : new Ci(); }
    static Integer boxed(boolean b) { return b ? Integer.valueOf(7) : null; }
    static Object any(int k) { return k == 0 ? null : k == 1 ? (Object) "str" : (Object) new int[] {9}; }
    static Number num(boolean b) { return b ? (Number) Integer.valueOf(1) : (Number) Double.valueOf(2.5); }

    static String describe(Object o) {
        if (o == null) return "null";
        if (o instanceof int[]) return "int[" + ((int[]) o).length + "]";
        return o.toString();
    }

    public static void main(String[] args) {
        System.out.println(s(true) + " " + s(false));
        int[] a = arr(true), b = arr(false);
        System.out.println((a == null ? "null" : String.valueOf(a.length)) + " " + (b == null ? "null" : "len"));
        for (int k = 0; k < 3; k++) {
            Shape sh = shape(k);
            System.out.println("shape " + k + ": " + (sh == null ? "none" : sh.name()));
            System.out.println("any " + k + ": " + describe(any(k)));
        }
        System.out.println(boxed(true) + " " + boxed(false));
        System.out.println(num(true) + " " + num(false));

        // Classic unboxing trap: `cond ? null : 0` has type Integer, then unboxes.
        try {
            int v = true ? (Integer) null : 0;
            System.out.println("no NPE " + v);
        } catch (NullPointerException e) {
            System.out.println("ternary unbox: " + e.getClass().getName());
        }
        // Nested ternary of String/null passed to an overloaded method.
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            String v = i % 2 == 0 ? (i == 0 ? null : "even" + i) : (i == 3 ? null : "odd" + i);
            out.add(v);
        }
        System.out.println(out);
        // Ternary selecting between arrays of different element types as Object.
        for (int i = 0; i < 3; i++) {
            Object o = i == 0 ? new long[] {1L} : i == 1 ? new String[] {"s"} : null;
            System.out.println(o == null ? "null" : o.getClass().getSimpleName());
        }
        // Null as an argument to a method expecting an array, and as a receiver of ==.
        String[] sa = Math.abs(args.length) > 100 ? new String[0] : null;
        System.out.println(sa == null);
        Object x = sa;
        System.out.println(x == null ? "x null" : "x set");
    }
}
