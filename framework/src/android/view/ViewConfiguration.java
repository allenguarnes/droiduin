package android.view;

/**
 * UI timeouts, sizes and distances, with AOSP's default values ({@code core/res} config
 * defaults at android-15.0.0_r36). Scaled values are the dp defaults times the display
 * density of the context.
 */
public class ViewConfiguration {
    private static final int TAP_TIMEOUT = 100;
    private static final float AMBIGUOUS_GESTURE_MULTIPLIER = 2f;
    private static final int DEFAULT_LONG_PRESS_TIMEOUT = 400;
    private static final int DOUBLE_TAP_TIMEOUT = 300;
    private static final int JUMP_TAP_TIMEOUT = 500;
    private static final int PRESSED_STATE_DURATION = 64;
    private static final int KEY_REPEAT_DELAY = 50;
    private static final int MULTI_PRESS_TIMEOUT = 300;
    private static final int SCROLL_BAR_FADE_DURATION = 250;
    private static final int SCROLL_BAR_DEFAULT_DELAY = 300;
    private static final int TOUCH_SLOP_DP = 8;
    private static final int DOUBLE_TAP_SLOP_DP = 100;
    private static final int WINDOW_TOUCH_SLOP_DP = 16;
    private static final int MINIMUM_FLING_VELOCITY_DP = 50;
    private static final int MAXIMUM_FLING_VELOCITY_DP = 8000;
    private static final int EDGE_SLOP_DP = 12;
    private static final int FADING_EDGE_LENGTH_DP = 12;
    private static final int SCROLL_BAR_SIZE_DP = 4;
    private static final int OVERFLING_DISTANCE_DP = 6;
    private static final int HOVER_SLOP_DP = 4;
    /** {@code config_viewConfigurationHandwritingSlop}. */
    private static final int HANDWRITING_SLOP_DP = 2;
    /** {@code config_viewConfigurationHandwritingGestureLineMargin}. */
    private static final int HANDWRITING_GESTURE_LINE_MARGIN_DP = 16;
    /** AOSP MAXIMUM_DRAWING_CACHE_SIZE: a 480x800 ARGB_8888 screen, for the no-context form. */
    private static final int MAXIMUM_DRAWING_CACHE_SIZE = 480 * 800 * 4;
    /** {@code config_verticalScrollFactor} and {@code config_horizontalScrollFactor}. */
    private static final int SCROLL_FACTOR_DP = 64;

    private static final java.util.HashMap<Float, ViewConfiguration> sConfigurations =
            new java.util.HashMap<>();

    private final int mTouchSlop;
    private final int mDoubleTapSlop;
    private final int mWindowTouchSlop;
    private final int mMinimumFlingVelocity;
    private final int mMaximumFlingVelocity;
    private final int mEdgeSlop;
    private final int mFadingEdgeLength;
    private final int mScrollbarSize;
    private final int mOverflingDistance;
    private final int mHoverSlop;
    private final float mScrollFactor;
    private final int mMinScalingSpan;
    private final int mHandwritingSlop;
    private final int mHandwritingGestureLineMargin;
    private final int mMaximumDrawingCacheSize;

    @Deprecated public ViewConfiguration() {
        this(1.0f, 0, MAXIMUM_DRAWING_CACHE_SIZE);
    }

    /**
     * {@code minScalingSpan}: AOSP's config_minScalingSpan (27 mm) in pixels; 0 unknown.
     * {@code maximumDrawingCacheSize}: the display's size in ARGB_8888 bytes.
     */
    private ViewConfiguration(float density, int minScalingSpan, int maximumDrawingCacheSize) {
        mMinScalingSpan = minScalingSpan;
        mMaximumDrawingCacheSize = maximumDrawingCacheSize;
        mHandwritingSlop = (int) (density * HANDWRITING_SLOP_DP + 0.5f);
        mHandwritingGestureLineMargin = (int) (density * HANDWRITING_GESTURE_LINE_MARGIN_DP + 0.5f);
        mTouchSlop = (int) (density * TOUCH_SLOP_DP + 0.5f);
        mDoubleTapSlop = (int) (density * DOUBLE_TAP_SLOP_DP + 0.5f);
        mWindowTouchSlop = (int) (density * WINDOW_TOUCH_SLOP_DP + 0.5f);
        mMinimumFlingVelocity = (int) (density * MINIMUM_FLING_VELOCITY_DP + 0.5f);
        mMaximumFlingVelocity = (int) (density * MAXIMUM_FLING_VELOCITY_DP + 0.5f);
        mEdgeSlop = (int) (density * EDGE_SLOP_DP + 0.5f);
        mFadingEdgeLength = (int) (density * FADING_EDGE_LENGTH_DP + 0.5f);
        mScrollbarSize = (int) (density * SCROLL_BAR_SIZE_DP + 0.5f);
        mOverflingDistance = (int) (density * OVERFLING_DISTANCE_DP + 0.5f);
        mHoverSlop = (int) (density * HOVER_SLOP_DP + 0.5f);
        mScrollFactor = (int) (density * SCROLL_FACTOR_DP + 0.5f);
    }

    public static android.view.ViewConfiguration get(android.content.Context context) {
        final android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        final float density = dm.density;
        synchronized (sConfigurations) {
            ViewConfiguration c = sConfigurations.get(density);
            if (c == null) {
                c = new ViewConfiguration(density, (int) android.util.TypedValue.applyDimension(
                        android.util.TypedValue.COMPLEX_UNIT_MM, 27, dm),
                        4 * dm.widthPixels * dm.heightPixels);
                sConfigurations.put(density, c);
            }
            return c;
        }
    }

