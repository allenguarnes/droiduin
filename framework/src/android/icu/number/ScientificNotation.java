package android.icu.number;

/** Scientific or engineering notation; exponent options are not implemented. */
public class ScientificNotation extends android.icu.number.Notation {
    /** The exponent is a multiple of this (1 scientific, 3 engineering). */
    final int mEngineeringInterval;

    ScientificNotation() {
        this(1);
    }

    ScientificNotation(int engineeringInterval) {
        mEngineeringInterval = engineeringInterval;
    }

    public android.icu.number.ScientificNotation withExponentSignDisplay(android.icu.number.NumberFormatter.SignDisplay p0) {
        throw new droiduin.NotImplemented("android.icu.number.ScientificNotation#withExponentSignDisplay(android.icu.number.NumberFormatter.SignDisplay)");
    }

    public android.icu.number.ScientificNotation withMinExponentDigits(int p0) {
        throw new droiduin.NotImplemented("android.icu.number.ScientificNotation#withMinExponentDigits(int)");
    }
}
