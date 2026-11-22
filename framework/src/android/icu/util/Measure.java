package android.icu.util;

/** A number with a unit. */
public class Measure {
    private final Number mNumber;
    private final MeasureUnit mUnit;

    public Measure(Number number, android.icu.util.MeasureUnit unit) {
        if (number == null || unit == null) {
            throw new NullPointerException("Number and MeasureUnit must not be null");
        }
        mNumber = number;
        mUnit = unit;
    }

    public Number getNumber() {
        return mNumber;
    }

    public android.icu.util.MeasureUnit getUnit() {
        return mUnit;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Measure m && mUnit.equals(m.mUnit)
                && mNumber.doubleValue() == m.mNumber.doubleValue();
    }

    @Override
    public int hashCode() {
        return 31 * Double.hashCode(mNumber.doubleValue()) + mUnit.hashCode();
    }

    @Override
    public String toString() {
        return mNumber + " " + mUnit;
    }
}
