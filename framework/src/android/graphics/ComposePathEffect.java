package android.graphics;

import droiduin.graphics.DisplayList;

/** Applies {@code innerpe}, then {@code outerpe} to its result. */
public class ComposePathEffect extends android.graphics.PathEffect {
    private final PathEffect mOuter;
    private final PathEffect mInner;

    public ComposePathEffect(android.graphics.PathEffect p0, android.graphics.PathEffect p1) {
        mOuter = p0;
        mInner = p1;
    }

    /** Kind 5: the outer effect's record, then the inner one's. */
    @Override
    void write(DisplayList dl) {
        dl.ensure(4);
        dl.i(5);
        mOuter.write(dl);
        mInner.write(dl);
    }
}
