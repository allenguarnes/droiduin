package android.icu.number;

/**
 * How a number is rounded: fraction digits ({@link FractionPrecision}), significant digits or
 * unlimited. Increments, currency precision and rounding priority are not implemented.
 */
public abstract class Precision {
    /** Whether trailing zeros are dropped from whole numbers. */
    boolean mHideIfWhole;

    Precision() {
    }

    /** {@code value} rounded with {@code mode}. */
    abstract java.math.BigDecimal round(java.math.BigDecimal value, java.math.RoundingMode mode);

    /** The fraction digits always shown for {@code rounded}. */
    abstract int minFractionDigits(java.math.BigDecimal rounded);

    /** A copy to set flags on. */
    abstract Precision copy();

    public static android.icu.number.CurrencyPrecision currency(android.icu.util.Currency.CurrencyUsage p0) {
        throw new droiduin.NotImplemented("android.icu.number.Precision#currency(android.icu.util.Currency.CurrencyUsage)");
    }

    public static android.icu.number.FractionPrecision fixedFraction(int digits) {
        return new Fraction(checkDigits(digits), digits);
    }

    public static android.icu.number.Precision fixedSignificantDigits(int digits) {
        return new Significant(checkSignificant(digits), digits);
    }

    public static android.icu.number.Precision increment(java.math.BigDecimal p0) {
        throw new droiduin.NotImplemented("android.icu.number.Precision#increment(java.math.BigDecimal)");
    }

    public static android.icu.number.FractionPrecision integer() {
        return new Fraction(0, 0);
    }

    public static android.icu.number.FractionPrecision maxFraction(int digits) {
        return new Fraction(0, checkDigits(digits));
    }

    public static android.icu.number.Precision maxSignificantDigits(int digits) {
        return new Significant(1, checkSignificant(digits));
    }

    public static android.icu.number.FractionPrecision minFraction(int digits) {
        return new Fraction(checkDigits(digits), -1);
    }

    public static android.icu.number.FractionPrecision minMaxFraction(int min, int max) {
        if (checkDigits(min) > checkDigits(max)) {
            throw new IllegalArgumentException("Fraction length must be between 0 and 999 (inclusive).");
        }
        return new Fraction(min, max);
    }

    public static android.icu.number.Precision minMaxSignificantDigits(int min, int max) {
        if (checkSignificant(min) > checkSignificant(max)) {
            throw new IllegalArgumentException("Significant digits must be between 1 and 999 (inclusive).");
        }
        return new Significant(min, max);
    }

    public static android.icu.number.Precision minSignificantDigits(int digits) {
        return new Significant(checkSignificant(digits), -1);
    }

    public android.icu.number.Precision trailingZeroDisplay(android.icu.number.NumberFormatter.TrailingZeroDisplay display) {
        Precision p = copy();
        p.mHideIfWhole = display == NumberFormatter.TrailingZeroDisplay.HIDE_IF_WHOLE;
        return p;
    }

    public static android.icu.number.Precision unlimited() {
        return new Fraction(0, -1);
    }

    private static int checkDigits(int digits) {
        if (digits < 0 || digits > 999) {
            throw new IllegalArgumentException("Fraction length must be between 0 and 999 (inclusive).");
        }
        return digits;
    }

    private static int checkSignificant(int digits) {
        if (digits < 1 || digits > 999) {
            throw new IllegalArgumentException("Significant digits must be between 1 and 999 (inclusive).");
        }
        return digits;
    }

    /** Between {@code min} and {@code max} fraction digits ({@code max} -1: unlimited). */
    static final class Fraction extends FractionPrecision {
        final int mMin;
        final int mMax;

        Fraction(int min, int max) {
            mMin = min;
            mMax = max;
        }

        @Override
        java.math.BigDecimal round(java.math.BigDecimal value, java.math.RoundingMode mode) {
            return mMax < 0 ? value : value.setScale(mMax, mode);
        }

        @Override
        int minFractionDigits(java.math.BigDecimal rounded) {
            return mMin;
        }

        @Override
        Precision copy() {
            Fraction f = new Fraction(mMin, mMax);
            f.mHideIfWhole = mHideIfWhole;
            return f;
        }
    }

    /** Between {@code min} and {@code max} significant digits ({@code max} -1: unlimited). */
    static final class Significant extends Precision {
        final int mMin;
        final int mMax;

        Significant(int min, int max) {
            mMin = min;
            mMax = max;
        }

        @Override
        java.math.BigDecimal round(java.math.BigDecimal value, java.math.RoundingMode mode) {
            return mMax < 0 ? value : value.round(new java.math.MathContext(mMax, mode));
        }

        @Override
        int minFractionDigits(java.math.BigDecimal rounded) {
            // The digits before the point (none for 0.0x) count toward the minimum.
            int magnitude = rounded.signum() == 0 ? 1 : rounded.precision() - rounded.scale();
            return Math.max(0, mMin - magnitude);
        }

        @Override
        Precision copy() {
            Significant s = new Significant(mMin, mMax);
            s.mHideIfWhole = mHideIfWhole;
            return s;
        }
    }
}
