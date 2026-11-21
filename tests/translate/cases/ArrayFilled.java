import java.util.Arrays;

// Array initializers with non-constant elements: d8 uses filled-new-array
// (int and reference element types) or new-array plus aput-* stores.
public class ArrayFilled {
    static int n(int x) { return x * 3; }
    static String str(int x) { return "s" + x; }

    public static void main(String[] args) {
        int a = args.length + 1, b = a * 2, c = b - 7;
        int[] ints = {a, b, c};
        int[] ints5 = {a, b, c, n(a), n(b)};
        int[] ints6 = {a, b, c, n(a), n(b), n(c)};
        String[] strs = {str(a), str(b), null};
        Object[] objs = {str(a), ints, null, Integer.valueOf(c)};
        long[] longs = {a, (long) b << 33, -c};
        float[] floats = {a / 2f, b, c * 0.5f};
        double[] doubles = {a / 3.0, b, Math.sqrt(c * c)};
        byte[] bytes = {(byte) a, (byte) (b * 100), (byte) c};
        short[] shorts = {(short) a, (short) (b * 10000), (short) c};
        char[] chars = {(char) ('a' + a), (char) ('a' + b), (char) c};
        boolean[] bools = {a > b, b > c, a == 1};
        int[][] nested = {ints, {a}, null, {b, c}};
        System.out.println(Arrays.toString(ints) + Arrays.toString(ints5) + Arrays.toString(ints6));
        System.out.println(Arrays.toString(strs));
        System.out.println(objs[0] + " " + (objs[1] == ints) + " " + objs[2] + " " + objs[3]);
        System.out.println(Arrays.toString(longs) + Arrays.toString(floats) + Arrays.toString(doubles));
        System.out.println(Arrays.toString(bytes) + Arrays.toString(shorts) + Arrays.toString((int[]) toInts(chars)) + Arrays.toString(bools));
        System.out.println(Arrays.deepToString(nested));
        // Varargs creates filled arrays too.
        System.out.println(Arrays.asList(str(1), str(2), str(3)));
        System.out.println(sum(a, b, c) + " " + sum());
        // Mixed constant and non-constant elements.
        int[] mixed = {1, a, 3, b, 5};
        System.out.println(Arrays.toString(mixed));
        // Array of interfaces / of a superclass holding subclasses.
        CharSequence[] seqs = {str(a), new StringBuilder("sb"), null};
        Number[] nums = {a, (long) b, (double) c};
        System.out.println(seqs[0] + " " + seqs[1] + " " + seqs[2] + " " + Arrays.toString(nums));
        System.out.println(seqs.getClass().getSimpleName() + " " + nums.getClass().getSimpleName());
    }

    static int sum(int... xs) {
        int s = 0;
        for (int x : xs) s += x;
        return s;
    }

    static int[] toInts(char[] cs) {
        int[] r = new int[cs.length];
        for (int i = 0; i < cs.length; i++) r[i] = cs[i];
        return r;
    }
}
