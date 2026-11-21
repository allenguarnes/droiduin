// NaN and infinity comparisons. Dex has cmpl/cmpg for float and double whose
// NaN bias decides the branch; the translator must keep the right bias.
public class FloatCompare {
    static String cmp(float a, float b) {
        return (a < b ? "<" : "") + (a <= b ? "<=" : "") + (a > b ? ">" : "") + (a >= b ? ">=" : "")
                + (a == b ? "==" : "") + (a != b ? "!=" : "");
    }

    static String cmp(double a, double b) {
        return (a < b ? "<" : "") + (a <= b ? "<=" : "") + (a > b ? ">" : "") + (a >= b ? ">=" : "")
                + (a == b ? "==" : "") + (a != b ? "!=" : "");
    }

    // Negated forms so javac emits both fcmpl and fcmpg.
    static String neg(double a, double b) {
        return (!(a < b) ? "!<" : "") + (!(a > b) ? "!>" : "") + (!(a <= b) ? "!<=" : "") + (!(a >= b) ? "!>=" : "");
    }

    public static void main(String[] args) {
        float[] fs = {Float.NaN, Float.NEGATIVE_INFINITY, -1f, -0f, 0f, 1f, Float.POSITIVE_INFINITY};
        for (float a : fs) {
            StringBuilder sb = new StringBuilder(a + ":");
            for (float b : fs) sb.append(' ').append(cmp(a, b));
            System.out.println(sb);
        }
        double[] ds = {Double.NaN, Double.NEGATIVE_INFINITY, -0.0, 0.0, Double.MIN_VALUE, Double.POSITIVE_INFINITY};
        for (double a : ds) {
            StringBuilder sb = new StringBuilder(a + ":");
            for (double b : ds) sb.append(' ').append(cmp(a, b)).append('/').append(neg(a, b));
            System.out.println(sb);
        }
        double nan = 0.0 / 0.0;
        System.out.println((nan == nan) + " " + (nan != nan) + " " + Double.isNaN(nan) + " " + Double.valueOf(nan).equals(nan));
        System.out.println(Double.compare(nan, 1.0) + " " + Double.compare(0.0, -0.0) + " " + Float.compare(-0f, 0f) + " " + Float.compare(Float.NaN, Float.POSITIVE_INFINITY));
        System.out.println(Math.max(-0.0, 0.0) + " " + Math.min(-0.0, 0.0) + " " + Math.max(nan, 1) + " " + Math.min(1f, Float.NaN));
        System.out.println((0.1 + 0.2 == 0.3) + " " + (0.1f + 0.2f == 0.3f) + " " + (float) 0.1 + " " + (0.1f == 0.1));
        System.out.println(Double.valueOf(0.0).equals(-0.0) + " " + (0.0 == -0.0) + " " + Double.hashCode(-0.0) + " " + Float.hashCode(Float.NaN));
        // Loop that stops on NaN via comparison bias.
        int steps = 0;
        for (double x = 1; x < 1e300 * 1e300 * 0 + 10 || steps == 0; x++) { steps++; if (steps > 20) break; }
        System.out.println("steps " + steps);
        float f = Float.NaN;
        if (f > 0) System.out.println("f>0");
        else if (f < 0) System.out.println("f<0");
        else if (f == 0) System.out.println("f==0");
        else System.out.println("f unordered");
        System.out.println(Math.signum(-0.0) + " " + Math.signum(nan) + " " + Math.copySign(1.0, -0.0) + " " + Math.abs(-0.0f));
        System.out.println(Math.round(Double.NaN) + " " + Math.round(2.5) + " " + Math.round(-2.5) + " " + Math.round(-2.5f) + " " + Math.rint(2.5) + " " + Math.floor(-0.5) + " " + Math.ceil(-0.5));
    }
}
