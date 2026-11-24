package android.graphics;

import droiduin.graphics.DisplayList;

/**
 * A blur of the paint's alpha mask, Skia's blur mask filter as in hwui: the radius becomes
 * Skia's sigma ({@code 0.57735 * radius + 0.5}, hwui's {@code Blur::convertRadiusToSigma}),
 * and a radius that gives no blur is refused with IllegalArgumentException, as Android's
 * native constructor refuses it.
 */
public class BlurMaskFilter extends android.graphics.MaskFilter {
    private final float mSigma;
    private final int mStyle;

    public BlurMaskFilter(float radius, android.graphics.BlurMaskFilter.Blur style) {
        if (!(radius > 0)) {
            throw new IllegalArgumentException("blur radius must be > 0: " + radius);
        }
        mSigma = 0.57735f * radius + 0.5f;
        // SkBlurStyle order: normal, solid, outer, inner.
        mStyle = switch (style) {
            case NORMAL -> 0;
            case SOLID -> 1;
            case OUTER -> 2;
            case INNER -> 3;
        };
    }

    /** Skia's blur sigma. */
    float sigma() {
        return mSigma;
    }

    /** Appends {@code 1, f sigma, i SkBlurStyle}. */
    @Override
    void write(DisplayList dl) {
        dl.ensure(12);
        dl.i(1);
        dl.f(mSigma);
        dl.i(mStyle);
    }

    public enum Blur {
        INNER, NORMAL, OUTER, SOLID;
    }
}
