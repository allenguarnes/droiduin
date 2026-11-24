package android.graphics;

/** Iterates a region's rectangles (y-x banded order) over a copy taken at construction. */
public class RegionIterator {
    private final int[] mRects;
    private int mNext;

    public RegionIterator(Region region) {
        mRects = region.rects();
    }

    public final boolean next(Rect r) {
        if (r == null) {
            throw new NullPointerException("The Rect must be provided");
        }
        if (4 * mNext >= mRects.length) {
            return false;
        }
        int i = 4 * mNext++;
        r.set(mRects[i], mRects[i + 1], mRects[i + 2], mRects[i + 3]);
        return true;
    }
}
