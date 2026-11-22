package android.icu.number;

/** How a number is notated: simple, compact or scientific. */
public class Notation {
    private static final SimpleNotation SIMPLE = new SimpleNotation();

    Notation() {
    }

    public static android.icu.number.CompactNotation compactLong() {
        return new CompactNotation(java.text.NumberFormat.Style.LONG);
    }

    public static android.icu.number.CompactNotation compactShort() {
        return new CompactNotation(java.text.NumberFormat.Style.SHORT);
    }

    public static android.icu.number.ScientificNotation engineering() {
        return new ScientificNotation(3);
    }

    public static android.icu.number.ScientificNotation scientific() {
        return new ScientificNotation(1);
    }

    public static android.icu.number.SimpleNotation simple() {
        return SIMPLE;
    }
}
