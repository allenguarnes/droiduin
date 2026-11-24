package android.text;

/**
 * Grapheme cluster segments of a text, from the JDK's character BreakIterator (Unicode
 * extended grapheme clusters). AOSP asks Minikin's GraphemeBreak, which also uses glyph
 * advances; the paint is not needed here. Boundary rules follow AOSP: a start boundary needs a
 * cluster after it, an end boundary one before it.
 */
public class GraphemeClusterSegmentFinder extends SegmentFinder {
    private final boolean[] mIsGraphemeBreak;

    public GraphemeClusterSegmentFinder(CharSequence p0, android.text.TextPaint p1) {
        int n = p0.length();
        mIsGraphemeBreak = new boolean[n];
        java.text.BreakIterator it = java.text.BreakIterator.getCharacterInstance();
        it.setText(p0.toString());
        for (int b = it.first(); b != java.text.BreakIterator.DONE && b < n; b = it.next()) {
            mIsGraphemeBreak[b] = true;
        }
    }

    private int previousBoundary(int offset) {
        if (offset <= 0) return DONE;
        do {
            --offset;
        } while (offset > 0 && !mIsGraphemeBreak[offset]);
        return offset;
    }

    private int nextBoundary(int offset) {
        if (offset >= mIsGraphemeBreak.length) return DONE;
        do {
            ++offset;
        } while (offset < mIsGraphemeBreak.length && !mIsGraphemeBreak[offset]);
        return offset;
    }

    public int nextEndBoundary(int p0) {
        return nextBoundary(p0);
    }
    public int nextStartBoundary(int p0) {
        if (p0 == mIsGraphemeBreak.length) return DONE;
        int boundary = nextBoundary(p0);
        if (boundary == DONE || nextBoundary(boundary) == DONE) {
            return DONE;
        }
        return boundary;
    }
    public int previousEndBoundary(int p0) {
        if (p0 == 0) return DONE;
        int boundary = previousBoundary(p0);
        if (boundary == DONE || previousBoundary(boundary) == DONE) {
            return DONE;
        }
        return boundary;
    }
    public int previousStartBoundary(int p0) {
        return previousBoundary(p0);
    }
}
