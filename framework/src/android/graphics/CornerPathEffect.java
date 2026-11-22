package android.graphics;

import droiduin.graphics.DisplayList;

/** Rounds the path's sharp corners with arcs of {@code radius}. */
public class CornerPathEffect extends android.graphics.PathEffect {
    private final float mRadius;

    public CornerPathEffect(float p0) {
        mRadius = p0;
    }

    /** Kind 2: f radius. */
    @Override
    void write(DisplayList dl) {
        dl.ensure(8);
        dl.i(2);
        dl.f(mRadius);
    }
}
