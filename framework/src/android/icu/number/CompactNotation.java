package android.icu.number;

/** Compact notation ("1.2K", "1.2 thousand"), formatted by the JDK's CLDR compact patterns. */
public class CompactNotation extends android.icu.number.Notation {
    /** {@link java.text.NumberFormat.Style#SHORT} or {@code LONG}. */
    final java.text.NumberFormat.Style mStyle;

    CompactNotation() {
        this(java.text.NumberFormat.Style.SHORT);
    }

    CompactNotation(java.text.NumberFormat.Style style) {
        mStyle = style;
    }
}
