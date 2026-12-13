import java.util.Arrays;

// Wide constants stored element by element (aput-wide), which the translator types from the
// array's element type: long[] and double[] parameters, the same bit patterns stored into
// both, a store into a null array (NPE), and an array that is a long[] or null by branch.
public class AputWide {
    static void longs(long[] a) {
        a[0] = 0L;
        a[1] = -1L;
        a[2] = Long.MIN_VALUE;
        a[3] = Long.MAX_VALUE;
        a[4] = 0x0123456789ABCDEFL;
        a[5] = 0x7FF8000000000001L;
        a[6] = 4607182418800017408L;
        a[7] = 42L;
    }

    static void doubles(double[] a) {
        a[0] = 0d;
        a[1] = -0d;
        a[2] = Double.NaN;
        a[3] = Double.NEGATIVE_INFINITY;
        a[4] = Double.MIN_VALUE;
        a[5] = Double.MAX_VALUE;
        a[6] = 1d;
        a[7] = 0.1;
    }

    static void both(long[] l, double[] d) {
        l[0] = 0L;
        d[0] = 0d;
        l[1] = 4607182418800017408L;
        d[1] = 1d;
        d[2] = 1d;
        l[2] = 4607182418800017408L;
    }

    static void maybeNull(boolean real, long v) {
        long[] a = real ? new long[1] : null;
        try {
            a[0] = 5L;
            a[0] += v;
            System.out.println("stored " + a[0]);
        } catch (NullPointerException e) {
            System.out.println("npe");
        }
    }

    static void storeIntoNull() {
        double[] a = null;
        try {
            a[0] = 2.5;
            System.out.println("no npe");
        } catch (NullPointerException e) {
            System.out.println("npe on null double[]");
        }
    }

    public static void main(String[] args) {
        long[] l = new long[8];
        longs(l);
        System.out.println(Arrays.toString(l));
        double[] d = new double[8];
        doubles(d);
        System.out.println(Arrays.toString(d));
        for (double x : d) {
            System.out.print(Long.toHexString(Double.doubleToRawLongBits(x)) + " ");
        }
        System.out.println();
        long[] bl = new long[3];
        double[] bd = new double[3];
        both(bl, bd);
        System.out.println(Arrays.toString(bl) + " " + Arrays.toString(bd));
        maybeNull(true, 3);
        maybeNull(false, 3);
        storeIntoNull();
    }
}
