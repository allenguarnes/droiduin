package android.view;

import android.graphics.Insets;
import android.graphics.Rect;

/**
 * Window insets per {@link Type}. A desktop window has no system bars, cutout or IME
 * overlap, so the root dispatches all-zero insets with the window frame; the class still
 * keeps whatever a {@link Builder} or {@code inset}/{@code replace} sets, as AndroidX builds
 * and transforms its own insets. Display shapes, rounded corners and bounding rects beyond
 * what is set are not modeled.
 */
public final class WindowInsets {
    /** Type indices, as AOSP's {@code Type.indexOf}. */
    private static final int SIZE = 10;
    private static final int SYSTEM_WINDOW_TYPES =
            Type.STATUS_BARS | Type.NAVIGATION_BARS | Type.CAPTION_BAR | Type.IME;

    public static final android.view.WindowInsets CONSUMED = new WindowInsets(null, null, null,
            0, true, true, 0, 0);

    private final Insets[] mTypeInsets;
    private final Insets[] mTypeMaxInsets;
    private final boolean[] mTypeVisible;
    private final java.util.List<Rect>[] mBoundingRects;
    private final boolean mSystemWindowInsetsConsumed;
    private final boolean mStableInsetsConsumed;
    private final DisplayCutout mDisplayCutout;
    private final RoundedCorner[] mRoundedCorners = new RoundedCorner[4];
    private final int mFrameWidth;
    private final int mFrameHeight;
    private Rect mPrivacyIndicatorBounds;
    private DisplayShape mDisplayShape;

    @SuppressWarnings("unchecked")
    private WindowInsets(Insets[] typeInsets, Insets[] typeMaxInsets, boolean[] visible,
            int unused, boolean systemConsumed, boolean stableConsumed, int frameWidth,
            int frameHeight) {
        mTypeInsets = typeInsets != null ? typeInsets.clone() : filled();
        mTypeMaxInsets = typeMaxInsets != null ? typeMaxInsets.clone() : filled();
        mTypeVisible = visible != null ? visible.clone() : defaultVisible();
        mBoundingRects = new java.util.List[SIZE];
        mSystemWindowInsetsConsumed = systemConsumed;
        mStableInsetsConsumed = stableConsumed;
        mDisplayCutout = null;
        mFrameWidth = frameWidth;
        mFrameHeight = frameHeight;
    }

    public WindowInsets(android.view.WindowInsets p0) {
        this(p0.mTypeInsets, p0.mTypeMaxInsets, p0.mTypeVisible, 0,
                p0.mSystemWindowInsetsConsumed, p0.mStableInsetsConsumed, p0.mFrameWidth,
                p0.mFrameHeight);
        System.arraycopy(p0.mBoundingRects, 0, mBoundingRects, 0, SIZE);
        System.arraycopy(p0.mRoundedCorners, 0, mRoundedCorners, 0, 4);
        mPrivacyIndicatorBounds = p0.mPrivacyIndicatorBounds;
        mDisplayShape = p0.mDisplayShape;
    }

    /** The insets the root dispatches to a desktop window of {@code width x height} px. */
    @droiduin.Internal
    public static WindowInsets forFrame(int width, int height) {
        return new WindowInsets(null, null, null, 0, false, false, width, height);
    }

    private static Insets[] filled() {
        Insets[] a = new Insets[SIZE];
        java.util.Arrays.fill(a, Insets.NONE);
        return a;
    }

    /**
     * What shows unless told otherwise: every type but the soft keyboard, which a desktop
     * never shows (apps hide parts of their UI, such as a bottom bar, while it is up).
     */
    private static boolean[] defaultVisible() {
        boolean[] v = new boolean[SIZE];
        java.util.Arrays.fill(v, true);
        v[Integer.numberOfTrailingZeros(Type.IME)] = false;
        return v;
    }

    /** The union (per-side max) of the insets of the types in {@code typeMask}. */
    private static Insets union(Insets[] insets, boolean[] visible, int typeMask) {
        Insets result = Insets.NONE;
        for (int i = 0; i < SIZE; i++) {
            if ((typeMask & (1 << i)) != 0 && (visible == null || visible[i])) {
                result = Insets.max(result, insets[i]);
            }
        }
        return result;
    }

