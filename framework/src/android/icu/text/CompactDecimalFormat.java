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
    private final java.text.NumberFormat mCompact;

    private CompactDecimalFormat(Locale locale, CompactStyle style) {
        super(java.text.NumberFormat.getCompactNumberInstance(locale,
                style == CompactStyle.LONG ? java.text.NumberFormat.Style.LONG
                        : java.text.NumberFormat.Style.SHORT), locale);
        mCompact = mJdk;
        mCompact.setRoundingMode(RoundingMode.HALF_EVEN);
    }

    public static android.icu.text.CompactDecimalFormat getInstance(android.icu.util.ULocale p0, android.icu.text.CompactDecimalFormat.CompactStyle p1) {
        return new CompactDecimalFormat(p0.toLocale(), p1);
    }

    public static android.icu.text.CompactDecimalFormat getInstance(java.util.Locale p0, android.icu.text.CompactDecimalFormat.CompactStyle p1) {
        return new CompactDecimalFormat(p0, p1);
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
            mCompact.setMaximumFractionDigits(0);
            String probe = mCompact.format(BigDecimal.ONE.scaleByPowerOfTen(digits - 1));
            int shown = 0;
            for (int i = 0; i < probe.length(); i++) {
                if (Character.isDigit(probe.charAt(i))) {
                    shown++;
                }
            }
            divisorExp = Math.max(0, digits - shown);
        }
        BigDecimal scaled = value.scaleByPowerOfTen(-divisorExp);
        BigDecimal rounded = (integerDigits(scaled) >= 2
                ? scaled.setScale(0, RoundingMode.HALF_EVEN)
                : scaled.round(new MathContext(2, RoundingMode.HALF_EVEN))).stripTrailingZeros();
        final int fraction = Math.max(0, rounded.scale());
        if (divisorExp == 0) {
            java.text.NumberFormat plain = java.text.NumberFormat.getNumberInstance(mLocale);
            plain.setRoundingMode(RoundingMode.HALF_EVEN);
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
