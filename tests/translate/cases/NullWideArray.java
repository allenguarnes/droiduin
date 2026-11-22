// A `double[]` register that is `null` on one path into a loop and an array on the other,
// read with `aget-wide` only where it is an array (Rhino's Interpreter$CallFrame.initializeArgs).
// The worklist reaches the read first along the `null` path (the fall-through, so visited
// first); the element there must not be settled as `long`, or the `double` use clashes.
public class NullWideArray {
    static final Object MARK = new Object();

    static Object[] convert(Object[] args, double[] dbl) {
        Object[] out = args.clone();
        for (int i = 0; i < out.length; i++) {
            if (out[i] == MARK) {
                out[i] = wrap(dbl[i]);
            }
        }
        return out;
    }

    static Object wrap(double d) {
        return d == (int) d ? (Object) Integer.valueOf((int) d) : (Object) Double.valueOf(d);
    }

    static Object[] init(boolean converted, Object[] args, double[] dbl, int shift) {
        Object[] a;
        double[] d;
        if (converted) {
            a = convert(args, dbl);
            d = null;
        } else {
            a = args;
            d = dbl;
        }
        Object[] rest = new Object[a.length - shift];
        int at = shift;
        for (int i = 0; i < rest.length; i++, at++) {
            Object v = a[at];
            if (v == MARK) {
                v = wrap(d[at]);
            }
            rest[i] = v;
        }
        return rest;
    }

    static long sum(boolean useLongs, long[] longs, int n) {
        if (useLongs) {
            longs = null;
        }
        long s = 0;
        for (int i = 0; i < n; i++) {
            s += longs == null ? i : longs[i];
        }
        return s;
    }

    static String show(Object[] a) {
        StringBuilder b = new StringBuilder("[");
        for (Object o : a) {
            b.append(o).append(o == null ? "" : "/" + o.getClass().getSimpleName()).append(' ');
        }
        return b.append(']').toString();
    }

    public static void main(String[] args) {
        Object[] in = {"a", MARK, 3, MARK, "e"};
        double[] dbl = {0, 1.5, 0, 4, 0};
        System.out.println(show(init(false, in, dbl, 0)));
        System.out.println(show(init(false, in, dbl, 2)));
        System.out.println(show(init(true, in, dbl, 1)));
        System.out.println(show(init(true, new Object[] {"x", "y"}, new double[2], 0)));
        try {
            init(false, in, null, 0);
        } catch (NullPointerException e) {
            System.out.println("npe");
        }
        System.out.println(sum(false, new long[] {1L << 40, 2, 3}, 3));
        System.out.println(sum(true, null, 4));
    }
}
