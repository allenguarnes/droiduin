package droiduin.res;

import java.util.Locale;

/**
 * Plural categories of integer quantities for {@code Resources.getQuantityString}, from the
 * CLDR plural rules (CLDR 45, as in Android 15's ICU) of the common languages. Integers only:
 * every rule's fraction operands (v, f, t, e) are 0, which removes most conditions. Languages
 * not listed get CLDR's root rule, {@link #OTHER} for everything.
 */
public final class PluralRules {
    /** Categories, as {@code ResTable_map} plural item names. */
    public static final int OTHER = 0x01000004;
    public static final int ZERO = 0x01000005;
    public static final int ONE = 0x01000006;
    public static final int TWO = 0x01000007;
    public static final int FEW = 0x01000008;
    public static final int MANY = 0x01000009;

    private PluralRules() {
    }

    /** The category name, for messages. */
    public static String name(int category) {
        switch (category) {
            case ZERO: return "zero";
            case ONE: return "one";
            case TWO: return "two";
            case FEW: return "few";
            case MANY: return "many";
            default: return "other";
        }
    }

    /** The category of {@code quantity} in {@code locale}'s language. */
    public static int select(Locale locale, int quantity) {
        final long n = Math.abs((long) quantity);
        final long n10 = n % 10;
        final long n100 = n % 100;
        switch (locale.getLanguage()) {
            // one: n = 1 (or i = 1 and v = 0).
            case "af": case "az": case "bg": case "da": case "de": case "el": case "en":
            case "eo": case "et": case "eu": case "fi": case "fy": case "gl": case "hu":
            case "ka": case "kk": case "ky": case "lb": case "ml": case "mn": case "mr":
            case "nb": case "ne": case "nl": case "nn": case "no": case "or": case "ps":
            case "sq": case "sv": case "sw": case "ta": case "te": case "tk": case "tr":
            case "ug": case "ur": case "uz": case "ast": case "sc":
                return n == 1 ? ONE : OTHER;
            // one: i = 0 or n = 1.
            case "am": case "as": case "bn": case "fa": case "gu": case "hi": case "kn":
            case "zu":
                return n <= 1 ? ONE : OTHER;
            // one: i = 0,1 (or n = 0..1).
            case "hy": case "pa": case "si": case "ak": case "ln": case "ti": case "wa":
                return n <= 1 ? ONE : OTHER;
            // one: i = 0,1; many: i != 0 and i % 1000000 = 0.
            case "fr":
                return n <= 1 ? ONE : millions(n) ? MANY : OTHER;
            case "pt":
                if ("PT".equals(locale.getCountry())) {
                    return n == 1 ? ONE : millions(n) ? MANY : OTHER;
                }
                return n <= 1 ? ONE : millions(n) ? MANY : OTHER;
            // one: n = 1 (i = 1 and v = 0); many: i != 0 and i % 1000000 = 0.
            case "es": case "it": case "ca": case "vec":
                return n == 1 ? ONE : millions(n) ? MANY : OTHER;
            case "ru": case "uk": case "be":
                if (n10 == 1 && n100 != 11) {
                    return ONE;
                }
                if (n10 >= 2 && n10 <= 4 && (n100 < 12 || n100 > 14)) {
                    return FEW;
                }
                return MANY;
            case "pl":
                if (n == 1) {
                    return ONE;
                }
                if (n10 >= 2 && n10 <= 4 && (n100 < 12 || n100 > 14)) {
                    return FEW;
                }
                return MANY;
            case "cs": case "sk":
                return n == 1 ? ONE : n >= 2 && n <= 4 ? FEW : OTHER;
            case "hr": case "sr": case "bs": case "sh":
                if (n10 == 1 && n100 != 11) {
                    return ONE;
                }
                return n10 >= 2 && n10 <= 4 && (n100 < 12 || n100 > 14) ? FEW : OTHER;
            case "sl":
                return n100 == 1 ? ONE : n100 == 2 ? TWO : n100 == 3 || n100 == 4 ? FEW : OTHER;
            case "lt":
                if (n10 == 1 && (n100 < 11 || n100 > 19)) {
                    return ONE;
                }
                return n10 >= 2 && (n100 < 11 || n100 > 19) ? FEW : OTHER;
            case "lv":
                if (n10 == 0 || (n100 >= 11 && n100 <= 19)) {
                    return ZERO;
                }
                return n10 == 1 && n100 != 11 ? ONE : OTHER;
            case "ro": case "mo":
                return n == 1 ? ONE : n == 0 || (n100 >= 2 && n100 <= 19) ? FEW : OTHER;
            case "is": case "mk":
                return n10 == 1 && n100 != 11 ? ONE : OTHER;
            case "ar":
                if (n <= 2) {
                    return n == 0 ? ZERO : n == 1 ? ONE : TWO;
                }
                return n100 >= 3 && n100 <= 10 ? FEW : n100 >= 11 ? MANY : OTHER;
            case "he": case "iw":
                return n == 1 ? ONE : n == 2 ? TWO : OTHER;
            case "ga":
                if (n <= 2) {
                    return n == 1 ? ONE : n == 2 ? TWO : OTHER;
                }
                return n <= 6 ? FEW : n <= 10 ? MANY : OTHER;
            case "gd":
                if (n == 1 || n == 11) {
                    return ONE;
                }
                if (n == 2 || n == 12) {
                    return TWO;
                }
                return n >= 3 && n <= 19 ? FEW : OTHER;
            case "cy":
                switch ((int) Math.min(n, 7)) {
                    case 0: return ZERO;
                    case 1: return ONE;
                    case 2: return TWO;
                    case 3: return FEW;
                    case 6: return MANY;
                    default: return OTHER;
                }
            case "mt":
                if (n == 1) {
                    return ONE;
                }
                if (n == 2) {
                    return TWO;
                }
                if (n == 0 || (n100 >= 3 && n100 <= 10)) {
                    return FEW;
                }
                return n100 >= 11 && n100 <= 19 ? MANY : OTHER;
            case "fil": case "tl":
                return n10 != 4 && n10 != 6 && n10 != 9 ? ONE : OTHER;
            case "br":
                if (n10 == 1 && n100 != 11 && n100 != 71 && n100 != 91) {
                    return ONE;
                }
                if (n10 == 2 && n100 != 12 && n100 != 72 && n100 != 92) {
                    return TWO;
                }
                if ((n10 == 3 || n10 == 4 || n10 == 9) && (n100 < 10 || n100 > 19)
                        && (n100 < 70 || n100 > 79) && (n100 < 90 || n100 > 99)) {
                    return FEW;
                }
                return n != 0 && n % 1000000 == 0 ? MANY : OTHER;
            // ja, zh, ko, th, vi, id, ms, km, lo, my, yo, ... and unknown languages.
            default:
                return OTHER;
        }
    }

    /** CLDR's "many" for exact millions (compact-number agreement in es/fr/it/pt/ca). */
    private static boolean millions(long n) {
        return n != 0 && n % 1000000 == 0;
    }
}
