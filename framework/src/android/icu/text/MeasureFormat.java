package android.icu.text;

/**
 * Measures with their units, through {@link android.icu.number.LocalizedNumberFormatter}'s
 * units (whose names are not localized; see there), with the digits of the format's
 * {@link NumberFormat}. Several measures are joined with commas (spaces when narrow); the
 * numeric width formats like the short one. Currency formats and unit display names are not
 * implemented, and parsing is unsupported, as in ICU.
 */
public class MeasureFormat extends android.icu.text.UFormat {
    private final java.util.Locale mLocale;
    private final FormatWidth mWidth;
    private final NumberFormat mNumberFormat;

    MeasureFormat() {
        this(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT), FormatWidth.SHORT,
                null);
    }

    private MeasureFormat(java.util.Locale locale, FormatWidth width, NumberFormat format) {
        mLocale = locale;
        mWidth = width;
        mNumberFormat = format != null ? (NumberFormat) format.clone()
                : NumberFormat.getInstance(locale);
    }

    /** One measure, optionally per {@code perUnit}. */
    private String formatOne(android.icu.util.Measure measure,
            android.icu.util.MeasureUnit perUnit) {
        final android.icu.number.NumberFormatter.UnitWidth width = switch (mWidth) {
            case WIDE -> android.icu.number.NumberFormatter.UnitWidth.FULL_NAME;
            case NARROW -> android.icu.number.NumberFormatter.UnitWidth.NARROW;
            default -> android.icu.number.NumberFormatter.UnitWidth.SHORT;
        };
        android.icu.number.LocalizedNumberFormatter f =
                android.icu.number.NumberFormatter.withLocale(mLocale)
                        .unit(measure.getUnit())
                        .unitWidth(width)
                        .precision(android.icu.number.Precision.minMaxFraction(
                                mNumberFormat.getMinimumFractionDigits(),
                                mNumberFormat.getMaximumFractionDigits()))
                        .grouping(mNumberFormat.isGroupingUsed()
                                ? android.icu.number.NumberFormatter.GroupingStrategy.AUTO
                                : android.icu.number.NumberFormatter.GroupingStrategy.OFF);
        if (perUnit != null) {
            f = f.perUnit(perUnit);
        }
        return f.format(measure.getNumber()).toString();
    }
    public final boolean equals(Object p0) {
        return p0 instanceof MeasureFormat o && mLocale.equals(o.mLocale)
                && mWidth == o.mWidth && mNumberFormat.equals(o.mNumberFormat);
    }
    public StringBuffer format(Object p0, StringBuffer p1, java.text.FieldPosition p2) {
        if (p0 instanceof android.icu.util.Measure[] measures) {
            return p1.append(formatMeasures(measures));
        }
        if (p0 instanceof android.icu.util.Measure measure) {
            return p1.append(formatOne(measure, null));
        }
        throw new IllegalArgumentException("Cannot format " + p0);
    }
    public StringBuilder formatMeasurePerUnit(android.icu.util.Measure p0, android.icu.util.MeasureUnit p1, StringBuilder p2, java.text.FieldPosition p3) {
        return p2.append(formatOne(p0, p1));
    }
    public final String formatMeasures(android.icu.util.Measure... p0) {
        return formatMeasures(new StringBuilder(), new java.text.FieldPosition(0), p0)
                .toString();
    }
    public StringBuilder formatMeasures(StringBuilder p0, java.text.FieldPosition p1, android.icu.util.Measure... p2) {
        final String separator = mWidth == FormatWidth.NARROW ? " " : ", ";
        for (int i = 0; i < p2.length; i++) {
            if (i > 0) {
                p0.append(separator);
            }
            p0.append(formatOne(p2[i], null));
        }
        return p0;
    }
    public static android.icu.text.MeasureFormat getCurrencyFormat(android.icu.util.ULocale p0) {
        throw new droiduin.NotImplemented("android.icu.text.MeasureFormat#getCurrencyFormat(android.icu.util.ULocale)");
    }
    public static android.icu.text.MeasureFormat getCurrencyFormat(java.util.Locale p0) {
        throw new droiduin.NotImplemented("android.icu.text.MeasureFormat#getCurrencyFormat(java.util.Locale)");
    }
    public static android.icu.text.MeasureFormat getCurrencyFormat() {
        throw new droiduin.NotImplemented("android.icu.text.MeasureFormat#getCurrencyFormat()");
    }
    public static android.icu.text.MeasureFormat getInstance(android.icu.util.ULocale p0, android.icu.text.MeasureFormat.FormatWidth p1) {
        return getInstance(p0.toLocale(), p1);
    }
    public static android.icu.text.MeasureFormat getInstance(java.util.Locale p0, android.icu.text.MeasureFormat.FormatWidth p1) {
        return new MeasureFormat(p0, p1, null);
    }
    public static android.icu.text.MeasureFormat getInstance(android.icu.util.ULocale p0, android.icu.text.MeasureFormat.FormatWidth p1, android.icu.text.NumberFormat p2) {
        return getInstance(p0.toLocale(), p1, p2);
    }
    public static android.icu.text.MeasureFormat getInstance(java.util.Locale p0, android.icu.text.MeasureFormat.FormatWidth p1, android.icu.text.NumberFormat p2) {
        return new MeasureFormat(p0, p1, p2);
    }
    public final android.icu.util.ULocale getLocale() {
        return android.icu.util.ULocale.forLocale(mLocale);
    }
    public android.icu.text.NumberFormat getNumberFormat() {
        return (NumberFormat) mNumberFormat.clone();
    }
    public String getUnitDisplayName(android.icu.util.MeasureUnit p0) {
        throw new droiduin.NotImplemented("android.icu.text.MeasureFormat#getUnitDisplayName(android.icu.util.MeasureUnit)");
    }
    public android.icu.text.MeasureFormat.FormatWidth getWidth() {
        return mWidth;
    }
    public final int hashCode() {
        return java.util.Objects.hash(mLocale, mWidth, mNumberFormat);
    }
    public android.icu.util.Measure parseObject(String p0, java.text.ParsePosition p1) {
        throw new UnsupportedOperationException();
    }
    public enum FormatWidth {
        NARROW, NUMERIC, SHORT, WIDE;
    }
}