    public static int getDoubleTapTimeout() {
        return DOUBLE_TAP_TIMEOUT;
    }

    @Deprecated public static int getEdgeSlop() {
        return EDGE_SLOP_DP;
    }

    @Deprecated public static int getFadingEdgeLength() {
        return FADING_EDGE_LENGTH_DP;
    }

    public static int getJumpTapTimeout() {
        return JUMP_TAP_TIMEOUT;
    }

    public static int getKeyRepeatDelay() {
        return KEY_REPEAT_DELAY;
    }

    public static int getKeyRepeatTimeout() {
        return getLongPressTimeout();
    }

    public static int getLongPressTimeout() {
        return DEFAULT_LONG_PRESS_TIMEOUT;
    }

    @Deprecated public static int getMaximumFlingVelocity() {
        return MAXIMUM_FLING_VELOCITY_DP;
    }

    @Deprecated public static int getMinimumFlingVelocity() {
        return MINIMUM_FLING_VELOCITY_DP;
    }

    public static int getMultiPressTimeout() {
        return MULTI_PRESS_TIMEOUT;
    }

    public static int getPressedStateDuration() {
        return PRESSED_STATE_DURATION;
    }

    public int getScaledDoubleTapSlop() {
        return mDoubleTapSlop;
    }

    public int getScaledEdgeSlop() {
        return mEdgeSlop;
    }

    public int getScaledFadingEdgeLength() {
        return mFadingEdgeLength;
    }

    public int getScaledHoverSlop() {
        return mHoverSlop;
    }

    public int getScaledMaximumFlingVelocity() {
        return mMaximumFlingVelocity;
    }

    public int getScaledMinimumFlingVelocity() {
        return mMinimumFlingVelocity;
    }

    public int getScaledOverflingDistance() {
        return mOverflingDistance;
    }

    public int getScaledOverscrollDistance() {
        return 0;
    }

    public int getScaledPagingTouchSlop() {
        return mTouchSlop * 2;
    }

    public int getScaledScrollBarSize() {
        return mScrollbarSize;
    }

    public int getScaledTouchSlop() {
        return mTouchSlop;
    }

    public int getScaledWindowTouchSlop() {
        return mWindowTouchSlop;
    }

    public static int getScrollBarFadeDuration() {
        return SCROLL_BAR_FADE_DURATION;
    }

    public static int getScrollDefaultDelay() {
        return SCROLL_BAR_DEFAULT_DELAY;
    }

    @Deprecated public static int getScrollBarSize() {
        return SCROLL_BAR_SIZE_DP;
    }

    public static float getScrollFriction() {
        return 0.015f;
    }

    public static int getTapTimeout() {
        return TAP_TIMEOUT;
    }

    @Deprecated public static int getTouchSlop() {
        return TOUCH_SLOP_DP;
    }

    @Deprecated public static int getWindowTouchSlop() {
        return WINDOW_TOUCH_SLOP_DP;
    }

    public boolean hasPermanentMenuKey() {
        return false;
    }
    @Deprecated public static float getAmbiguousGestureMultiplier() {
        return AMBIGUOUS_GESTURE_MULTIPLIER;
    }
    public static long getDefaultActionModeHideDuration() {
        return 2000; // AOSP DEFAULT_HIDE_DURATION
    }
    @Deprecated public static long getGlobalActionKeyTimeout() {
        return 500; // AOSP GLOBAL_ACTIONS_KEY_TIMEOUT
    }
    @Deprecated public static int getMaximumDrawingCacheSize() {
        return MAXIMUM_DRAWING_CACHE_SIZE;
    }
    public float getScaledAmbiguousGestureMultiplier() {
        // AOSP config_ambiguousGestureMultiplier: a ratio, not scaled by density.
        return AMBIGUOUS_GESTURE_MULTIPLIER;
    }
    public int getScaledHandwritingGestureLineMargin() {
        return mHandwritingGestureLineMargin;
    }
    public int getScaledHandwritingSlop() {
        return mHandwritingSlop;
    }
    public float getScaledHorizontalScrollFactor() {
        return mScrollFactor;
    }
    public int getScaledMaximumDrawingCacheSize() {
        return mMaximumDrawingCacheSize;
    }
    /**
     * The usual limit for an axis the device reports for that source; otherwise no fling
     * (Integer.MIN_VALUE), as Android. There are no rotary encoders here.
     */
    public int getScaledMaximumFlingVelocity(int p0, int p1, int p2) {
        return hasMotionRange(p0, p1, p2) ? mMaximumFlingVelocity : Integer.MIN_VALUE;
    }
    /** As {@link #getScaledMaximumFlingVelocity(int, int, int)}; no fling is Integer.MAX_VALUE. */
    public int getScaledMinimumFlingVelocity(int p0, int p1, int p2) {
        return hasMotionRange(p0, p1, p2) ? mMinimumFlingVelocity : Integer.MAX_VALUE;
    }
    private static boolean hasMotionRange(int deviceId, int axis, int source) {
        InputDevice device = InputDevice.getDevice(deviceId);
        return device != null && device.getMotionRange(axis, source) != null;
    }
    public int getScaledMinimumScalingSpan() {
        return mMinScalingSpan;
    }
    public float getScaledVerticalScrollFactor() {
        return mScrollFactor;
    }
    public static long getZoomControlsTimeout() {
        return 3000; // AOSP ZOOM_CONTROLS_TIMEOUT
    }
    public boolean shouldShowMenuShortcutsWhenKeyboardPresent() {
        // AOSP config_showMenuShortcutsWhenKeyboardPresent (false).
        return false;
    }
}
