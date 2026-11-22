package android.icu.text;

/** An ICU {@link BreakIterator} over a {@link java.text.BreakIterator}. */
final class JdkBreakIterator extends BreakIterator {
    private java.text.BreakIterator mJdk;
    private final int mKind;

    JdkBreakIterator(java.text.BreakIterator jdk, int kind) {
        mJdk = jdk;
        mKind = kind;
    }

    @Override
    public int current() {
        return mJdk.current();
    }

    @Override
    public int first() {
        return mJdk.first();
    }

    @Override
    public int last() {
        return mJdk.last();
    }

    @Override
    public int next() {
        return mJdk.next();
    }

    @Override
    public int next(int n) {
        return mJdk.next(n);
    }

    @Override
    public int previous() {
        return mJdk.previous();
    }

    @Override
    public int following(int offset) {
        return mJdk.following(offset);
    }

    @Override
    public int preceding(int offset) {
        return mJdk.preceding(offset);
    }

    @Override
    public boolean isBoundary(int offset) {
        return mJdk.isBoundary(offset);
    }

    @Override
    public java.text.CharacterIterator getText() {
        return mJdk.getText();
    }

    @Override
    public void setText(java.text.CharacterIterator newText) {
        mJdk.setText(newText);
    }

    /**
     * For word instances, ICU's status of the segment ending at the current boundary: its
     * first code point's class (digit: number, kana, ideograph, other letter: letter), else
     * none.
     */
    @Override
    public int getRuleStatus() {
        int end = mJdk.current();
        if (mKind != KIND_WORD || end == DONE) {
            return WORD_NONE;
        }
        int start = mJdk.preceding(end);
        if (start == DONE) {
            mJdk.first();
            return WORD_NONE;
        }
        mJdk.following(start); // back to end
        java.text.CharacterIterator text = (java.text.CharacterIterator) mJdk.getText().clone();
        char c = text.setIndex(start);
        int cp = c;
        if (Character.isHighSurrogate(c) && start + 1 < end) {
            char low = text.next();
            if (Character.isLowSurrogate(low)) {
                cp = Character.toCodePoint(c, low);
            }
        }
        if (Character.isDigit(cp)) {
            return WORD_NUMBER;
        }
        Character.UnicodeScript script = Character.UnicodeScript.of(cp);
        if (script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA) {
            return WORD_KANA;
        }
        if (Character.isIdeographic(cp)) {
            return WORD_IDEO;
        }
        return Character.isLetter(cp) ? WORD_LETTER : WORD_NONE;
    }

    @Override
    public Object clone() {
        JdkBreakIterator other = (JdkBreakIterator) super.clone();
        other.mJdk = (java.text.BreakIterator) mJdk.clone();
        return other;
    }
}
