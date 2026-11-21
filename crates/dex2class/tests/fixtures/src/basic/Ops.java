import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.ArrayList;
import java.util.List;

@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER})
@interface Tag {
    String value() default "x";
    int[] nums() default {1, 2};
    Color color() default Color.RED;
    Class<?> type() default Object.class;
}

enum Color { RED, GREEN, BLUE }

interface Shape { double area(); }

abstract class Base implements Shape {
    protected int id;
    Base(int id) { this.id = id; }
    abstract String name();
    public double area() { return 0; }
}

@Tag(value = "ops", nums = {3, 4, 5}, color = Color.BLUE, type = String.class)
public class Ops extends Base {
    static final String S = "hello\u0000wérld😀";
    static int counter = 7;
    static long big = 0x123456789abcdefL;
    static float fl = 1.5f;
    static double db = -2.25;
    static boolean flag = true;
    static byte by = -3;
    static char ch = 'q';
    static short sh = 300;
    static Object nothing = null;
    static Class<?> klass = Ops.class;
    static int[] table = {1, 2, 3, 4, 5, 6, 7, 8};

    @Tag("field") long wide;
    Object obj;
    boolean z; byte b; char c; short s; float f; double d;
    private final Object lock = new Object();

    Ops(int id) { super(id); }

    @Override String name() { return "ops" + id; }

    @Override @Tag("m") public double area() { return super.area() + id; }

    static int intOps(int a, int b) {
        int r = a + b; r -= a; r *= b; r /= (b | 1); r %= 7;
        r &= a; r |= b; r ^= a; r <<= 2; r >>= 1; r >>>= 1;
        r = a + b - a * b / (a | 1) % 3;
        r += 5; r -= 300; r *= 1000; r = 7 - r; r = 70000 - r; r /= 3; r %= 5;
        r &= 0xff; r |= 0x100; r ^= 0x55; r <<= 3; r >>= 2; r >>>= 1;
        r = -r; r = ~r;
        return r;
    }

    static long longOps(long a, long b) {
        long r = a + b; r -= a; r *= b; r /= (b | 1); r %= 7;
        r &= a; r |= b; r ^= a; r <<= 2; r >>= 1; r >>>= 1;
        r = a + b - a * b / (a | 1) % 3 + (a << (int) b) + (a >> 3) + (a >>> 4);
        return -r + ~r + 0x7fffffffffL + 1L;
    }

    static float floatOps(float a, float b) { return -(a + b - a * b / b % a); }
    static double doubleOps(double a, double b) { return -(a + b - a * b / b % a); }

    static double conversions(int i, long l, float f, double d) {
        long a = i; float b = i; double c = i;
        int e = (int) l; float g = l; double h = l;
        int j = (int) f; long k = (long) f; double m = f;
        int n = (int) d; long o = (long) d; float p = (float) d;
        byte q = (byte) i; char r = (char) i; short s = (short) i;
        return a + b + c + e + g + h + j + k + m + n + o + p + q + r + s;
    }

    static int compares(long a, long b, float c, float d, double e, double f, Object o) {
        int r = 0;
        if (a < b) r++;
        if (c < d) r++;
        if (c > d) r++;
        if (e <= f) r++;
        if (e >= f) r++;
        if (o == null) r++;
        if (o != null && o == klass) r++;
        if (r == 3) r--; if (r != 2) r--; if (r < 1) r--; if (r >= 4) r--; if (r > 5) r--; if (r <= 6) r--;
        if (r == 0) r++; if (r < 0) r++; if (r > 0) r++; if (r >= 0) r++; if (r <= 0) r++;
        while (r < 100) r += r + 1;
        return r;
    }

    static int packed(int x) {
        switch (x) {
            case 1: return 10;
            case 2: return 20;
            case 3: return 30;
            case 4: return 40;
            case 5: return 55;
            default: return -1;
        }
    }

