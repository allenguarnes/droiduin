package android.icu.text;

/**
 * ICU number symbols over {@link java.text.DecimalFormatSymbols} (the JDK's CLDR data):
 * separators, signs, digits and currency symbols, plus the ICU-only ones (plus sign, pad escape,
 * significant digit, exponent multiplication sign, currency spacing) from CLDR. Multi-char
 * symbol strings are kept for their getters; {@link DecimalFormat} formats with the JDK's
 * single chars. Currency objects and numbering systems are not implemented.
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
            other.mCurrencySpacing = mCurrencySpacing.clone();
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
        java.util.Locale[] locales = getAvailableLocales();
        android.icu.util.ULocale[] out = new android.icu.util.ULocale[locales.length];
        for (int i = 0; i < locales.length; i++) {
            out[i] = android.icu.util.ULocale.forLocale(locales[i]);
        }
        return out;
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
        return mDecimalString != null ? mDecimalString : String.valueOf(mJdk.getDecimalSeparator());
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
        return mExponentMultiplicationSign;
    }
    public String getExponentSeparator() {
        return mJdk.getExponentSeparator();
    }
    public char getGroupingSeparator() {
        return mJdk.getGroupingSeparator();
    }
    public String getGroupingSeparatorString() {
        return mGroupingString != null ? mGroupingString : String.valueOf(mJdk.getGroupingSeparator());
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
        return mMinusString != null ? mMinusString : String.valueOf(mJdk.getMinusSign());
    }
    public char getMonetaryDecimalSeparator() {
        return mJdk.getMonetaryDecimalSeparator();
    }
    public String getMonetaryDecimalSeparatorString() {
        return mMonetaryDecimalString != null ? mMonetaryDecimalString
                : String.valueOf(mJdk.getMonetaryDecimalSeparator());
    }
    public char getMonetaryGroupingSeparator() {
        return mJdk.getMonetaryGroupingSeparator();
    }
    public String getMonetaryGroupingSeparatorString() {
        return mMonetaryGroupingString != null ? mMonetaryGroupingString
                : String.valueOf(mJdk.getMonetaryGroupingSeparator());
    }
    public String getNaN() {
        return mJdk.getNaN();
    }
    public char getPadEscape() {
        return mPadEscape;
    }
    public String getPatternForCurrencySpacing(int p0, boolean p1) {
        if (p0 < CURRENCY_SPC_CURRENCY_MATCH || p0 > CURRENCY_SPC_INSERT) {
            throw new IllegalArgumentException("unknown currency spacing: " + p0);
        }
        return mCurrencySpacing[(p1 ? 0 : 3) + p0];
    }
    public char getPatternSeparator() {
        return mJdk.getPatternSeparator();
    }
    public char getPerMill() {
        return mJdk.getPerMill();
    }
    public String getPerMillString() {
        return mPerMillString != null ? mPerMillString : String.valueOf(mJdk.getPerMill());
    }
    public char getPercent() {
        return mJdk.getPercent();
    }
    public String getPercentString() {
        return mPercentString != null ? mPercentString : String.valueOf(mJdk.getPercent());
    }
    public char getPlusSign() {
        return mPlusSign;
    }
    public String getPlusSignString() {
        return mPlusString;
    }
    public char getSignificantDigit() {
        return mSignificantDigit;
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
        mDecimalString = null;
    }
    public void setDecimalSeparatorString(String p0) {
        if (p0 == null) throw new NullPointerException("The input decimal separator is null");
        mJdk.setDecimalSeparator(p0.length() == 1 ? p0.charAt(0) : '.');
        mDecimalString = p0;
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
        mExponentMultiplicationSign = p0;
    }
    public void setExponentSeparator(String p0) {
        mJdk.setExponentSeparator(p0);
    }
    public void setGroupingSeparator(char p0) {
        mJdk.setGroupingSeparator(p0);
        mGroupingString = null;
    }
    public void setGroupingSeparatorString(String p0) {
        if (p0 == null) throw new NullPointerException("The input grouping separator is null");
        mJdk.setGroupingSeparator(p0.length() == 1 ? p0.charAt(0) : ',');
        mGroupingString = p0;
    }
    public void setInfinity(String p0) {
        mJdk.setInfinity(p0);
    }
    public void setInternationalCurrencySymbol(String p0) {
        mJdk.setInternationalCurrencySymbol(p0);
    }
    public void setMinusSign(char p0) {
        mJdk.setMinusSign(p0);
        mMinusString = null;
    }
    public void setMinusSignString(String p0) {
        if (p0 == null) throw new NullPointerException("The input minus sign is null");
        mJdk.setMinusSign(p0.length() == 1 ? p0.charAt(0) : '-');
        mMinusString = p0;
    }
    public void setMonetaryDecimalSeparator(char p0) {
        mJdk.setMonetaryDecimalSeparator(p0);
        mMonetaryDecimalString = null;
    }
    public void setMonetaryDecimalSeparatorString(String p0) {
        if (p0 == null) throw new NullPointerException("The input monetary decimal separator is null");
        mJdk.setMonetaryDecimalSeparator(p0.length() == 1 ? p0.charAt(0) : '.');
        mMonetaryDecimalString = p0;
    }
    public void setMonetaryGroupingSeparator(char p0) {
        mJdk.setMonetaryGroupingSeparator(p0);
        mMonetaryGroupingString = null;
    }
    public void setMonetaryGroupingSeparatorString(String p0) {
        if (p0 == null) throw new NullPointerException("The input monetary grouping separator is null");
        mJdk.setMonetaryGroupingSeparator(p0.length() == 1 ? p0.charAt(0) : ',');
        mMonetaryGroupingString = p0;
    }
    public void setNaN(String p0) {
        mJdk.setNaN(p0);
    }
    public void setPadEscape(char p0) {
        mPadEscape = p0;
    }
    public void setPatternForCurrencySpacing(int p0, boolean p1, String p2) {
        if (p0 < CURRENCY_SPC_CURRENCY_MATCH || p0 > CURRENCY_SPC_INSERT) {
            throw new IllegalArgumentException("unknown currency spacing: " + p0);
        }
        mCurrencySpacing[(p1 ? 0 : 3) + p0] = p2;
    }
    public void setPatternSeparator(char p0) {
        mJdk.setPatternSeparator(p0);
    }
    public void setPerMill(char p0) {
        mJdk.setPerMill(p0);
        mPerMillString = null;
    }
    public void setPerMillString(String p0) {
        if (p0 == null) throw new NullPointerException("The input permille string is null");
        mJdk.setPerMill(p0.length() == 1 ? p0.charAt(0) : '\u2030');
        mPerMillString = p0;
    }
    public void setPercent(char p0) {
        mJdk.setPercent(p0);
        mPercentString = null;
    }
    public void setPercentString(String p0) {
        if (p0 == null) throw new NullPointerException("The input percent sign is null");
        mJdk.setPercent(p0.length() == 1 ? p0.charAt(0) : '%');
        mPercentString = p0;
    }
    public void setPlusSign(char p0) {
        mPlusSign = p0;
        mPlusString = String.valueOf(p0);
    }
    public void setPlusSignString(String p0) {
        if (p0 == null) throw new NullPointerException("The input plus sign is null");
        mPlusSign = p0.length() == 1 ? p0.charAt(0) : '+';
        mPlusString = p0;
    }
    public void setSignificantDigit(char p0) {
        mSignificantDigit = p0;
    }
    public void setZeroDigit(char p0) {
        mJdk.setZeroDigit(p0);
    }

    private java.text.DecimalFormatSymbols mJdk;
    private final java.util.Locale mLocale;
    // ICU-only symbols (CLDR values; the JDK has none of them), and string forms of the JDK's
    // char symbols when set to something longer than one char (null: the char's own string).
    private char mPadEscape = '*';
    private char mSignificantDigit = '@';
    private char mPlusSign = '+';
    private String mPlusString;
    private String mExponentMultiplicationSign;
    private String[] mCurrencySpacing = {
        "[[:^S:]&[:^Z:]]", "[:digit:]", "\u00a0", "[[:^S:]&[:^Z:]]", "[:digit:]", "\u00a0",
    };
    private String mDecimalString, mGroupingString, mMinusString, mMonetaryDecimalString,
            mMonetaryGroupingString, mPerMillString, mPercentString;

    DecimalFormatSymbols(java.text.DecimalFormatSymbols jdk, java.util.Locale locale) {
        mJdk = (java.text.DecimalFormatSymbols) jdk.clone();
        mLocale = locale;
        String lang = locale.getLanguage();
        mPlusString = switch (lang) {
            case "ar", "fa", "he", "iw", "ur" -> "\u200e+";
            case "ks", "lrc", "mzn", "ps" -> "\u200e+\u200e";
            case "ckb" -> "\u200f+";
            case "sd" -> "\u061c+";
            default -> "+";
        };
        mExponentMultiplicationSign = switch (lang) {
            case "de", "dsb", "hsb", "se" -> "\u00b7";
            case "brx" -> "x";
            default -> "\u00d7";
        };
    }

    /** A copy of the JDK symbols, for {@link DecimalFormat}. */
    java.text.DecimalFormatSymbols jdk() {
        return (java.text.DecimalFormatSymbols) mJdk.clone();
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof DecimalFormatSymbols other && mJdk.equals(other.mJdk)
                && mPlusString.equals(other.mPlusString) && mPadEscape == other.mPadEscape
                && mSignificantDigit == other.mSignificantDigit
                && mExponentMultiplicationSign.equals(other.mExponentMultiplicationSign)
                && java.util.Arrays.equals(mCurrencySpacing, other.mCurrencySpacing)
                && getDecimalSeparatorString().equals(other.getDecimalSeparatorString())
                && getGroupingSeparatorString().equals(other.getGroupingSeparatorString())
                && getMinusSignString().equals(other.getMinusSignString());
    }

    @Override
    public int hashCode() {
        return mJdk.hashCode();
    }
}
