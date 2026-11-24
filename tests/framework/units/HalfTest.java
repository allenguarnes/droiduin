import android.util.Half;

/** android.util.Half: conversions, parsing, rounding and ordering of IEEE 754 binary16. */
public class HalfTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        Half one = Half.valueOf(1.0f);
        check(one.halfValue() == (short) 0x3c00 && one.floatValue() == 1.0f, "one");
        check(Half.toFloat(Half.toHalf(65504f)) == 65504f, "max");
        check(Half.toHalf(1e6f) == Half.POSITIVE_INFINITY, "overflow");
        check(Half.toFloat(Half.toHalf(0.1f)) == 0.099975586f, "rounding to nearest");
        check(Half.valueOf("1.5").floatValue() == 1.5f, "parse");
        check(Half.valueOf((short) 0x7e00).isNaN() && Half.isNaN(Half.NaN), "NaN");
        check(Half.toHexString(Half.toHalf(-2f)).equals("-0x1.0p1"), Half.toHexString(Half.toHalf(-2f)));
        check(Half.compare(Half.toHalf(1f), Half.toHalf(2f)) < 0 && Half.less(Half.toHalf(-1f), Half.toHalf(0f)), "order");
        check(Half.toFloat(Half.round(Half.toHalf(2.5f))) == 2f && Half.toFloat(Half.floor(Half.toHalf(-1.5f))) == -2f, "round/floor");
        check(Half.toFloat(Half.MIN_VALUE) == 5.9604645E-8f && Half.getExponent(Half.toHalf(8f)) == 3, "subnormal/exponent");
        check(one.equals(Half.valueOf(1f)) && one.hashCode() == Half.valueOf(1f).hashCode(), "equals");
        System.out.println("ok: HalfTest");
    }
}
