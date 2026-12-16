package android.icu.text;

/**
 * ICU decimal format over {@link java.text.DecimalFormat}: patterns, symbols, affixes,
 * grouping and digit counts go to the JDK format. Significant digits (set through the API;
 * {@code @} in patterns is not parsed) round here before the JDK format prints the result.
 * Other ICU-only features such as padding and rounding increments are not implemented.
 */
public class DecimalFormat extends android.icu.text.NumberFormat {
    public static final int MINIMUM_GROUPING_DIGITS_AUTO = -2;
    public static final int MINIMUM_GROUPING_DIGITS_MIN2 = -3;
    public static final int PAD_AFTER_PREFIX = 1;
    public static final int PAD_AFTER_SUFFIX = 3;
    public static final int PAD_BEFORE_PREFIX = 0;
    public static final int PAD_BEFORE_SUFFIX = 2;
    public DecimalFormat() {
        this(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT));
    }
    public DecimalFormat(String p0) {
        this(new java.text.DecimalFormat(p0,
                java.text.DecimalFormatSymbols.getInstance(
                        java.util.Locale.getDefault(java.util.Locale.Category.FORMAT))),
                java.util.Locale.getDefault(java.util.Locale.Category.FORMAT));
    }
    public DecimalFormat(String p0, android.icu.text.DecimalFormatSymbols p1) {
        this(new java.text.DecimalFormat(p0, p1.jdk()), p1.getLocale());
    }
    public DecimalFormat(String p0, android.icu.text.DecimalFormatSymbols p1, android.icu.text.CurrencyPluralInfo p2, int p3) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#<init>(java.lang.String,android.icu.text.DecimalFormatSymbols,android.icu.text.CurrencyPluralInfo,int)");
    }
    public void applyLocalizedPattern(String p0) {
        decimal("applyLocalizedPattern(String)").applyLocalizedPattern(p0);
    }
    public void applyPattern(String p0) {
        decimal("applyPattern(String)").applyPattern(p0);
    }
    public boolean areSignificantDigitsUsed() {
        return mMinSig != -1 || mMaxSig != -1;
    }
    public StringBuffer format(double p0, StringBuffer p1, java.text.FieldPosition p2) {
        if (!significant() || Double.isNaN(p0) || Double.isInfinite(p0)) {
            return mJdk.format(p0, p1, p2);
        }
        java.math.BigDecimal rounded = roundSignificant(java.math.BigDecimal.valueOf(p0));
        java.text.DecimalFormat d = significantFormat(rounded);
        // BigDecimal has no negative zero; ICU keeps the sign of -0.0.
        return rounded.signum() == 0 && Double.doubleToRawLongBits(p0) < 0
                ? d.format(-0.0, p1, p2) : d.format(rounded, p1, p2);
    }
    public StringBuffer format(long p0, StringBuffer p1, java.text.FieldPosition p2) {
        return significant() ? format(java.math.BigDecimal.valueOf(p0), p1, p2)
                : mJdk.format(p0, p1, p2);
    }
    public StringBuffer format(java.math.BigInteger p0, StringBuffer p1, java.text.FieldPosition p2) {
        return significant() ? format(new java.math.BigDecimal(p0), p1, p2)
                : mJdk.format(p0, p1, p2);
    }
    public StringBuffer format(java.math.BigDecimal p0, StringBuffer p1, java.text.FieldPosition p2) {
        if (!significant()) {
            return mJdk.format(p0, p1, p2);
        }
        java.math.BigDecimal rounded = roundSignificant(p0);
        return significantFormat(rounded).format(rounded, p1, p2);
    }
    public StringBuffer format(android.icu.math.BigDecimal p0, StringBuffer p1, java.text.FieldPosition p2) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#format(android.icu.math.BigDecimal,java.lang.StringBuffer,java.text.FieldPosition)");
    }
    public android.icu.text.CurrencyPluralInfo getCurrencyPluralInfo() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#getCurrencyPluralInfo()");
    }
    public android.icu.util.Currency.CurrencyUsage getCurrencyUsage() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#getCurrencyUsage()");
    }
    public android.icu.text.DecimalFormatSymbols getDecimalFormatSymbols() {
        return new DecimalFormatSymbols(decimal("getDecimalFormatSymbols()")
                .getDecimalFormatSymbols(), mLocale);
    }
    public int getFormatWidth() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#getFormatWidth()");
    }
    public int getGroupingSize() {
        return decimal("getGroupingSize()").getGroupingSize();
    }
    public java.math.MathContext getMathContext() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#getMathContext()");
    }
    public android.icu.math.MathContext getMathContextICU() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#getMathContextICU()");
    }
    public int getMaximumSignificantDigits() {
        if (!areSignificantDigitsUsed()) {
            return -1;
        }
        int min = getMinimumSignificantDigits();
        return mMaxSig < 0 ? MAX_SIG : Math.min(Math.max(mMaxSig, min), MAX_SIG);
    }
    public byte getMinimumExponentDigits() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#getMinimumExponentDigits()");
    }
    public int getMinimumGroupingDigits() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#getMinimumGroupingDigits()");
    }
    public int getMinimumSignificantDigits() {
        if (!areSignificantDigitsUsed()) {
            return -1;
        }
        return Math.min(Math.max(mMinSig, 1), MAX_SIG);
    }
    public int getMultiplier() {
        return decimal("getMultiplier()").getMultiplier();
    }
    public String getNegativePrefix() {
        return decimal("getNegativePrefix()").getNegativePrefix();
    }
    public String getNegativeSuffix() {
        return decimal("getNegativeSuffix()").getNegativeSuffix();
    }
    public char getPadCharacter() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#getPadCharacter()");
    }
    public int getPadPosition() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#getPadPosition()");
    }
    @Deprecated public int getParseMaxDigits() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#getParseMaxDigits()");
    }
    public String getPositivePrefix() {
        return decimal("getPositivePrefix()").getPositivePrefix();
    }
    public String getPositiveSuffix() {
        return decimal("getPositiveSuffix()").getPositiveSuffix();
    }
    public java.math.BigDecimal getRoundingIncrement() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#getRoundingIncrement()");
    }
    public int getSecondaryGroupingSize() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#getSecondaryGroupingSize()");
    }
    public boolean isDecimalPatternMatchRequired() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#isDecimalPatternMatchRequired()");
    }
    public boolean isDecimalSeparatorAlwaysShown() {
        return decimal("isDecimalSeparatorAlwaysShown()").isDecimalSeparatorAlwaysShown();
    }
    public boolean isExponentSignAlwaysShown() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#isExponentSignAlwaysShown()");
    }
    public boolean isParseBigDecimal() {
        return decimal("isParseBigDecimal()").isParseBigDecimal();
    }
    public boolean isParseCaseSensitive() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#isParseCaseSensitive()");
    }
    public boolean isParseNoExponent() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#isParseNoExponent()");
    }
    public boolean isScientificNotation() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#isScientificNotation()");
    }
    public boolean isSignAlwaysShown() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#isSignAlwaysShown()");
    }
    public Number parse(String p0, java.text.ParsePosition p1) {
        return mJdk.parse(p0, p1);
    }
    public void setCurrencyPluralInfo(android.icu.text.CurrencyPluralInfo p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setCurrencyPluralInfo(android.icu.text.CurrencyPluralInfo)");
    }
    public void setCurrencyUsage(android.icu.util.Currency.CurrencyUsage p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setCurrencyUsage(android.icu.util.Currency.CurrencyUsage)");
    }
    public void setDecimalFormatSymbols(android.icu.text.DecimalFormatSymbols p0) {
        decimal("setDecimalFormatSymbols(DecimalFormatSymbols)").setDecimalFormatSymbols(p0.jdk());
    }
    public void setDecimalPatternMatchRequired(boolean p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setDecimalPatternMatchRequired(boolean)");
    }
    public void setDecimalSeparatorAlwaysShown(boolean p0) {
        decimal("setDecimalSeparatorAlwaysShown(boolean)").setDecimalSeparatorAlwaysShown(p0);
    }
    public void setExponentSignAlwaysShown(boolean p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setExponentSignAlwaysShown(boolean)");
    }
    public void setFormatWidth(int p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setFormatWidth(int)");
    }
    public void setGroupingSize(int p0) {
        decimal("setGroupingSize(int)").setGroupingSize(p0);
    }
    public void setMathContext(java.math.MathContext p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setMathContext(java.math.MathContext)");
    }
    public void setMathContextICU(android.icu.math.MathContext p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setMathContextICU(android.icu.math.MathContext)");
    }
    public void setMaximumSignificantDigits(int p0) {
        if (mMinSig >= 0 && mMinSig > p0) {
            mMinSig = p0;
        }
        mMaxSig = p0;
    }
    public void setMinimumExponentDigits(byte p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setMinimumExponentDigits(byte)");
    }
    public void setMinimumGroupingDigits(int p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setMinimumGroupingDigits(int)");
    }
    public void setMinimumSignificantDigits(int p0) {
        if (mMaxSig >= 0 && mMaxSig < p0) {
            mMaxSig = p0;
        }
        mMinSig = p0;
    }
    public void setMultiplier(int p0) {
        decimal("setMultiplier(int)").setMultiplier(p0);
    }
    public void setNegativePrefix(String p0) {
        decimal("setNegativePrefix(String)").setNegativePrefix(p0);
    }
    public void setNegativeSuffix(String p0) {
        decimal("setNegativeSuffix(String)").setNegativeSuffix(p0);
    }
    public void setPadCharacter(char p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setPadCharacter(char)");
    }
    public void setPadPosition(int p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setPadPosition(int)");
    }
    public void setParseBigDecimal(boolean p0) {
        decimal("setParseBigDecimal(boolean)").setParseBigDecimal(p0);
    }
    public void setParseCaseSensitive(boolean p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setParseCaseSensitive(boolean)");
    }
    @Deprecated public void setParseMaxDigits(int p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setParseMaxDigits(int)");
    }
    public void setParseNoExponent(boolean p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setParseNoExponent(boolean)");
    }
    public void setPositivePrefix(String p0) {
        decimal("setPositivePrefix(String)").setPositivePrefix(p0);
    }
    public void setPositiveSuffix(String p0) {
        decimal("setPositiveSuffix(String)").setPositiveSuffix(p0);
    }
    public void setRoundingIncrement(java.math.BigDecimal p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setRoundingIncrement(java.math.BigDecimal)");
    }
    public void setRoundingIncrement(android.icu.math.BigDecimal p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setRoundingIncrement(android.icu.math.BigDecimal)");
    }
    public void setRoundingIncrement(double p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setRoundingIncrement(double)");
    }
    public void setScientificNotation(boolean p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setScientificNotation(boolean)");
    }
    public void setSecondaryGroupingSize(int p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setSecondaryGroupingSize(int)");
    }
    public void setSignAlwaysShown(boolean p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#setSignAlwaysShown(boolean)");
    }
    public void setSignificantDigitsUsed(boolean p0) {
        if (p0 != areSignificantDigitsUsed()) {
            mMinSig = p0 ? 1 : -1;
            mMaxSig = p0 ? 6 : -1;
        }
    }
    public String toLocalizedPattern() {
        return decimal("toLocalizedPattern()").toLocalizedPattern();
    }
    public String toPattern() {
        return decimal("toPattern()").toPattern();
    }

    /** ICU's cap on integer, fraction and significant digit counts. */
    private static final int MAX_SIG = 999;

    /** Significant digit limits as set, -1 when unset (ICU resolves them at format time). */
    private int mMinSig = -1;
    private int mMaxSig = -1;

    /**
     * Whether formatting rounds to significant digits.
     * shortcut: a compact format keeps the JDK's compact rounding, since the JDK hides the
     * compact divisor; port ICU's compact rounding if an app needs both.
     */
    private boolean significant() {
        return areSignificantDigitsUsed() && mJdk instanceof java.text.DecimalFormat;
    }

    /** {@code value} times the multiplier, rounded to the maximum significant digits. */
    private java.math.BigDecimal roundSignificant(java.math.BigDecimal value) {
        java.text.DecimalFormat d = (java.text.DecimalFormat) mJdk;
        if (d.getMultiplier() != 1) {
            value = value.multiply(java.math.BigDecimal.valueOf(d.getMultiplier()));
        }
        return value.round(new java.math.MathContext(getMaximumSignificantDigits(),
                d.getRoundingMode()));
    }

    /**
     * A copy of the JDK format showing {@code rounded} with at least the minimum significant
     * digits and no further rounding.
     */
    private java.text.DecimalFormat significantFormat(java.math.BigDecimal rounded) {
        java.text.DecimalFormat d = (java.text.DecimalFormat) mJdk.clone();
        d.setMultiplier(1);
        int magnitude = rounded.signum() == 0 ? 0 : rounded.precision() - rounded.scale() - 1;
        int minFrac = Math.max(0, getMinimumSignificantDigits() - 1 - magnitude);
        d.setMaximumFractionDigits(Math.max(minFrac, rounded.stripTrailingZeros().scale()));
        d.setMinimumFractionDigits(minFrac);
        return d;
    }

    /** The locale the format was made for. */
    final java.util.Locale mLocale;

    private DecimalFormat(java.util.Locale locale) {
        this(java.text.NumberFormat.getNumberInstance(locale), locale);
    }

    /** Wraps a JDK format; {@link CompactDecimalFormat} passes a compact one. */
    DecimalFormat(java.text.NumberFormat jdk, java.util.Locale locale) {
        mJdk = jdk;
        mLocale = locale;
    }

    /** The JDK decimal format behind this one, which {@code member} needs. */
    private java.text.DecimalFormat decimal(String member) {
        if (!(mJdk instanceof java.text.DecimalFormat d)) {
            throw new droiduin.NotImplemented("android.icu.text.DecimalFormat#" + member
                    + " on a " + getClass().getName());
        }
        return d;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof DecimalFormat other && getClass() == other.getClass()
                && mJdk.equals(other.mJdk) && mMinSig == other.mMinSig
                && mMaxSig == other.mMaxSig;
    }

    @Override
    public int hashCode() {
        return mJdk.hashCode();
    }
}
