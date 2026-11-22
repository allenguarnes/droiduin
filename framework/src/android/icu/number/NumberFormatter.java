package android.icu.number;

/**
 * Entry point of ICU's fluent number formatting, over {@link java.text.DecimalFormat} (see
 * {@link LocalizedNumberFormatter} for what is implemented).
 */
public final class NumberFormatter {
    NumberFormatter() {
    }

    public static android.icu.number.UnlocalizedNumberFormatter with() {
        return new UnlocalizedNumberFormatter(new NumberFormatterSettings.Macros());
    }

    public static android.icu.number.LocalizedNumberFormatter withLocale(java.util.Locale locale) {
        return with().locale(locale);
    }

    public static android.icu.number.LocalizedNumberFormatter withLocale(android.icu.util.ULocale locale) {
        return with().locale(locale);
    }

    public enum DecimalSeparatorDisplay {
        ALWAYS, AUTO;
    }

    public enum GroupingStrategy {
        AUTO, MIN2, OFF, ON_ALIGNED, THOUSANDS;
    }

    public enum RoundingPriority {
        RELAXED, STRICT;
    }

    public enum SignDisplay {
        ACCOUNTING, ACCOUNTING_ALWAYS, ACCOUNTING_EXCEPT_ZERO, ACCOUNTING_NEGATIVE, ALWAYS, AUTO, EXCEPT_ZERO, NEGATIVE, NEVER;
    }

    public enum TrailingZeroDisplay {
        AUTO, HIDE_IF_WHOLE;
    }

    public enum UnitWidth {
        FORMAL, FULL_NAME, HIDDEN, ISO_CODE, NARROW, SHORT, VARIANT;
    }
}
