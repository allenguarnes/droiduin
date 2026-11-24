package android.icu.util;

/**
 * ICU currency over {@link java.util.Currency}: an ISO 4217 code (any three ASCII letters, as
 * ICU accepts), with digits, symbols and names from the JDK's CLDR data. Codes the JDK does not
 * know keep 2 fraction digits and their code as symbol and name. Historic availability, cash
 * rounding and the narrow/formal/variant symbol names stay {@link droiduin.NotImplemented}.
 */
public class Currency extends android.icu.util.MeasureUnit {
    public static final int FORMAL_SYMBOL_NAME = 4;
    public static final int LONG_NAME = 1;
    public static final int NARROW_SYMBOL_NAME = 3;
    public static final int PLURAL_LONG_NAME = 2;
    public static final int SYMBOL_NAME = 0;
    public static final int VARIANT_SYMBOL_NAME = 5;

    private final String mCode;

    protected Currency(String p0) {
        super("currency", p0);
        mCode = p0;
    }

    /** The JDK currency for this code, or null when the JDK does not know it. */
    private java.util.Currency jdk() {
        try {
            return java.util.Currency.getInstance(mCode);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static android.icu.util.Currency fromJavaCurrency(java.util.Currency p0) {
        return getInstance(p0.getCurrencyCode());
    }
    public static java.util.Set<android.icu.util.Currency> getAvailableCurrencies() {
        java.util.Set<Currency> all = new java.util.HashSet<>();
        for (java.util.Currency c : java.util.Currency.getAvailableCurrencies()) {
            all.add(new Currency(c.getCurrencyCode()));
        }
        return all;
    }
    public static String[] getAvailableCurrencyCodes(android.icu.util.ULocale p0, java.util.Date p1) {
        throw new droiduin.NotImplemented("android.icu.util.Currency#getAvailableCurrencyCodes(android.icu.util.ULocale,java.util.Date)");
    }
    public static String[] getAvailableCurrencyCodes(java.util.Locale p0, java.util.Date p1) {
        throw new droiduin.NotImplemented("android.icu.util.Currency#getAvailableCurrencyCodes(java.util.Locale,java.util.Date)");
    }
    public static java.util.Locale[] getAvailableLocales() {
        return java.util.Locale.getAvailableLocales();
    }
    public static android.icu.util.ULocale[] getAvailableULocales() {
        java.util.Locale[] locales = getAvailableLocales();
        ULocale[] out = new ULocale[locales.length];
        for (int i = 0; i < locales.length; i++) {
            out[i] = ULocale.forLocale(locales[i]);
        }
        return out;
    }
    public String getCurrencyCode() {
        return mCode;
    }
    public int getDefaultFractionDigits() {
        java.util.Currency c = jdk();
        return c == null || c.getDefaultFractionDigits() < 0 ? 2 : c.getDefaultFractionDigits();
    }
    public int getDefaultFractionDigits(android.icu.util.Currency.CurrencyUsage p0) {
        if (p0 == CurrencyUsage.CASH) {
            throw new droiduin.NotImplemented("android.icu.util.Currency#getDefaultFractionDigits(android.icu.util.Currency.CurrencyUsage)");
        }
        return getDefaultFractionDigits();
    }
    public String getDisplayName() {
        return getDisplayName(java.util.Locale.getDefault(java.util.Locale.Category.DISPLAY));
    }
    public String getDisplayName(java.util.Locale p0) {
        java.util.Currency c = jdk();
        return c == null ? mCode : c.getDisplayName(p0);
    }
    public static android.icu.util.Currency getInstance(java.util.Locale p0) {
        try {
            java.util.Currency c = java.util.Currency.getInstance(p0);
            return c == null ? null : new Currency(c.getCurrencyCode());
        } catch (IllegalArgumentException e) {
            return null; // no region, or a region without a currency
        }
    }
    public static android.icu.util.Currency getInstance(android.icu.util.ULocale p0) {
        return getInstance(p0.toLocale());
    }
    public static android.icu.util.Currency getInstance(String p0) {
        if (p0 == null) {
            throw new NullPointerException("The input currency code is null.");
        }
        if (!p0.matches("[A-Za-z]{3}")) {
            throw new IllegalArgumentException(
                    "The input currency code is not 3-letter alphabetic code.");
        }
        return new Currency(p0.toUpperCase(java.util.Locale.ENGLISH));
    }
    public static final String[] getKeywordValuesForLocale(String p0, android.icu.util.ULocale p1, boolean p2) {
        throw new droiduin.NotImplemented("android.icu.util.Currency#getKeywordValuesForLocale(java.lang.String,android.icu.util.ULocale,boolean)");
    }
    public String getName(java.util.Locale p0, int p1, boolean[] p2) {
        if (p2 != null) {
            p2[0] = false;
        }
        switch (p1) {
            case SYMBOL_NAME:
                return getSymbol(p0);
            case LONG_NAME:
                return getDisplayName(p0);
            case NARROW_SYMBOL_NAME:
            case FORMAL_SYMBOL_NAME:
            case VARIANT_SYMBOL_NAME:
                throw new droiduin.NotImplemented("android.icu.util.Currency#getName(java.util.Locale,int,boolean[])");
            default:
                throw new IllegalArgumentException("bad name style: " + p1);
        }
    }
    public String getName(android.icu.util.ULocale p0, int p1, boolean[] p2) {
        return getName(p0.toLocale(), p1, p2);
    }
    public String getName(java.util.Locale p0, int p1, String p2, boolean[] p3) {
        if (p1 != PLURAL_LONG_NAME) {
            return getName(p0, p1, p3);
        }
        throw new droiduin.NotImplemented("android.icu.util.Currency#getName(java.util.Locale,int,java.lang.String,boolean[])");
    }
    public String getName(android.icu.util.ULocale p0, int p1, String p2, boolean[] p3) {
        return getName(p0.toLocale(), p1, p2, p3);
    }
    public int getNumericCode() {
        java.util.Currency c = jdk();
        return c == null ? 0 : c.getNumericCode();
    }
    public double getRoundingIncrement() {
        return 0; // CLDR has no standard-usage rounding increments
    }
    public double getRoundingIncrement(android.icu.util.Currency.CurrencyUsage p0) {
        if (p0 == CurrencyUsage.CASH) {
            throw new droiduin.NotImplemented("android.icu.util.Currency#getRoundingIncrement(android.icu.util.Currency.CurrencyUsage)");
        }
        return 0;
    }
    public String getSymbol() {
        return getSymbol(java.util.Locale.getDefault(java.util.Locale.Category.DISPLAY));
    }
    public String getSymbol(java.util.Locale p0) {
        java.util.Currency c = jdk();
        return c == null ? mCode : c.getSymbol(p0);
    }
    public String getSymbol(android.icu.util.ULocale p0) {
        return getSymbol(p0.toLocale());
    }
    public static boolean isAvailable(String p0, java.util.Date p1, java.util.Date p2) {
        throw new droiduin.NotImplemented("android.icu.util.Currency#isAvailable(java.lang.String,java.util.Date,java.util.Date)");
    }
    public java.util.Currency toJavaCurrency() {
        return java.util.Currency.getInstance(mCode);
    }

    @Override
    public String toString() {
        return mCode;
    }

    public enum CurrencyUsage {
        CASH, STANDARD;
    }
}
