package android.graphics;

import droiduin.graphics.DisplayList;

/** Chops the path into segments and displaces them randomly (Skia's fixed seed). */
public class DiscretePathEffect extends android.graphics.PathEffect {
    private final float mSegmentLength;
    private final float mDeviation;

    public DiscretePathEffect(float p0, float p1) {
        mSegmentLength = p0;
        mDeviation = p1;
    }

    /** Kind 3: f segment length, f deviation. */
    @Override
    void write(DisplayList dl) {
        dl.ensure(12);
        dl.i(3);
        dl.f(mSegmentLength);
        dl.f(mDeviation);
    }
}
