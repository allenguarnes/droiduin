package android.icu.text;

/**
 * ICU number format over the host JDK's {@code java.text} formats: the factories return a
 * {@link DecimalFormat} around the JDK instance for the locale and style (CLDR data from the
 * JDK, not ICU), and the digit, grouping and rounding settings go to it. Formats of other
 * classes (app subclasses) keep only the {@code format} and {@code parse} dispatch.
 */
public abstract class NumberFormat extends android.icu.text.UFormat {
    public static final int ACCOUNTINGCURRENCYSTYLE = 7;
    public static final int CASHCURRENCYSTYLE = 8;
    public static final int CURRENCYSTYLE = 1;
    public static final int FRACTION_FIELD = 1;
    public static final int INTEGERSTYLE = 4;
    public static final int INTEGER_FIELD = 0;
    public static final int ISOCURRENCYSTYLE = 5;
    public static final int NUMBERSTYLE = 0;
    public static final int PERCENTSTYLE = 2;
    public static final int PLURALCURRENCYSTYLE = 6;
    public static final int SCIENTIFICSTYLE = 3;
    public static final int STANDARDCURRENCYSTYLE = 9;
    public NumberFormat() {
    }
    public StringBuffer format(Object p0, StringBuffer p1, java.text.FieldPosition p2) {
        if (p0 instanceof Long || p0 instanceof Integer || p0 instanceof Short
                || p0 instanceof Byte || p0 instanceof java.util.concurrent.atomic.AtomicInteger
                || p0 instanceof java.util.concurrent.atomic.AtomicLong) {
            return format(((Number) p0).longValue(), p1, p2);
        } else if (p0 instanceof java.math.BigInteger b) {
            return format(b, p1, p2);
        } else if (p0 instanceof java.math.BigDecimal b) {
            return format(b, p1, p2);
        } else if (p0 instanceof android.icu.math.BigDecimal b) {
            return format(b, p1, p2);
        } else if (p0 instanceof Number n) {
            return format(n.doubleValue(), p1, p2);
        }
        throw new IllegalArgumentException("Cannot format given Object as a Number");
    }
    public final String format(double p0) {
        return format(p0, new StringBuffer(), new java.text.FieldPosition(0)).toString();
    }
    public final String format(long p0) {
        return format(p0, new StringBuffer(19), new java.text.FieldPosition(0)).toString();
    }
    public final String format(java.math.BigInteger p0) {
        return format(p0, new StringBuffer(), new java.text.FieldPosition(0)).toString();
    }
    public final String format(java.math.BigDecimal p0) {
        return format(p0, new StringBuffer(), new java.text.FieldPosition(0)).toString();
    }
    public final String format(android.icu.math.BigDecimal p0) {
        return format(p0, new StringBuffer(), new java.text.FieldPosition(0)).toString();
    }
    public final String format(android.icu.util.CurrencyAmount p0) {
        throw new droiduin.NotImplemented("android.icu.text.NumberFormat#format(android.icu.util.CurrencyAmount)");
    }
    public abstract StringBuffer format(double p0, StringBuffer p1, java.text.FieldPosition p2);
    public abstract StringBuffer format(long p0, StringBuffer p1, java.text.FieldPosition p2);
    public abstract StringBuffer format(java.math.BigInteger p0, StringBuffer p1, java.text.FieldPosition p2);
    public abstract StringBuffer format(java.math.BigDecimal p0, StringBuffer p1, java.text.FieldPosition p2);
    public abstract StringBuffer format(android.icu.math.BigDecimal p0, StringBuffer p1, java.text.FieldPosition p2);
    public StringBuffer format(android.icu.util.CurrencyAmount p0, StringBuffer p1, java.text.FieldPosition p2) {
        throw new droiduin.NotImplemented("android.icu.text.NumberFormat#format(android.icu.util.CurrencyAmount,java.lang.StringBuffer,java.text.FieldPosition)");
    }
    public static java.util.Locale[] getAvailableLocales() {
        return java.text.NumberFormat.getAvailableLocales();
    }
    public android.icu.text.DisplayContext getContext(android.icu.text.DisplayContext.Type p0) {
        throw new droiduin.NotImplemented("android.icu.text.NumberFormat#getContext(android.icu.text.DisplayContext.Type)");
    }
    public android.icu.util.Currency getCurrency() {
        if (mCurrency != null) {
            return mCurrency;
        }
        java.util.Currency c = mJdk == null ? null : mJdk.getCurrency();
        return c == null ? null : android.icu.util.Currency.fromJavaCurrency(c);
    }
    public static final android.icu.text.NumberFormat getCurrencyInstance() {
        return getInstance(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT), CURRENCYSTYLE);
    }
    public static android.icu.text.NumberFormat getCurrencyInstance(java.util.Locale p0) {
        return getInstance(p0, CURRENCYSTYLE);
    }
    public static android.icu.text.NumberFormat getCurrencyInstance(android.icu.util.ULocale p0) {
        return getInstance(p0.toLocale(), CURRENCYSTYLE);
    }
    public static final android.icu.text.NumberFormat getInstance() {
        return getInstance(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT), NUMBERSTYLE);
    }
    public static android.icu.text.NumberFormat getInstance(java.util.Locale p0) {
        return getInstance(p0, NUMBERSTYLE);
    }
    public static android.icu.text.NumberFormat getInstance(android.icu.util.ULocale p0) {
        return getInstance(p0.toLocale(), NUMBERSTYLE);
    }
    public static final android.icu.text.NumberFormat getInstance(int p0) {
        return getInstance(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT), p0);
    }
    public static android.icu.text.NumberFormat getInstance(java.util.Locale p0, int p1) {
        java.text.NumberFormat jdk = switch (p1) {
            case NUMBERSTYLE -> java.text.NumberFormat.getNumberInstance(p0);
            case INTEGERSTYLE -> java.text.NumberFormat.getIntegerInstance(p0);
            case PERCENTSTYLE -> java.text.NumberFormat.getPercentInstance(p0);
            case SCIENTIFICSTYLE -> new java.text.DecimalFormat("#E0",
                    java.text.DecimalFormatSymbols.getInstance(p0));
            case CURRENCYSTYLE, ISOCURRENCYSTYLE, PLURALCURRENCYSTYLE, ACCOUNTINGCURRENCYSTYLE,
                    CASHCURRENCYSTYLE, STANDARDCURRENCYSTYLE ->
                    java.text.NumberFormat.getCurrencyInstance(p0);
            default -> throw new IllegalArgumentException("choice should be from NUMBERSTYLE to STANDARDCURRENCYSTYLE");
        };
        return new DecimalFormat(jdk, p0);
    }
    public static android.icu.text.NumberFormat getInstance(android.icu.util.ULocale p0, int p1) {
        return getInstance(p0.toLocale(), p1);
    }
    public static final android.icu.text.NumberFormat getIntegerInstance() {
        return getInstance(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT), INTEGERSTYLE);
    }
    public static android.icu.text.NumberFormat getIntegerInstance(java.util.Locale p0) {
        return getInstance(p0, INTEGERSTYLE);
    }
    public static android.icu.text.NumberFormat getIntegerInstance(android.icu.util.ULocale p0) {
        return getInstance(p0.toLocale(), INTEGERSTYLE);
    }
    public int getMaximumFractionDigits() {
        return jdk("getMaximumFractionDigits()").getMaximumFractionDigits();
    }
    public int getMaximumIntegerDigits() {
        return jdk("getMaximumIntegerDigits()").getMaximumIntegerDigits();
    }
    public int getMinimumFractionDigits() {
        return jdk("getMinimumFractionDigits()").getMinimumFractionDigits();
    }
    public int getMinimumIntegerDigits() {
        return jdk("getMinimumIntegerDigits()").getMinimumIntegerDigits();
    }
    public static final android.icu.text.NumberFormat getNumberInstance() {
        return getInstance(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT), NUMBERSTYLE);
    }
    public static android.icu.text.NumberFormat getNumberInstance(java.util.Locale p0) {
        return getInstance(p0, NUMBERSTYLE);
    }
    public static android.icu.text.NumberFormat getNumberInstance(android.icu.util.ULocale p0) {
        return getInstance(p0.toLocale(), NUMBERSTYLE);
    }
    protected static String getPattern(android.icu.util.ULocale p0, int p1) {
        throw new droiduin.NotImplemented("android.icu.text.NumberFormat#getPattern(android.icu.util.ULocale,int)");
    }
    public static final android.icu.text.NumberFormat getPercentInstance() {
        return getInstance(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT), PERCENTSTYLE);
    }
    public static android.icu.text.NumberFormat getPercentInstance(java.util.Locale p0) {
        return getInstance(p0, PERCENTSTYLE);
    }
    public static android.icu.text.NumberFormat getPercentInstance(android.icu.util.ULocale p0) {
        return getInstance(p0.toLocale(), PERCENTSTYLE);
    }
    public int getRoundingMode() {
        return jdk("getRoundingMode()").getRoundingMode().ordinal();
    }
    public static final android.icu.text.NumberFormat getScientificInstance() {
        return getInstance(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT), SCIENTIFICSTYLE);
    }
    public static android.icu.text.NumberFormat getScientificInstance(java.util.Locale p0) {
        return getInstance(p0, SCIENTIFICSTYLE);
    }
    public static android.icu.text.NumberFormat getScientificInstance(android.icu.util.ULocale p0) {
        return getInstance(p0.toLocale(), SCIENTIFICSTYLE);
    }
    public boolean isGroupingUsed() {
        return jdk("isGroupingUsed()").isGroupingUsed();
    }
    public boolean isParseIntegerOnly() {
        return jdk("isParseIntegerOnly()").isParseIntegerOnly();
    }
    public boolean isParseStrict() {
        throw new droiduin.NotImplemented("android.icu.text.NumberFormat#isParseStrict()");
    }
    public abstract Number parse(String p0, java.text.ParsePosition p1);
    public Number parse(String p0) throws java.text.ParseException {
        java.text.ParsePosition pos = new java.text.ParsePosition(0);
        Number result = parse(p0, pos);
        if (pos.getIndex() == 0) {
            throw new java.text.ParseException("Unparseable number: \"" + p0 + '"',
                    pos.getErrorIndex());
        }
        return result;
    }
    public android.icu.util.CurrencyAmount parseCurrency(CharSequence p0, java.text.ParsePosition p1) {
        throw new droiduin.NotImplemented("android.icu.text.NumberFormat#parseCurrency(java.lang.CharSequence,java.text.ParsePosition)");
    }
    public final Object parseObject(String p0, java.text.ParsePosition p1) {
        return parse(p0, p1);
    }
    public void setContext(android.icu.text.DisplayContext p0) {
        throw new droiduin.NotImplemented("android.icu.text.NumberFormat#setContext(android.icu.text.DisplayContext)");
    }
    public void setCurrency(android.icu.util.Currency p0) {
        mCurrency = p0;
        if (mJdk != null && p0 != null) {
            try {
                mJdk.setCurrency(p0.toJavaCurrency());
            } catch (IllegalArgumentException e) {
                // A code the JDK does not know: formats keep the previous currency's symbol.
            }
        }
    }
    public void setGroupingUsed(boolean p0) {
        jdk("setGroupingUsed(boolean)").setGroupingUsed(p0);
    }
    public void setMaximumFractionDigits(int p0) {
        jdk("setMaximumFractionDigits(int)").setMaximumFractionDigits(p0);
    }
    public void setMaximumIntegerDigits(int p0) {
        jdk("setMaximumIntegerDigits(int)").setMaximumIntegerDigits(p0);
    }
    public void setMinimumFractionDigits(int p0) {
        jdk("setMinimumFractionDigits(int)").setMinimumFractionDigits(p0);
    }
    public void setMinimumIntegerDigits(int p0) {
        jdk("setMinimumIntegerDigits(int)").setMinimumIntegerDigits(p0);
    }
    public void setParseIntegerOnly(boolean p0) {
        jdk("setParseIntegerOnly(boolean)").setParseIntegerOnly(p0);
    }
    public void setParseStrict(boolean p0) {
        throw new droiduin.NotImplemented("android.icu.text.NumberFormat#setParseStrict(boolean)");
    }
    public void setRoundingMode(int p0) {
        // ICU's BigDecimal.ROUND_* constants are java.math.RoundingMode's ordinals.
        jdk("setRoundingMode(int)").setRoundingMode(java.math.RoundingMode.values()[p0]);
    }
    public static class Field extends java.text.Format.Field {
        public static final android.icu.text.NumberFormat.Field APPROXIMATELY_SIGN = null;
        public static final android.icu.text.NumberFormat.Field COMPACT = null;
        public static final android.icu.text.NumberFormat.Field CURRENCY = null;
        public static final android.icu.text.NumberFormat.Field DECIMAL_SEPARATOR = null;
        public static final android.icu.text.NumberFormat.Field EXPONENT = null;
        public static final android.icu.text.NumberFormat.Field EXPONENT_SIGN = null;
        public static final android.icu.text.NumberFormat.Field EXPONENT_SYMBOL = null;
        public static final android.icu.text.NumberFormat.Field FRACTION = null;
        public static final android.icu.text.NumberFormat.Field GROUPING_SEPARATOR = null;
        public static final android.icu.text.NumberFormat.Field INTEGER = null;
        public static final android.icu.text.NumberFormat.Field MEASURE_UNIT = null;
        public static final android.icu.text.NumberFormat.Field PERCENT = null;
        public static final android.icu.text.NumberFormat.Field PERMILLE = null;
        public static final android.icu.text.NumberFormat.Field SIGN = null;
        protected Field(String p0) {
            super(droiduin.NotImplemented.<String>fail("android.icu.text.NumberFormat.Field#<init>(java.lang.String)"));
            throw new droiduin.NotImplemented("android.icu.text.NumberFormat.Field#<init>(java.lang.String)");
        }
    }

    /** The JDK format behind this one, or null for formats it did not create. */
    java.text.NumberFormat mJdk;

    /** The currency set with {@link #setCurrency}, or null for the locale's. */
    private android.icu.util.Currency mCurrency;

    /** {@link #mJdk}, which {@code member} needs. */
    final java.text.NumberFormat jdk(String member) {
        if (mJdk == null) {
            throw new droiduin.NotImplemented("android.icu.text.NumberFormat#" + member);
        }
        return mJdk;
    }

    @Override
    public Object clone() {
        NumberFormat other = (NumberFormat) super.clone();
        if (mJdk != null) {
            other.mJdk = (java.text.NumberFormat) mJdk.clone();
        }
        return other;
    }
}
