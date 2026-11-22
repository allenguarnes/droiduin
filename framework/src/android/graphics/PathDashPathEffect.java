package android.graphics;

import droiduin.graphics.DisplayList;

/** Dashes with a shape: {@code shape} stamped every {@code advance} along the path. */
public class PathDashPathEffect extends android.graphics.PathEffect {
    private final Path mShape;
    private final float mAdvance;
    private final float mPhase;
    private final Style mStyle;

    public PathDashPathEffect(android.graphics.Path p0, float p1, float p2, android.graphics.PathDashPathEffect.Style p3) {
        mShape = new Path(p0);
        mAdvance = p1;
        mPhase = p2;
        mStyle = p3;
    }

    /** Kind 4: the shape's path record, f advance, f phase, i style. */
    @Override
    void write(DisplayList dl) {
        dl.ensure(4);
        dl.i(4);
        mShape.write(dl);
        dl.ensure(12);
        dl.f(mAdvance);
        dl.f(mPhase);
        dl.i(mStyle.ordinal());
    }

    public enum Style {
        MORPH, ROTATE, TRANSLATE;
    }
}
