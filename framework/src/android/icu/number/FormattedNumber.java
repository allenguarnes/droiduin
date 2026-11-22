package android.icu.number;

/** A formatted number: its text, the rounded value and the unit it was output in. */
public class FormattedNumber implements android.icu.text.FormattedValue {
    private final String mText;
    private final java.math.BigDecimal mValue;
    private final android.icu.util.MeasureUnit mOutputUnit;

    FormattedNumber() {
        this("", java.math.BigDecimal.ZERO, null);
    }

    FormattedNumber(String text, java.math.BigDecimal value, android.icu.util.MeasureUnit outputUnit) {
        mText = text;
        mValue = value;
        mOutputUnit = outputUnit;
    }

    public <A extends java.lang.Appendable> A appendTo(A appendable) {
        try {
            appendable.append(mText);
        } catch (java.io.IOException e) {
            throw new android.icu.util.ICUUncheckedIOException(e);
        }
        return appendable;
    }

    public char charAt(int index) {
        return mText.charAt(index);
    }

    public android.icu.text.DisplayOptions.NounClass getNounClass() {
        throw new droiduin.NotImplemented("android.icu.number.FormattedNumber#getNounClass()");
    }

    /** The unit after usage preferences ({@code usage("temperature")}), or null without one. */
    public android.icu.util.MeasureUnit getOutputUnit() {
        return mOutputUnit;
    }

    public int length() {
        return mText.length();
    }

    public boolean nextPosition(android.icu.text.ConstrainedFieldPosition p0) {
        throw new droiduin.NotImplemented("android.icu.number.FormattedNumber#nextPosition(android.icu.text.ConstrainedFieldPosition)");
    }

    public CharSequence subSequence(int start, int end) {
        return mText.subSequence(start, end);
    }

    public java.math.BigDecimal toBigDecimal() {
        return mValue;
    }

    public java.text.AttributedCharacterIterator toCharacterIterator() {
        return new java.text.AttributedString(mText).getIterator();
    }

    public String toString() {
        return mText;
    }
}
