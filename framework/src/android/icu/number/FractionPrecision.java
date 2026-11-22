package android.icu.number;

/** Rounding to fraction digits; combining it with significant digits is not implemented. */
public abstract class FractionPrecision extends android.icu.number.Precision {
    FractionPrecision() {
    }

    public android.icu.number.Precision withMaxDigits(int p0) {
        throw new droiduin.NotImplemented("android.icu.number.FractionPrecision#withMaxDigits(int)");
    }

    public android.icu.number.Precision withMinDigits(int p0) {
        throw new droiduin.NotImplemented("android.icu.number.FractionPrecision#withMinDigits(int)");
    }

    public android.icu.number.Precision withSignificantDigits(int p0, int p1, android.icu.number.NumberFormatter.RoundingPriority p2) {
        throw new droiduin.NotImplemented("android.icu.number.FractionPrecision#withSignificantDigits(int,int,android.icu.number.NumberFormatter.RoundingPriority)");
    }
}
