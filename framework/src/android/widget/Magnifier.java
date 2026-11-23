package android.widget;

/**
 * The magnifier Android shows over text while a finger drags a selection handle. Desktop
 * selection is made with a pointer that does not cover the text, so the magnifier never
 * shows: {@link #show} and {@link #update} do nothing and {@link #getPosition} stays null, as
 * for a dismissed one. Its configuration is kept and read back (AOSP defaults otherwise).
 */
public final class Magnifier {
    public static final int SOURCE_BOUND_MAX_IN_SURFACE = 0;
    public static final int SOURCE_BOUND_MAX_VISIBLE = 1;

    private final int mWidth;
    private final int mHeight;
    private float mZoom;
    private final float mElevation;
    private final float mCornerRadius;
    private final android.graphics.drawable.Drawable mOverlay;
    private final int mHorizontalOffset;
    private final int mVerticalOffset;
    private final boolean mClippingEnabled;

    @Deprecated public Magnifier(android.view.View p0) {
        this(new Builder(p0));
    }

    private Magnifier(Builder b) {
        mWidth = b.mWidth;
        mHeight = b.mHeight;
        mZoom = b.mZoom;
        mElevation = b.mElevation;
        mCornerRadius = b.mCornerRadius;
        mOverlay = b.mOverlay;
        mHorizontalOffset = b.mHorizontalOffset;
        mVerticalOffset = b.mVerticalOffset;
        mClippingEnabled = b.mClippingEnabled;
    }

    public void dismiss() {
    }
    public float getCornerRadius() {
        return mCornerRadius;
    }
    public int getDefaultHorizontalSourceToMagnifierOffset() {
        return mHorizontalOffset;
    }
    public int getDefaultVerticalSourceToMagnifierOffset() {
        return mVerticalOffset;
    }
    public float getElevation() {
        return mElevation;
    }
    public int getHeight() {
        return mHeight;
    }
    public android.graphics.drawable.Drawable getOverlay() {
        return mOverlay;
    }
    /** Null: never showing. */
    public android.graphics.Point getPosition() {
        return null;
    }
    public int getSourceHeight() {
        return Math.round(mHeight / mZoom);
    }
    /** Null: never showing. */
    public android.graphics.Point getSourcePosition() {
        return null;
    }
    public int getSourceWidth() {
        return Math.round(mWidth / mZoom);
    }
    public int getWidth() {
        return mWidth;
    }
    public float getZoom() {
        return mZoom;
    }
    public boolean isClippingEnabled() {
        return mClippingEnabled;
    }
    public void setZoom(float p0) {
        if (p0 <= 0) {
            throw new IllegalArgumentException("Zoom should be positive");
        }
        mZoom = p0;
    }
    /** No-op: the magnifier never shows on the desktop. */
    public void show(float p0, float p1) {
    }
    /** No-op: the magnifier never shows on the desktop. */
    public void show(float p0, float p1, float p2, float p3) {
    }
    public void update() {
    }

    public static final class Builder {
        private int mWidth;
        private int mHeight;
        private float mZoom = 1.25f;
        private float mElevation;
        private float mCornerRadius;
        private android.graphics.drawable.Drawable mOverlay;
        private int mHorizontalOffset;
        private int mVerticalOffset;
        private boolean mClippingEnabled = true;

        /** AOSP's defaults: 100x48dp, zoom 1.25, 4dp elevation, 2dp corners, 42dp above. */
        public Builder(android.view.View p0) {
            final float density = p0.getResources().getDisplayMetrics().density;
            mWidth = Math.round(100 * density);
            mHeight = Math.round(48 * density);
            mElevation = 4 * density;
            mCornerRadius = 2 * density;
            mVerticalOffset = Math.round(-42 * density);
        }
        public android.widget.Magnifier build() {
            return new Magnifier(this);
        }
        public android.widget.Magnifier.Builder setClippingEnabled(boolean p0) {
            mClippingEnabled = p0;
            return this;
        }
        public android.widget.Magnifier.Builder setCornerRadius(float p0) {
            mCornerRadius = p0;
            return this;
        }
        public android.widget.Magnifier.Builder setDefaultSourceToMagnifierOffset(int p0, int p1) {
            mHorizontalOffset = p0;
            mVerticalOffset = p1;
            return this;
        }
        public android.widget.Magnifier.Builder setElevation(float p0) {
            mElevation = p0;
            return this;
        }
        public android.widget.Magnifier.Builder setInitialZoom(float p0) {
            if (p0 <= 0) {
                throw new IllegalArgumentException("Zoom should be positive");
            }
            mZoom = p0;
            return this;
        }
        public android.widget.Magnifier.Builder setOverlay(android.graphics.drawable.Drawable p0) {
            mOverlay = p0;
            return this;
        }
        public android.widget.Magnifier.Builder setSize(int p0, int p1) {
            if (p0 <= 0 || p1 <= 0) {
                throw new IllegalArgumentException("Width and height should be positive");
            }
            mWidth = p0;
            mHeight = p1;
            return this;
        }
        /** Ignored: nothing is ever copied. */
        public android.widget.Magnifier.Builder setSourceBounds(int p0, int p1, int p2, int p3) {
            return this;
        }
    }
}
