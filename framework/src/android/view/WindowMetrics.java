package android.view;

/**
 * A window's bounds (px), insets and density, as {@link WindowManager#getCurrentWindowMetrics}
 * and {@link WindowManager#getMaximumWindowMetrics} report them.
 */
public final class WindowMetrics {
    private final android.graphics.Rect mBounds;
    private final WindowInsets mInsets;
    private final float mDensity;

    @Deprecated public WindowMetrics(android.graphics.Rect bounds, WindowInsets insets) {
        this(bounds, insets, android.content.res.Resources.getSystem().getDisplayMetrics()
                .density);
    }
    public WindowMetrics(android.graphics.Rect bounds, WindowInsets insets, float density) {
        mBounds = new android.graphics.Rect(bounds);
        mInsets = insets;
        mDensity = density;
    }
    public android.graphics.Rect getBounds() {
        return mBounds;
    }
    public float getDensity() {
        return mDensity;
    }
    public WindowInsets getWindowInsets() {
        return mInsets;
    }
}
