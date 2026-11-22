package android.text;

/** Marks a span that a copy of its text (SpannableStringBuilder, ...) does not carry over. */
public interface NoCopySpan {
    /** A concrete NoCopySpan, for spans used only as markers. */
    public static class Concrete implements android.text.NoCopySpan {
        public Concrete() {
        }
    }
}
