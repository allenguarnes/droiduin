import android.icu.text.DecimalFormat;
import android.icu.text.DecimalFormatSymbols;
import android.icu.util.ULocale;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Locale;

/** ULocale.acceptLanguage matching and DecimalFormat significant digits. */
public class IcuLocaleAndDecimalTest {
    static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }

    static void eq(Object want, Object got, String what) {
        check(java.util.Objects.equals(want, got), what + ": want " + want + ", got " + got);
    }

    public static void main(String[] args) {
        ULocale en = new ULocale("en");
        ULocale fr = new ULocale("fr");
        ULocale de = new ULocale("de_DE");
        ULocale[] avail = {en, fr, de};
        boolean[] fb = {true};

        eq(fr, ULocale.acceptLanguage(new ULocale[] {new ULocale("fr")}, avail, fb), "exact");
        check(!fb[0], "exact is no fallback");
        eq(en, ULocale.acceptLanguage(new ULocale[] {ULocale.US}, avail, fb), "en_US -> en");
        check(fb[0], "en_US -> en is a fallback");
        eq(null, ULocale.acceptLanguage(new ULocale[] {ULocale.JAPANESE}, avail, fb), "no match");
        eq(null, ULocale.acceptLanguage(new ULocale[0], avail, fb), "empty desired");
        eq(null, ULocale.acceptLanguage((ULocale[]) null, avail, null), "null desired");
        eq(null, ULocale.acceptLanguage(new ULocale[] {en}, null, fb), "null available");
        // The earlier desired locale wins over a later exact one.
        eq(en, ULocale.acceptLanguage(new ULocale[] {ULocale.UK, fr}, avail, fb), "order");

        eq(de, ULocale.acceptLanguage("fr;q=0.5, de-DE;q=0.9, en;q=0.8", avail, fb), "q order");
        check(!fb[0], "q order exact");
        eq(en, ULocale.acceptLanguage("en-US,en;q=0.9,fr;q=0.8", avail, fb), "header");
        check(fb[0], "header fallback to en");
        eq(fr, ULocale.acceptLanguage("en;q=0, fr;q=0.1", avail, fb), "q=0 dropped");
        eq(fr, ULocale.acceptLanguage("*, fr", avail, fb), "star ignored");
        eq(null, ULocale.acceptLanguage("en;q=2", avail, fb), "bad q");
        eq(null, ULocale.acceptLanguage("en;q=x", avail, fb), "malformed q");
        eq(null, ULocale.acceptLanguage("", avail, fb), "empty header");
        eq(null, ULocale.acceptLanguage((String) null, avail, fb), "null header");
        eq(ULocale.FRANCE, ULocale.acceptLanguage("fr-FR", (boolean[]) null), "available, string");
        eq(ULocale.GERMANY, ULocale.acceptLanguage(new ULocale[] {ULocale.GERMANY}, fb),
                "available, array");
        check(!fb[0], "available exact");

        DecimalFormat f = new DecimalFormat("#,##0.###", new DecimalFormatSymbols(Locale.US));
        check(!f.areSignificantDigitsUsed() && f.getMinimumSignificantDigits() == -1
                && f.getMaximumSignificantDigits() == -1, "unused by default");
        f.setMaximumSignificantDigits(3);
        check(f.areSignificantDigitsUsed() && f.getMinimumSignificantDigits() == 1
                && f.getMaximumSignificantDigits() == 3, "max enables");
        eq("12,300", f.format(12345), "12345");
        eq("1.23", f.format(1.2345), "1.2345");
        eq("0.00123", f.format(0.001234), "0.001234");
        eq("0", f.format(0), "0");
        eq("-9.88", f.format(-9.876), "-9.876");
        eq("12,300", f.format(new BigInteger("12345")), "BigInteger");
        eq("1.23", f.format(new BigDecimal("1.2345")), "BigDecimal");
        eq("1.23", f.format((Object) 1.2345), "Object");
        eq("NaN", f.format(Double.NaN), "NaN");
        eq("1.24", f.format(1.235), "half even");

        f.setMinimumSignificantDigits(3);
        eq("1.20", f.format(1.2), "min 3");
        eq("0.00", f.format(0), "0 min 3");
        f.setMinimumSignificantDigits(5);
        check(f.getMaximumSignificantDigits() == 5, "min raises max");
        f.setMaximumSignificantDigits(2);
        check(f.getMinimumSignificantDigits() == 2, "max lowers min");
        f.setMaximumSignificantDigits(0);
        check(f.getMinimumSignificantDigits() == 1 && f.getMaximumSignificantDigits() == 1,
                "clamped to 1");

        DecimalFormat c = (DecimalFormat) f.clone();
        check(c.getMaximumSignificantDigits() == 1 && c.equals(f), "clone keeps digits");
        f.setSignificantDigitsUsed(false);
        check(!f.areSignificantDigitsUsed() && !c.equals(f), "disabled");
        eq("12,345", f.format(12345), "normal again");
        eq("1.234", f.format(1.2345), "normal fraction");
        f.setSignificantDigitsUsed(true);
        check(f.getMinimumSignificantDigits() == 1 && f.getMaximumSignificantDigits() == 6,
                "used defaults");

        DecimalFormat pct = new DecimalFormat("#,##0%", new DecimalFormatSymbols(Locale.US));
        pct.setMaximumSignificantDigits(2);
        eq("12%", pct.format(0.1234), "percent multiplier");
        System.out.println("ok IcuLocaleAndDecimalTest");
    }
}