    private WindowInsets copy(Insets[] typeInsets, Insets[] typeMaxInsets,
            boolean systemConsumed, boolean stableConsumed) {
        WindowInsets w = new WindowInsets(typeInsets, typeMaxInsets, mTypeVisible, 0,
                systemConsumed, stableConsumed, mFrameWidth, mFrameHeight);
        System.arraycopy(mBoundingRects, 0, w.mBoundingRects, 0, SIZE);
        w.mPrivacyIndicatorBounds = mPrivacyIndicatorBounds;
        w.mDisplayShape = mDisplayShape;
        return w;
    }

    public android.view.WindowInsets consumeDisplayCutout() {
        Insets[] t = mTypeInsets.clone();
        t[Integer.numberOfTrailingZeros(Type.DISPLAY_CUTOUT)] = Insets.NONE;
        return copy(t, mTypeMaxInsets, mSystemWindowInsetsConsumed, mStableInsetsConsumed);
    }
    @Deprecated public android.view.WindowInsets consumeStableInsets() {
        return copy(mTypeInsets, mTypeMaxInsets, mSystemWindowInsetsConsumed, true);
    }
    /** AOSP: every type's insets go, the stable ones too, so the result is consumed. */
    @Deprecated public android.view.WindowInsets consumeSystemWindowInsets() {
        return copy(null, null, true, true);
    }
    /** Hidden AOSP: whether {@link #consumeSystemWindowInsets} was called, whatever is left. */
    @droiduin.Internal
    public boolean isSystemWindowInsetsConsumed() {
        return mSystemWindowInsetsConsumed;
    }
    public java.util.List<android.graphics.Rect> getBoundingRects(int p0) {
        java.util.ArrayList<Rect> out = new java.util.ArrayList<>();
        for (int i = 0; i < SIZE; i++) {
            if ((p0 & (1 << i)) != 0 && mBoundingRects[i] != null) {
                out.addAll(mBoundingRects[i]);
            }
        }
        return out;
    }
    public java.util.List<android.graphics.Rect> getBoundingRectsIgnoringVisibility(int p0) {
        return getBoundingRects(p0);
    }
    public android.view.DisplayCutout getDisplayCutout() {
        return mDisplayCutout;
    }
    public android.view.DisplayShape getDisplayShape() {
        return mDisplayShape;
    }
    public android.util.Size getFrame() {
        return new android.util.Size(mFrameWidth, mFrameHeight);
    }
    public android.graphics.Insets getInsets(int p0) {
        return union(mTypeInsets, mTypeVisible, p0);
    }
    public android.graphics.Insets getInsetsIgnoringVisibility(int p0) {
        if ((p0 & Type.IME) != 0) {
            throw new IllegalArgumentException("Unable to query the maximum insets for IME");
        }
        return union(mTypeMaxInsets, null, p0);
    }
    @Deprecated public android.graphics.Insets getMandatorySystemGestureInsets() {
        return getInsets(Type.MANDATORY_SYSTEM_GESTURES);
    }
    public android.graphics.Rect getPrivacyIndicatorBounds() {
        return mPrivacyIndicatorBounds;
    }
    public android.view.RoundedCorner getRoundedCorner(int p0) {
        return p0 >= 0 && p0 < 4 ? mRoundedCorners[p0] : null;
    }
    @Deprecated public int getStableInsetBottom() {
        return getStableInsets().bottom;
    }
    @Deprecated public int getStableInsetLeft() {
        return getStableInsets().left;
    }
    @Deprecated public int getStableInsetRight() {
        return getStableInsets().right;
    }
    @Deprecated public int getStableInsetTop() {
        return getStableInsets().top;
    }
    @Deprecated public android.graphics.Insets getStableInsets() {
        return mStableInsetsConsumed ? Insets.NONE
                : union(mTypeMaxInsets, null, Type.systemBars());
    }
    @Deprecated public android.graphics.Insets getSystemGestureInsets() {
        return getInsets(Type.SYSTEM_GESTURES);
    }
    @Deprecated public int getSystemWindowInsetBottom() {
        return getSystemWindowInsets().bottom;
    }
    @Deprecated public int getSystemWindowInsetLeft() {
        return getSystemWindowInsets().left;
    }
    @Deprecated public int getSystemWindowInsetRight() {
        return getSystemWindowInsets().right;
    }
    @Deprecated public int getSystemWindowInsetTop() {
        return getSystemWindowInsets().top;
    }
    @Deprecated public android.graphics.Insets getSystemWindowInsets() {
        return union(mTypeInsets, mTypeVisible, SYSTEM_WINDOW_TYPES);
    }
    @Deprecated public android.graphics.Insets getTappableElementInsets() {
        return getInsets(Type.TAPPABLE_ELEMENT);
    }
    public boolean hasInsets() {
        return !union(mTypeInsets, mTypeVisible, Type.ALL).equals(Insets.NONE)
                || !union(mTypeMaxInsets, null, Type.ALL).equals(Insets.NONE)
                || mDisplayCutout != null;
    }
    @Deprecated public boolean hasStableInsets() {
        return !getStableInsets().equals(Insets.NONE);
    }
    @Deprecated public boolean hasSystemWindowInsets() {
        return !getSystemWindowInsets().equals(Insets.NONE);
    }
    public android.view.WindowInsets inset(android.graphics.Insets p0) {
        return inset(p0.left, p0.top, p0.right, p0.bottom);
    }
    /** AOSP insetInsets: each type's insets shrink by the given amounts, not below zero. */
    public android.view.WindowInsets inset(int p0, int p1, int p2, int p3) {
        Insets[] t = mTypeInsets.clone();
        Insets[] m = mTypeMaxInsets.clone();
        for (int i = 0; i < SIZE; i++) {
            t[i] = shrink(t[i], p0, p1, p2, p3);
            m[i] = shrink(m[i], p0, p1, p2, p3);
        }
        return copy(t, m, mSystemWindowInsetsConsumed, mStableInsetsConsumed);
    }
    static Insets shrink(Insets in, int left, int top, int right, int bottom) {
        return Insets.of(Math.max(0, in.left - left), Math.max(0, in.top - top),
                Math.max(0, in.right - right), Math.max(0, in.bottom - bottom));
    }
    public boolean isConsumed() {
        return mSystemWindowInsetsConsumed && mStableInsetsConsumed && mDisplayCutout == null
                && !hasInsets();
    }
    public boolean isRound() {
        return false;
    }
    public boolean isVisible(int p0) {
        for (int i = 0; i < SIZE; i++) {
            if ((p0 & (1 << i)) != 0 && !mTypeVisible[i]) {
                return false;
            }
        }
        return true;
    }
    @Deprecated public android.view.WindowInsets replaceSystemWindowInsets(int p0, int p1, int p2, int p3) {
        return new Builder(this).setSystemWindowInsets(Insets.of(p0, p1, p2, p3)).build();
    }
    @Deprecated public android.view.WindowInsets replaceSystemWindowInsets(android.graphics.Rect p0) {
        return replaceSystemWindowInsets(p0.left, p0.top, p0.right, p0.bottom);
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof WindowInsets w)) {
            return false;
        }
        return java.util.Arrays.equals(mTypeInsets, w.mTypeInsets)
                && java.util.Arrays.equals(mTypeMaxInsets, w.mTypeMaxInsets)
                && java.util.Arrays.equals(mTypeVisible, w.mTypeVisible)
                && mSystemWindowInsetsConsumed == w.mSystemWindowInsetsConsumed
                && mStableInsetsConsumed == w.mStableInsetsConsumed
                && mFrameWidth == w.mFrameWidth && mFrameHeight == w.mFrameHeight;
    }

    @Override
    public int hashCode() {
        return java.util.Arrays.hashCode(mTypeInsets) * 31 + mFrameWidth * 7 + mFrameHeight;
    }

    @Override
    public String toString() {
        return "WindowInsets{systemWindowInsets=" + getSystemWindowInsets() + " frame="
                + mFrameWidth + "x" + mFrameHeight + (isConsumed() ? " consumed" : "") + "}";
    }

    /** Builds WindowInsets. */
    public static final class Builder {
        private final Insets[] mTypeInsets;
        private final Insets[] mTypeMaxInsets;
        private final boolean[] mTypeVisible;
        private final java.util.List<Rect>[] mBoundingRects;
        private final RoundedCorner[] mRoundedCorners = new RoundedCorner[4];
        private boolean mSystemInsetsConsumed = true;
        private boolean mStableInsetsConsumed = true;
        private int mFrameWidth;
        private int mFrameHeight;
        private Rect mPrivacyIndicatorBounds;
        private DisplayShape mDisplayShape;

        @SuppressWarnings("unchecked")
        public Builder() {
            mTypeInsets = filled();
            mTypeMaxInsets = filled();
            mTypeVisible = defaultVisible();
            mBoundingRects = new java.util.List[SIZE];
        }
        public Builder(android.view.WindowInsets p0) {
            mTypeInsets = p0.mTypeInsets.clone();
            mTypeMaxInsets = p0.mTypeMaxInsets.clone();
            mTypeVisible = p0.mTypeVisible.clone();
            mBoundingRects = p0.mBoundingRects.clone();
            System.arraycopy(p0.mRoundedCorners, 0, mRoundedCorners, 0, 4);
            mSystemInsetsConsumed = p0.mSystemWindowInsetsConsumed;
            mStableInsetsConsumed = p0.mStableInsetsConsumed;
            mFrameWidth = p0.mFrameWidth;
            mFrameHeight = p0.mFrameHeight;
            mPrivacyIndicatorBounds = p0.mPrivacyIndicatorBounds;
            mDisplayShape = p0.mDisplayShape;
        }
        public android.view.WindowInsets build() {
            WindowInsets w = new WindowInsets(mTypeInsets, mTypeMaxInsets, mTypeVisible, 0,
                    mSystemInsetsConsumed, mStableInsetsConsumed, mFrameWidth, mFrameHeight);
            System.arraycopy(mBoundingRects, 0, w.mBoundingRects, 0, SIZE);
            System.arraycopy(mRoundedCorners, 0, w.mRoundedCorners, 0, 4);
            w.mPrivacyIndicatorBounds = mPrivacyIndicatorBounds;
            w.mDisplayShape = mDisplayShape;
            return w;
        }
        public android.view.WindowInsets.Builder setBoundingRects(int p0, java.util.List<android.graphics.Rect> p1) {
            for (int i = 0; i < SIZE; i++) {
                if ((p0 & (1 << i)) != 0) {
                    mBoundingRects[i] = new java.util.ArrayList<>(p1);
                }
            }
            return this;
        }
        public android.view.WindowInsets.Builder setBoundingRectsIgnoringVisibility(int p0, java.util.List<android.graphics.Rect> p1) {
            return setBoundingRects(p0, p1);
        }
        public android.view.WindowInsets.Builder setDisplayCutout(android.view.DisplayCutout p0) {
            // ponytail: no cutouts on desktop windows; DisplayCutout is a stub.
            return this;
        }
        public android.view.WindowInsets.Builder setDisplayShape(android.view.DisplayShape p0) {
            mDisplayShape = p0;
            return this;
        }
        public android.view.WindowInsets.Builder setFrame(int p0, int p1) {
            mFrameWidth = p0;
            mFrameHeight = p1;
            return this;
        }
        public android.view.WindowInsets.Builder setInsets(int p0, android.graphics.Insets p1) {
            for (int i = 0; i < SIZE; i++) {
                if ((p0 & (1 << i)) != 0) {
                    mTypeInsets[i] = p1;
                }
            }
            if ((p0 & Type.IME) != 0 && !Insets.NONE.equals(p1)) {
                // A keyboard that takes space shows (it is hidden by default here).
                mTypeVisible[Integer.numberOfTrailingZeros(Type.IME)] = true;
            }
            if ((p0 & SYSTEM_WINDOW_TYPES) != 0) {
                mSystemInsetsConsumed = false;
            }
            return this;
        }
        public android.view.WindowInsets.Builder setInsetsIgnoringVisibility(int p0, android.graphics.Insets p1) throws java.lang.IllegalArgumentException {
            if ((p0 & Type.IME) != 0) {
                throw new IllegalArgumentException("Maximum inset not available for IME");
            }
            for (int i = 0; i < SIZE; i++) {
                if ((p0 & (1 << i)) != 0) {
                    mTypeMaxInsets[i] = p1;
                }
            }
            mStableInsetsConsumed = false;
            return this;
        }
        @Deprecated public android.view.WindowInsets.Builder setMandatorySystemGestureInsets(android.graphics.Insets p0) {
            return setInsets(Type.MANDATORY_SYSTEM_GESTURES, p0);
        }
        public android.view.WindowInsets.Builder setPrivacyIndicatorBounds(android.graphics.Rect p0) {
            mPrivacyIndicatorBounds = p0;
            return this;
        }
        public android.view.WindowInsets.Builder setRoundedCorner(int p0, android.view.RoundedCorner p1) {
            mRoundedCorners[p0] = p1;
            return this;
        }
        @Deprecated public android.view.WindowInsets.Builder setStableInsets(android.graphics.Insets p0) {
            for (int i = 0; i < SIZE; i++) {
                if ((Type.systemBars() & (1 << i)) != 0) {
                    mTypeMaxInsets[i] = p0;
                }
            }
            mStableInsetsConsumed = false;
            return this;
        }
        @Deprecated public android.view.WindowInsets.Builder setSystemGestureInsets(android.graphics.Insets p0) {
            return setInsets(Type.SYSTEM_GESTURES, p0);
        }
        @Deprecated public android.view.WindowInsets.Builder setSystemWindowInsets(android.graphics.Insets p0) {
            mTypeInsets[0] = p0; // AOSP keeps legacy system window insets as status bars
            for (int i = 1; i < SIZE; i++) {
                if ((SYSTEM_WINDOW_TYPES & (1 << i)) != 0) {
                    mTypeInsets[i] = Insets.NONE;
                }
            }
            mSystemInsetsConsumed = false;
            return this;
        }
        @Deprecated public android.view.WindowInsets.Builder setTappableElementInsets(android.graphics.Insets p0) {
            return setInsets(Type.TAPPABLE_ELEMENT, p0);
        }
        public android.view.WindowInsets.Builder setVisible(int p0, boolean p1) {
            for (int i = 0; i < SIZE; i++) {
                if ((p0 & (1 << i)) != 0) {
                    mTypeVisible[i] = p1;
                }
            }
            return this;
        }
    }

    /** Sides of a window, for insets that apply only to some of them. */
    public static final class Side {
        public static final int BOTTOM = 8;
        public static final int LEFT = 1;
        public static final int RIGHT = 4;
        public static final int TOP = 2;

        Side() {
        }
        public static int all() {
            return LEFT | TOP | RIGHT | BOTTOM;
        }
    }

    /** Inset types; the bit values are AOSP's. */
    public static final class Type {
        static final int STATUS_BARS = 1;
        static final int NAVIGATION_BARS = 1 << 1;
        static final int CAPTION_BAR = 1 << 2;
        static final int IME = 1 << 3;
        static final int SYSTEM_GESTURES = 1 << 4;
        static final int MANDATORY_SYSTEM_GESTURES = 1 << 5;
        static final int TAPPABLE_ELEMENT = 1 << 6;
        static final int DISPLAY_CUTOUT = 1 << 7;
        static final int WINDOW_DECOR = 1 << 8;
        static final int SYSTEM_OVERLAYS = 1 << 9;
        static final int ALL = (1 << SIZE) - 1;

        Type() {
        }
        public static int captionBar() {
            return CAPTION_BAR;
        }
        public static int displayCutout() {
            return DISPLAY_CUTOUT;
        }
        public static int ime() {
            return IME;
        }
        public static int mandatorySystemGestures() {
            return MANDATORY_SYSTEM_GESTURES;
        }
        public static int navigationBars() {
            return NAVIGATION_BARS;
        }
        public static int statusBars() {
            return STATUS_BARS;
        }
        public static int systemBars() {
            return STATUS_BARS | NAVIGATION_BARS | CAPTION_BAR;
        }
        public static int systemGestures() {
            return SYSTEM_GESTURES;
        }
        public static int systemOverlays() {
            return SYSTEM_OVERLAYS;
        }
        public static int tappableElement() {
            return TAPPABLE_ELEMENT;
        }
    }
}
