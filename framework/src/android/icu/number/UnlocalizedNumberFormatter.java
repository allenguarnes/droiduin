package android.icu.number;

/** A number formatter without a locale yet. */
public class UnlocalizedNumberFormatter extends android.icu.number.NumberFormatterSettings<android.icu.number.UnlocalizedNumberFormatter> {
    UnlocalizedNumberFormatter() {
    }

    UnlocalizedNumberFormatter(Macros macros) {
        super(macros);
    }

    @Override
    UnlocalizedNumberFormatter create(Macros macros) {
        return new UnlocalizedNumberFormatter(macros);
    }

    public android.icu.number.LocalizedNumberFormatter locale(java.util.Locale locale) {
        Macros m = mMacros.copy();
        m.locale = locale;
        return new LocalizedNumberFormatter(m);
    }

    public android.icu.number.LocalizedNumberFormatter locale(android.icu.util.ULocale locale) {
        return locale(locale.toLocale());
    }
}
