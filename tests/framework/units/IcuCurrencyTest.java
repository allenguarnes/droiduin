import android.icu.text.NumberFormat;
import android.icu.util.Currency;
import android.icu.util.ULocale;

import java.util.Locale;

/** ICU currencies over java.util.Currency, and the currency of ICU number formats. */
public class IcuCurrencyTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    public static void main(String[] args) {
        Currency eur = Currency.getInstance("eur");
        check(eur.getCurrencyCode().equals("EUR") && eur.getDefaultFractionDigits() == 2
                && eur.getNumericCode() == 978 && eur.getSymbol(Locale.FRANCE).equals("€")
                && eur.getDisplayName(Locale.US).equals("Euro") && eur.equals(Currency.getInstance("EUR"))
                && eur.getType().equals("currency") && eur.toString().equals("EUR"), "eur");
        check(Currency.getInstance(Locale.JAPAN).getDefaultFractionDigits() == 0
                && Currency.getInstance(new ULocale("de_CH")).getCurrencyCode().equals("CHF")
                && Currency.getInstance(Locale.ENGLISH) == null, "by locale");
        Currency unknown = Currency.getInstance("XYZ");
        check(unknown.getSymbol(Locale.US).equals("XYZ") && unknown.getDefaultFractionDigits() == 2,
                "unknown code");
        String bad;
        try {
            Currency.getInstance("EURO");
            bad = "none";
        } catch (IllegalArgumentException e) {
            bad = "IllegalArgument";
        }
        check(bad.equals("IllegalArgument"), "bad code");
        check(eur.getName(Locale.US, Currency.LONG_NAME, null).equals("Euro")
                && Currency.fromJavaCurrency(java.util.Currency.getInstance("USD"))
                        .toJavaCurrency().getCurrencyCode().equals("USD"), "names");

        NumberFormat f = NumberFormat.getCurrencyInstance(Locale.US);
        check(f.getCurrency().getCurrencyCode().equals("USD"), "locale currency");
        f.setCurrency(eur);
        String s = f.format(1.5);
        check(f.getCurrency() == eur && s.equals("€1.50"), "set currency " + s);
        System.out.println("ok IcuCurrencyTest");
    }
}
