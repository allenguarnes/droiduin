package android.graphics;

import droiduin.graphics.DisplayList;

/** Draws the path with both effects, one after the other. */
public class SumPathEffect extends android.graphics.PathEffect {
    private final PathEffect mFirst;
    private final PathEffect mSecond;

    public SumPathEffect(android.graphics.PathEffect p0, android.graphics.PathEffect p1) {
        mFirst = p0;
        mSecond = p1;
    }

    /** Kind 6: the first effect's record, then the second one's. */
    @Override
    void write(DisplayList dl) {
        dl.ensure(4);
        dl.i(6);
        mFirst.write(dl);
        mSecond.write(dl);
    }
}
