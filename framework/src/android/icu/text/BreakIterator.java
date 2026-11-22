package android.icu.text;

/**
 * ICU break iteration over {@link java.text.BreakIterator} (the JDK's grapheme, word, line
 * and sentence rules): word instances report ICU rule statuses (number, letter, kana,
 * ideographic, none) from the text before the boundary. Title instances are not implemented.
 */
public abstract class BreakIterator implements java.lang.Cloneable {
    public static final int DONE = -1;
    public static final int KIND_CHARACTER = 0;
    public static final int KIND_LINE = 2;
    public static final int KIND_SENTENCE = 3;
    @Deprecated public static final int KIND_TITLE = 4;
    public static final int KIND_WORD = 1;
    public static final int WORD_IDEO = 400;
    public static final int WORD_IDEO_LIMIT = 500;
    public static final int WORD_KANA = 300;
    public static final int WORD_KANA_LIMIT = 400;
    public static final int WORD_LETTER = 200;
    public static final int WORD_LETTER_LIMIT = 300;
    public static final int WORD_NONE = 0;
    public static final int WORD_NONE_LIMIT = 100;
    public static final int WORD_NUMBER = 100;
    public static final int WORD_NUMBER_LIMIT = 200;
    protected BreakIterator() {
    }
    public Object clone() {
        try {
            return super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
    public abstract int current();
    public abstract int first();
    public abstract int following(int p0);
    public static java.util.Locale[] getAvailableLocales() {
        return java.text.BreakIterator.getAvailableLocales();
    }
    public static android.icu.text.BreakIterator getCharacterInstance() {
        return getCharacterInstance(java.util.Locale.getDefault());
    }
    public static android.icu.text.BreakIterator getCharacterInstance(java.util.Locale where) {
        return new JdkBreakIterator(java.text.BreakIterator.getCharacterInstance(where), KIND_CHARACTER);
    }
    public static android.icu.text.BreakIterator getCharacterInstance(android.icu.util.ULocale where) {
        return getCharacterInstance(where.toLocale());
    }
    public static android.icu.text.BreakIterator getLineInstance() {
        return getLineInstance(java.util.Locale.getDefault());
    }
    public static android.icu.text.BreakIterator getLineInstance(java.util.Locale where) {
        return new JdkBreakIterator(java.text.BreakIterator.getLineInstance(where), KIND_LINE);
    }
    public static android.icu.text.BreakIterator getLineInstance(android.icu.util.ULocale where) {
        return getLineInstance(where.toLocale());
    }
    public int getRuleStatus() {
        return 0;
    }
    public int getRuleStatusVec(int[] fillInArray) {
        if (fillInArray != null && fillInArray.length > 0) {
            fillInArray[0] = getRuleStatus();
        }
        return 1;
    }
    public static android.icu.text.BreakIterator getSentenceInstance() {
        return getSentenceInstance(java.util.Locale.getDefault());
    }
    public static android.icu.text.BreakIterator getSentenceInstance(java.util.Locale where) {
        return new JdkBreakIterator(java.text.BreakIterator.getSentenceInstance(where), KIND_SENTENCE);
    }
    public static android.icu.text.BreakIterator getSentenceInstance(android.icu.util.ULocale where) {
        return getSentenceInstance(where.toLocale());
    }
    public abstract java.text.CharacterIterator getText();
    @Deprecated public static android.icu.text.BreakIterator getTitleInstance() {
        throw new droiduin.NotImplemented("android.icu.text.BreakIterator#getTitleInstance()");
    }
    @Deprecated public static android.icu.text.BreakIterator getTitleInstance(java.util.Locale p0) {
        throw new droiduin.NotImplemented("android.icu.text.BreakIterator#getTitleInstance(java.util.Locale)");
    }
    @Deprecated public static android.icu.text.BreakIterator getTitleInstance(android.icu.util.ULocale p0) {
        throw new droiduin.NotImplemented("android.icu.text.BreakIterator#getTitleInstance(android.icu.util.ULocale)");
    }
    public static android.icu.text.BreakIterator getWordInstance() {
        return getWordInstance(java.util.Locale.getDefault());
    }
    public static android.icu.text.BreakIterator getWordInstance(java.util.Locale where) {
        return new JdkBreakIterator(java.text.BreakIterator.getWordInstance(where), KIND_WORD);
    }
    public static android.icu.text.BreakIterator getWordInstance(android.icu.util.ULocale where) {
        return getWordInstance(where.toLocale());
    }
    public boolean isBoundary(int offset) {
        if (offset == 0) {
            return true;
        }
        return following(offset - 1) == offset;
    }
    public abstract int last();
    public abstract int next(int p0);
    public abstract int next();
    public int preceding(int offset) {
        int pos = following(offset);
        while (pos >= offset && pos != DONE) {
            pos = previous();
        }
        return pos;
    }
    public abstract int previous();
    public void setText(String newText) {
        setText(new java.text.StringCharacterIterator(newText));
    }
    public void setText(CharSequence newText) {
        setText(new java.text.StringCharacterIterator(newText.toString()));
    }
    public abstract void setText(java.text.CharacterIterator p0);
}
