package android.text.method;

import android.text.Selection;

import java.text.BreakIterator;

/**
 * Word boundaries for word moves and deletes (AOSP uses its hidden WordIterator on ICU): the
 * start of the previous word and the end of the next one, from a java.text word iterator.
 */
final class WordBoundaries implements Selection.PositionIterator {
    private final CharSequence mText;
    private final BreakIterator mIterator = BreakIterator.getWordInstance();

    WordBoundaries(CharSequence text) {
        mText = text;
        mIterator.setText(text.toString());
    }

    private boolean isWordChar(int offset) {
        return offset >= 0 && offset < mText.length()
                && Character.isLetterOrDigit(mText.charAt(offset));
    }

    @Override
    public int preceding(int offset) {
        int b = offset;
        do {
            b = mIterator.preceding(b);
        } while (b != BreakIterator.DONE && !isWordChar(b));
        return b;
    }

    @Override
    public int following(int offset) {
        int b = offset;
        do {
            b = mIterator.following(b);
        } while (b != BreakIterator.DONE && !isWordChar(b - 1));
        return b;
    }
}
