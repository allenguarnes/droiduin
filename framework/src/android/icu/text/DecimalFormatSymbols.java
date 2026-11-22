package android.icu.text;

/**
 * ICU number symbols over {@link java.text.DecimalFormatSymbols} (the JDK's CLDR data):
 * separators, signs, digits and currency symbols. Currency objects and currency spacing are
 * not implemented.
 */
public class DecimalFormatSymbols implements java.lang.Cloneable, java.io.Serializable {
    public static final int CURRENCY_SPC_CURRENCY_MATCH = 0;
    public static final int CURRENCY_SPC_INSERT = 2;
    public static final int CURRENCY_SPC_SURROUNDING_MATCH = 1;
    public DecimalFormatSymbols() {
        this(java.util.Locale.getDefault(java.util.Locale.Category.FORMAT));
    }
    public DecimalFormatSymbols(java.util.Locale p0) {
        this(java.text.DecimalFormatSymbols.getInstance(p0), p0);
    }
    public DecimalFormatSymbols(android.icu.util.ULocale p0) {
        this(p0.toLocale());
    }
    public Object clone() {
        try {
            DecimalFormatSymbols other = (DecimalFormatSymbols) super.clone();
            other.mJdk = (java.text.DecimalFormatSymbols) mJdk.clone();
            return other;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
    public static android.icu.text.DecimalFormatSymbols forNumberingSystem(java.util.Locale p0, android.icu.text.NumberingSystem p1) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#forNumberingSystem(java.util.Locale,android.icu.text.NumberingSystem)");
    }
    public static android.icu.text.DecimalFormatSymbols forNumberingSystem(android.icu.util.ULocale p0, android.icu.text.NumberingSystem p1) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#forNumberingSystem(android.icu.util.ULocale,android.icu.text.NumberingSystem)");
    }
    public static java.util.Locale[] getAvailableLocales() {
        return java.text.DecimalFormatSymbols.getAvailableLocales();
    }
    public static android.icu.util.ULocale[] getAvailableULocales() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#getAvailableULocales()");
    }
    public android.icu.util.Currency getCurrency() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#getCurrency()");
    }
    public String getCurrencySymbol() {
        return mJdk.getCurrencySymbol();
    }
    public char getDecimalSeparator() {
        return mJdk.getDecimalSeparator();
    }
    public String getDecimalSeparatorString() {
        return String.valueOf(mJdk.getDecimalSeparator());
    }
    public char getDigit() {
        return mJdk.getDigit();
    }
    public String[] getDigitStrings() {
        final char zero = mJdk.getZeroDigit();
        String[] digits = new String[10];
        for (int i = 0; i < 10; i++) {
            digits[i] = String.valueOf((char) (zero + i));
        }
        return digits;
    }
    public char[] getDigits() {
        final char zero = mJdk.getZeroDigit();
        char[] digits = new char[10];
        for (int i = 0; i < 10; i++) {
            digits[i] = (char) (zero + i);
        }
        return digits;
    }
    public String getExponentMultiplicationSign() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#getExponentMultiplicationSign()");
    }
    public String getExponentSeparator() {
        return mJdk.getExponentSeparator();
    }
    public char getGroupingSeparator() {
        return mJdk.getGroupingSeparator();
    }
    public String getGroupingSeparatorString() {
        return String.valueOf(mJdk.getGroupingSeparator());
    }
    public String getInfinity() {
        return mJdk.getInfinity();
    }
    public static android.icu.text.DecimalFormatSymbols getInstance() {
        return new DecimalFormatSymbols();
    }
    public static android.icu.text.DecimalFormatSymbols getInstance(java.util.Locale p0) {
        return new DecimalFormatSymbols(p0);
    }
    public static android.icu.text.DecimalFormatSymbols getInstance(android.icu.util.ULocale p0) {
        return new DecimalFormatSymbols(p0);
    }
    public String getInternationalCurrencySymbol() {
        return mJdk.getInternationalCurrencySymbol();
    }
    public java.util.Locale getLocale() {
        return mLocale;
    }
    public char getMinusSign() {
        return mJdk.getMinusSign();
    }
    public String getMinusSignString() {
        return String.valueOf(mJdk.getMinusSign());
    }
    public char getMonetaryDecimalSeparator() {
        return mJdk.getMonetaryDecimalSeparator();
    }
    public String getMonetaryDecimalSeparatorString() {
        return String.valueOf(mJdk.getMonetaryDecimalSeparator());
    }
    public char getMonetaryGroupingSeparator() {
        return mJdk.getMonetaryGroupingSeparator();
    }
    public String getMonetaryGroupingSeparatorString() {
        return String.valueOf(mJdk.getMonetaryGroupingSeparator());
    }
    public String getNaN() {
        return mJdk.getNaN();
    }
    public char getPadEscape() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#getPadEscape()");
    }
    public String getPatternForCurrencySpacing(int p0, boolean p1) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#getPatternForCurrencySpacing(int,boolean)");
    }
    public char getPatternSeparator() {
        return mJdk.getPatternSeparator();
    }
    public char getPerMill() {
        return mJdk.getPerMill();
    }
    public String getPerMillString() {
        return String.valueOf(mJdk.getPerMill());
    }
    public char getPercent() {
        return mJdk.getPercent();
    }
    public String getPercentString() {
        return String.valueOf(mJdk.getPercent());
    }
    public char getPlusSign() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#getPlusSign()");
    }
    public String getPlusSignString() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#getPlusSignString()");
    }
    public char getSignificantDigit() {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#getSignificantDigit()");
    }
    public android.icu.util.ULocale getULocale() {
        return android.icu.util.ULocale.forLocale(mLocale);
    }
    public char getZeroDigit() {
        return mJdk.getZeroDigit();
    }
    public void setCurrency(android.icu.util.Currency p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setCurrency(android.icu.util.Currency)");
    }
    public void setCurrencySymbol(String p0) {
        mJdk.setCurrencySymbol(p0);
    }
    public void setDecimalSeparator(char p0) {
        mJdk.setDecimalSeparator(p0);
    }
    public void setDecimalSeparatorString(String p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setDecimalSeparatorString(java.lang.String)");
    }
    public void setDigit(char p0) {
        mJdk.setDigit(p0);
    }
    public void setDigitStrings(String[] p0) {
        if (p0 == null || p0.length != 10) {
            throw new IllegalArgumentException("Number of digit strings is not 10");
        }
        if (p0[0].length() != 1) {
            throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setDigitStrings(String[]) with multi-char digits");
        }
        mJdk.setZeroDigit(p0[0].charAt(0));
    }
    public void setExponentMultiplicationSign(String p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setExponentMultiplicationSign(java.lang.String)");
    }
    public void setExponentSeparator(String p0) {
        mJdk.setExponentSeparator(p0);
    }
    public void setGroupingSeparator(char p0) {
        mJdk.setGroupingSeparator(p0);
    }
    public void setGroupingSeparatorString(String p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setGroupingSeparatorString(java.lang.String)");
    }
    public void setInfinity(String p0) {
        mJdk.setInfinity(p0);
    }
    public void setInternationalCurrencySymbol(String p0) {
        mJdk.setInternationalCurrencySymbol(p0);
    }
    public void setMinusSign(char p0) {
        mJdk.setMinusSign(p0);
    }
    public void setMinusSignString(String p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setMinusSignString(java.lang.String)");
    }
    public void setMonetaryDecimalSeparator(char p0) {
        mJdk.setMonetaryDecimalSeparator(p0);
    }
    public void setMonetaryDecimalSeparatorString(String p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setMonetaryDecimalSeparatorString(java.lang.String)");
    }
    public void setMonetaryGroupingSeparator(char p0) {
        mJdk.setMonetaryGroupingSeparator(p0);
    }
    public void setMonetaryGroupingSeparatorString(String p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setMonetaryGroupingSeparatorString(java.lang.String)");
    }
    public void setNaN(String p0) {
        mJdk.setNaN(p0);
    }
    public void setPadEscape(char p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setPadEscape(char)");
    }
    public void setPatternForCurrencySpacing(int p0, boolean p1, String p2) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setPatternForCurrencySpacing(int,boolean,java.lang.String)");
    }
    public void setPatternSeparator(char p0) {
        mJdk.setPatternSeparator(p0);
    }
    public void setPerMill(char p0) {
        mJdk.setPerMill(p0);
    }
    public void setPerMillString(String p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setPerMillString(java.lang.String)");
    }
    public void setPercent(char p0) {
        mJdk.setPercent(p0);
    }
    public void setPercentString(String p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setPercentString(java.lang.String)");
    }
    public void setPlusSign(char p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setPlusSign(char)");
    }
    public void setPlusSignString(String p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setPlusSignString(java.lang.String)");
    }
    public void setSignificantDigit(char p0) {
        throw new droiduin.NotImplemented("android.icu.text.DecimalFormatSymbols#setSignificantDigit(char)");
    }
    public void setZeroDigit(char p0) {
        mJdk.setZeroDigit(p0);
    }

    private java.text.DecimalFormatSymbols mJdk;
    private final java.util.Locale mLocale;

    DecimalFormatSymbols(java.text.DecimalFormatSymbols jdk, java.util.Locale locale) {
        mJdk = (java.text.DecimalFormatSymbols) jdk.clone();
        mLocale = locale;
    }

    /** A copy of the JDK symbols, for {@link DecimalFormat}. */
    java.text.DecimalFormatSymbols jdk() {
        return (java.text.DecimalFormatSymbols) mJdk.clone();
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof DecimalFormatSymbols other && mJdk.equals(other.mJdk);
    }

    @Override
    public int hashCode() {
        return mJdk.hashCode();
    }
}
