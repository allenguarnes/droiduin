package android.graphics;

import droiduin.graphics.DisplayList;

/** Dashes: on/off interval lengths (an even count of at least 2), starting at {@code phase}. */
public class DashPathEffect extends android.graphics.PathEffect {
    private final float[] mIntervals;
    private final float mPhase;

    public DashPathEffect(float[] p0, float p1) {
        if (p0.length < 2) {
            throw new ArrayIndexOutOfBoundsException("count must be >= 2");
        }
        mIntervals = p0.clone();
        mPhase = p1;
    }

    /** Kind 1: i count, f intervals, f phase. */
    @Override
    void write(DisplayList dl) {
        dl.ensure(12 + 4 * mIntervals.length);
        dl.i(1);
        dl.i(mIntervals.length);
        dl.floats(mIntervals, 0, mIntervals.length);
        dl.f(mPhase);
    }
}
