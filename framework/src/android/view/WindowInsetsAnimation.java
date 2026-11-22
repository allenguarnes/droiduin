package android.view;

import android.graphics.Insets;
import android.view.animation.Interpolator;
import java.util.List;

/**
 * An animation of window insets (IME, system bars). Desktop windows have no animated insets,
 * so nothing starts one; the classes hold their values so apps (Compose's WindowInsets,
 * ViewCompat) can register callbacks and build animations of their own.
 */
public final class WindowInsetsAnimation {
    private final int mTypeMask;
    private final Interpolator mInterpolator;
    private final long mDurationMillis;
    private float mFraction;
    private float mAlpha = 1f;

    public WindowInsetsAnimation(int typeMask, Interpolator interpolator, long durationMillis) {
        mTypeMask = typeMask;
        mInterpolator = interpolator;
        mDurationMillis = durationMillis;
    }

    public float getAlpha() {
        return mAlpha;
    }

    public long getDurationMillis() {
        return mDurationMillis;
    }

    public float getFraction() {
        return mFraction;
    }

    public float getInterpolatedFraction() {
        return mInterpolator != null ? mInterpolator.getInterpolation(mFraction) : mFraction;
    }

    public Interpolator getInterpolator() {
        return mInterpolator;
    }

    public int getTypeMask() {
        return mTypeMask;
    }

    public void setAlpha(float alpha) {
        mAlpha = alpha;
    }

    public void setFraction(float fraction) {
        mFraction = fraction;
    }

    public static final class Bounds {
        private final Insets mLowerBound;
        private final Insets mUpperBound;

        public Bounds(Insets lowerBound, Insets upperBound) {
            mLowerBound = lowerBound;
            mUpperBound = upperBound;
        }

        public Insets getLowerBound() {
            return mLowerBound;
        }

        public Insets getUpperBound() {
            return mUpperBound;
        }

        public Bounds inset(Insets insets) {
            return new Bounds(
                    WindowInsets.shrink(mLowerBound, insets.left, insets.top, insets.right, insets.bottom),
                    WindowInsets.shrink(mUpperBound, insets.left, insets.top, insets.right, insets.bottom));
        }

        @Override
        public String toString() {
            return "Bounds{lower=" + mLowerBound + " upper=" + mUpperBound + "}";
        }
    }

    public abstract static class Callback {
        public static final int DISPATCH_MODE_CONTINUE_ON_SUBTREE = 1;
        public static final int DISPATCH_MODE_STOP = 0;
        private final int mDispatchMode;

        public Callback(int dispatchMode) {
            mDispatchMode = dispatchMode;
        }

        public final int getDispatchMode() {
            return mDispatchMode;
        }

        public void onEnd(WindowInsetsAnimation animation) {}

        public void onPrepare(WindowInsetsAnimation animation) {}

        public abstract WindowInsets onProgress(WindowInsets insets, List<WindowInsetsAnimation> runningAnimations);

        public Bounds onStart(WindowInsetsAnimation animation, Bounds bounds) {
            return bounds;
        }
    }
}