    static int sparse(int x) {
        switch (x) {
            case -1000: return 1;
            case 7: return 2;
            case 99999: return 3;
            case 1 << 20: return 4;
            default: return 0;
        }
    }

    static String strSwitch(String s) {
        switch (s) {
            case "a": return "A";
            case "bb": return "B";
            default: return s;
        }
    }

    static int colorSwitch(Color c) {
        switch (c) {
            case RED: return 1;
            case GREEN: return 2;
            default: return 3;
        }
    }

    static long arrays(int a, int b, int c) {
        int[] ints = new int[]{a, b, c};
        Object[] objs = new Object[]{"x", null, ints};
        long[] longs = {1L, 2L, 0x100000000L};
        double[] doubles = {1.0, 2.5};
        byte[] bytes = {1, 2, 3, -4};
        char[] chars = {'a', 'b'};
        short[] shorts = {100, 200, 300};
        boolean[] bools = new boolean[a];
        float[] floats = {1f, 2f};
        int[][] grid = new int[a][b];
        int[][][] cube = new int[2][3][];
        String[][] strs = new String[3][4];
        int[] six = new int[]{a, b, c, a, b, c};
        bools[0] = true; bytes[1] = (byte) a; chars[0] = (char) b; shorts[2] = (short) c;
        floats[1] = a; doubles[0] = b; longs[2] = c; grid[0][1] = a; strs[1][2] = "s";
        return ints.length + objs.length + longs[a] + (long) doubles[b] + bytes[c] + chars[0]
                + shorts[1] + (bools[0] ? 1 : 0) + (long) floats[0] + grid[0][0] + cube.length
                + strs[0].length + six[5] + table[2] + (objs[1] == null ? 1 : 0);
    }

    static int tryCatch(String s) {
        int r = 0;
        try {
            r = Integer.parseInt(s);
        } catch (NumberFormatException e) {
            r = -1;
        } catch (IllegalStateException | IllegalArgumentException e) {
            r = -2;
        } finally {
            counter++;
        }
        try {
            if (r > 10) throw new RuntimeException("big");
        } catch (Throwable t) {
            r = 10;
        }
        return r;
    }

    int sync(int x) {
        synchronized (lock) {
            obj = x > 0 ? "pos" : null;
            return x + 1;
        }
    }

    synchronized void syncMethod() { counter--; }

    static int many(int a, long b, int c, double d, int e, Object f) {
        return a + (int) b + c + (int) d + e + (f == null ? 0 : 1);
    }

    int fields() {
        wide = big; obj = S; z = flag; b = by; c = ch; s = sh; f = fl; d = db;
        counter = (int) wide + b + c + s + (z ? 1 : 0) + (int) f + (int) d;
        nothing = obj;
        return counter;
    }

    static Object invokes(Ops o, Shape sh, List<String> list) {
        o.name();                         // virtual
        sh.area();                        // interface
        Ops.many(1, 2L, 3, 4.0, 5, o);    // static/range
        o.sync(3);                        // virtual
        new Ops(9).syncMethod();          // direct <init>
        list.add("x");                    // interface
        StringBuilder sb = new StringBuilder();
        sb.append(1).append('c').append(2L).append(1.5f).append(S);
        Object x = o instanceof Shape ? (Shape) o : null;
        return sb.toString() + x + o.hashCode() + Ops.class + int[].class + new ArrayList<String>();
    }

    private int priv() { return id; }

    void params(@Tag("p0") int a, int b, @Tag("p2") String c) { id = a + b + priv() + c.length(); }

    static <T extends Comparable<T>> T max(List<? extends T> xs) throws Exception {
        if (xs.isEmpty()) throw new Exception("empty");
        T m = xs.get(0);
        for (T x : xs) if (x.compareTo(m) > 0) m = x;
        return m;
    }

    class Inner { int v() { return id; } }

    static class Nested { static final long N = 5; }
}
