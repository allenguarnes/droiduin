package android.icu.text;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * ICU compact format ("1.2K", "1,2 Mio.", "1.2万") over the JDK's
 * {@link java.text.CompactNumberFormat} with ICU's rounding: the compacted value is rounded
 * to an integer, keeping at least two significant digits ("1.2K", "12K", "123K"), half-even,
 * without trailing zeros. Uncompacted values use the locale's plain number format, grouped
 * only from five integer digits on, as ICU's minimum grouping does. Compact patterns and their
 * plural forms are the JDK's CLDR data (a few long forms differ from ICU's, e.g. French
 * "millier" and Russian "миллиарда").
 */
public class CompactDecimalFormat extends android.icu.text.DecimalFormat {
    /**
     * What every format of one locale and style shares. Building a CompactNumberFormat parses
     * the locale's compact patterns, and apps make an instance per formatted number (a view
     * count per list row), so instances are clones of one prototype.
     */
    private static final class Shared {
        /** Prototypes: only ever cloned. */
        final java.text.NumberFormat compact;
        final java.text.NumberFormat plain;
        /**
         * By integer digits, the power of ten the locale divides by plus one, as an untouched
         * instance finds it; 0 while unknown.
         */
        final byte[] divisorExp = new byte[40];

        Shared(Locale locale, CompactStyle style) {
            compact = java.text.NumberFormat.getCompactNumberInstance(locale,
                    style == CompactStyle.LONG ? java.text.NumberFormat.Style.LONG
                            : java.text.NumberFormat.Style.SHORT);
            compact.setRoundingMode(RoundingMode.HALF_EVEN);
            plain = java.text.NumberFormat.getNumberInstance(locale);
            plain.setRoundingMode(RoundingMode.HALF_EVEN);
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<Locale, Shared> sShort =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<Locale, Shared> sLong =
            new java.util.concurrent.ConcurrentHashMap<>();

    private final java.text.NumberFormat mCompact;
    private final Shared mShared;

    private CompactDecimalFormat(Locale locale, Shared shared) {
        super((java.text.NumberFormat) shared.compact.clone(), locale);
        mShared = shared;
        mCompact = mJdk;
    }

    private static CompactDecimalFormat create(Locale locale, CompactStyle style) {
        java.util.concurrent.ConcurrentHashMap<Locale, Shared> map =
                style == CompactStyle.LONG ? sLong : sShort;
        Shared shared = map.get(locale);
        if (shared == null) {
            shared = new Shared(locale, style);
            Shared raced = map.putIfAbsent(locale, shared);
            if (raced != null) {
                shared = raced;
            }
        }
        return new CompactDecimalFormat(locale, shared);
    }

    public static android.icu.text.CompactDecimalFormat getInstance(android.icu.util.ULocale p0, android.icu.text.CompactDecimalFormat.CompactStyle p1) {
        return create(p0.toLocale(), p1);
    }

    public static android.icu.text.CompactDecimalFormat getInstance(java.util.Locale p0, android.icu.text.CompactDecimalFormat.CompactStyle p1) {
        return create(p0, p1);
    }

    @Override
    public StringBuffer format(double number, StringBuffer toAppendTo,
            java.text.FieldPosition pos) {
        if (Double.isNaN(number) || Double.isInfinite(number)) {
            return mCompact.format(number, toAppendTo, pos);
        }
        return compact(new BigDecimal(number), toAppendTo, pos);
    }

    @Override
    public StringBuffer format(long number, StringBuffer toAppendTo,
            java.text.FieldPosition pos) {
        return compact(BigDecimal.valueOf(number), toAppendTo, pos);
    }

    @Override
    public StringBuffer format(java.math.BigInteger number, StringBuffer toAppendTo,
            java.text.FieldPosition pos) {
        return compact(new BigDecimal(number), toAppendTo, pos);
    }

    @Override
    public StringBuffer format(java.math.BigDecimal number, StringBuffer toAppendTo,
            java.text.FieldPosition pos) {
        return compact(number, toAppendTo, pos);
    }

    private synchronized StringBuffer compact(BigDecimal value, StringBuffer toAppendTo,
            java.text.FieldPosition pos) {
        // The power of ten the locale divides by at this magnitude: the integer digits of a
        // power of ten of the same length minus the digits its compact form shows.
        final int digits = integerDigits(value);
        int divisorExp = 0;
        if (digits > 1) {
            // The same for every instance whose integer digit limits are the prototype's
            // (nothing else changes how many digits the probe shows).
            final byte[] known = mShared.divisorExp;
            final boolean shared = digits < known.length
                    && mCompact.getMinimumIntegerDigits()
                            == mShared.compact.getMinimumIntegerDigits()
                    && mCompact.getMaximumIntegerDigits()
                            == mShared.compact.getMaximumIntegerDigits();
            mCompact.setMaximumFractionDigits(0);
            if (shared && known[digits] != 0) {
                divisorExp = known[digits] - 1;
            } else {
                String probe = mCompact.format(BigDecimal.ONE.scaleByPowerOfTen(digits - 1));
                int shown = 0;
                for (int i = 0; i < probe.length(); i++) {
                    if (Character.isDigit(probe.charAt(i))) {
                        shown++;
                    }
                }
                divisorExp = Math.max(0, digits - shown);
                if (shared) {
                    known[digits] = (byte) (divisorExp + 1);
                }
            }
        }
        BigDecimal scaled = value.scaleByPowerOfTen(-divisorExp);
        BigDecimal rounded = (integerDigits(scaled) >= 2
                ? scaled.setScale(0, RoundingMode.HALF_EVEN)
                : scaled.round(new MathContext(2, RoundingMode.HALF_EVEN))).stripTrailingZeros();
        final int fraction = Math.max(0, rounded.scale());
        if (divisorExp == 0) {
            java.text.NumberFormat plain = (java.text.NumberFormat) mShared.plain.clone();
            plain.setMaximumFractionDigits(fraction);
            plain.setGroupingUsed(integerDigits(rounded) >= 5);
            return plain.format(rounded, toAppendTo, pos);
        }
        mCompact.setMaximumFractionDigits(fraction);
        // CompactNumberFormat keeps the fraction digits only when formatting a double.
        return mCompact.format(rounded.scaleByPowerOfTen(divisorExp).doubleValue(), toAppendTo,
                pos);
    }

    /** Digits before the decimal point; 1 for zero and fractions. */
    private static int integerDigits(BigDecimal v) {
        return v.signum() == 0 ? 1 : Math.max(1, v.precision() - v.scale());
    }

    public enum CompactStyle {
        LONG, SHORT;
    }
}
