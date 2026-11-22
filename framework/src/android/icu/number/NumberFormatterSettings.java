package android.icu.number;

/**
 * The fluent settings shared by {@link UnlocalizedNumberFormatter} and
 * {@link LocalizedNumberFormatter}: every setter returns a new formatter with a changed copy
 * of the settings. Decimal separator display, display options, integer width, scale and
 * custom symbols are not implemented.
 */
public abstract class NumberFormatterSettings<T extends android.icu.number.NumberFormatterSettings<?>> {
    /** The settings, never changed once a formatter holds them. */
    final Macros mMacros;

    NumberFormatterSettings() {
        this(new Macros());
    }

    NumberFormatterSettings(Macros macros) {
        mMacros = macros;
    }

    /** A formatter of this kind with {@code macros}. */
    abstract T create(Macros macros);

    public T decimal(android.icu.number.NumberFormatter.DecimalSeparatorDisplay p0) {
        throw new droiduin.NotImplemented("android.icu.number.NumberFormatterSettings#decimal(android.icu.number.NumberFormatter.DecimalSeparatorDisplay)");
    }

    public T displayOptions(android.icu.text.DisplayOptions p0) {
        throw new droiduin.NotImplemented("android.icu.number.NumberFormatterSettings#displayOptions(android.icu.text.DisplayOptions)");
    }

    public T grouping(android.icu.number.NumberFormatter.GroupingStrategy strategy) {
        Macros m = mMacros.copy();
        m.grouping = strategy;
        return create(m);
    }

    public T integerWidth(android.icu.number.IntegerWidth p0) {
        throw new droiduin.NotImplemented("android.icu.number.NumberFormatterSettings#integerWidth(android.icu.number.IntegerWidth)");
    }

    public T notation(android.icu.number.Notation notation) {
        Macros m = mMacros.copy();
        m.notation = notation;
        return create(m);
    }

    public T perUnit(android.icu.util.MeasureUnit perUnit) {
        Macros m = mMacros.copy();
        m.perUnit = perUnit;
        return create(m);
    }

    public T precision(android.icu.number.Precision precision) {
        Macros m = mMacros.copy();
        m.precision = precision;
        return create(m);
    }

    public T roundingMode(java.math.RoundingMode roundingMode) {
        Macros m = mMacros.copy();
        m.roundingMode = roundingMode;
        return create(m);
    }

    public T scale(android.icu.number.Scale p0) {
        throw new droiduin.NotImplemented("android.icu.number.NumberFormatterSettings#scale(android.icu.number.Scale)");
    }

    public T sign(android.icu.number.NumberFormatter.SignDisplay style) {
        Macros m = mMacros.copy();
        m.sign = style;
        return create(m);
    }

    public T symbols(android.icu.text.DecimalFormatSymbols p0) {
        throw new droiduin.NotImplemented("android.icu.number.NumberFormatterSettings#symbols(android.icu.text.DecimalFormatSymbols)");
    }

    public T symbols(android.icu.text.NumberingSystem p0) {
        throw new droiduin.NotImplemented("android.icu.number.NumberFormatterSettings#symbols(android.icu.text.NumberingSystem)");
    }

    public T unit(android.icu.util.MeasureUnit unit) {
        Macros m = mMacros.copy();
        m.unit = unit;
        return create(m);
    }

    public T unitWidth(android.icu.number.NumberFormatter.UnitWidth style) {
        Macros m = mMacros.copy();
        m.unitWidth = style;
        return create(m);
    }

    public T usage(String usage) {
        Macros m = mMacros.copy();
        m.usage = usage;
        return create(m);
    }

    /** The settings of one formatter; null means ICU's default. */
    static final class Macros implements Cloneable {
        java.util.Locale locale;
        android.icu.util.MeasureUnit unit;
        android.icu.util.MeasureUnit perUnit;
        String usage;
        Precision precision;
        java.math.RoundingMode roundingMode;
        NumberFormatter.GroupingStrategy grouping;
        NumberFormatter.SignDisplay sign;
        Notation notation;
        NumberFormatter.UnitWidth unitWidth;

        Macros copy() {
            try {
                return (Macros) clone();
            } catch (CloneNotSupportedException e) {
                throw new AssertionError(e);
            }
        }
    }
}
