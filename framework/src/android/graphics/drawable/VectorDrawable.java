/*
 * Copyright (C) 2014 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/VectorDrawable.java
// and libs/hwui/VectorDrawable.cpp @ android-15.0.0_r36

package android.graphics.drawable;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.drawable.VectorDrawableNodes.VClipPath;
import android.graphics.drawable.VectorDrawableNodes.VFullPath;
import android.graphics.drawable.VectorDrawableNodes.VGroup;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.util.FloatProperty;
import android.util.LayoutDirection;
import android.util.PathParser;
import android.util.Property;
import android.util.TypedValue;

import droiduin.graphics.DisplayList;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * A {@code <vector>} drawable: a tree of groups (transforms), clip paths and paths (fill and
 * stroke with solid colors, color state lists or {@code <gradient>}s, trims).
 *
 * <p>As in hwui, the tree is rasterized into a cached bitmap at the drawn size (the bounds
 * times the canvas scale, at most 2048 px a side), and a draw records one bitmap draw whose
 * paint applies the root alpha and the tint or color filter. In raster, replaying the paths of
 * a tinted 48 px Material icon took 10.5 us against 5.3 us for its tinted rendition, and a GPU
 * backend uploads a bitmap once while it would tessellate the paths every frame. The
 * renditions and their paint live in the shared constant state,
 * {@value VectorDrawableState#RENDITIONS} sizes at most, so icons repeated in a list share
 * one bitmap and one paint record; they are redrawn only when a color changes (a stateful
 * color list), never for tint, alpha or filters. Path data is parsed once per string
 * ({@link PathParser}); trims and group matrices are computed at inflation.
 *
 * <p>A rendition is never drawn over: a content change rasterizes a new bitmap, since recorded
 * frames (which the render thread may be replaying) still draw the old one. While an
 * {@link AnimatedVectorDrawable} animates the tree, the tree is drawn directly (its paths are
 * recorded): re-rasterizing every frame would cost the main thread a raster per frame and churn
 * bitmaps. Named groups, paths and the root are its animation targets; their animatable
 * attributes are {@link Property} objects ({@link VNode#getProperty}).
 *
 * <p>Themes resolve while inflating; {@code ?attr} references that no theme resolves are left
 * at their defaults.
 */
public class VectorDrawable extends Drawable {
    private static final int[] VECTOR_ATTRS = {
        android.R.attr.name,
        android.R.attr.tint,
        android.R.attr.height,
        android.R.attr.width,
        android.R.attr.alpha,
        android.R.attr.autoMirrored,
        android.R.attr.tintMode,
        android.R.attr.viewportWidth,
        android.R.attr.viewportHeight,
        android.R.attr.opticalInsetLeft,
        android.R.attr.opticalInsetTop,
        android.R.attr.opticalInsetRight,
        android.R.attr.opticalInsetBottom,
    };

    /** Records renditions; one per thread, reused. */
    private static final ThreadLocal<DisplayList> sRecorder =
            ThreadLocal.withInitial(DisplayList::new);

    private VectorDrawableState mVectorState;
    private boolean mMutated;
    private ColorFilter mColorFilter;
    /** Draws the rendition with {@link #mColorFilter}; created when one is set. */
    private Paint mFilterPaint;
    private final Matrix mTmpMatrix = new Matrix();
    private final float[] mTmpValues = new float[9];
    private final Rect mTmpRect = new Rect();

    /** While an AnimatedVectorDrawable animates this tree: drawn directly, not cached. */
    private boolean mAnimating;

    private int mTargetDensity;
    private int mDpiScaledWidth;
    private int mDpiScaledHeight;
    private Insets mDpiScaledInsets = Insets.NONE;
    private boolean mDpiScaledDirty = true;

    public VectorDrawable() {
        this(new VectorDrawableState(), null);
    }

    private VectorDrawable(VectorDrawableState state, Resources res) {
        mVectorState = state;
        updateLocalState(res);
    }

    private void updateLocalState(Resources res) {
        final int density = resolveDensity(res, mVectorState.mDensity);
        if (mTargetDensity != density) {
            mTargetDensity = density;
            mDpiScaledDirty = true;
        }
        updateTint();
    }

    /**
     * The tint filter for this drawable's state. It lives in the constant state: instances that
     * share it are in the same state, since a stateful tint mutates the drawable first.
     */
    private void updateTint() {
        final VectorDrawableState state = mVectorState;
        state.mTintFilter = updateTintFilter(state.mTintFilter, state.mTint, state.mTintMode);
    }

    // ---- drawing ----

    @Override
    public void draw(Canvas canvas) {
        final Rect b = getBounds();
        final int w = b.width();
        final int h = b.height();
        final VectorDrawableState state = mVectorState;
        final int alpha = (int) (state.mRootAlpha * 255);
        if (w <= 0 || h <= 0 || alpha <= 0 || state.mRootGroup == null) {
            return;
        }
        // The rendition follows the canvas scale unless it rotates or skews (hwui).
        final float[] v = mTmpValues;
        canvas.getMatrix(mTmpMatrix);
        mTmpMatrix.getValues(v);
        float sx = 1;
        float sy = 1;
        if (v[Matrix.MSKEW_X] == 0 && v[Matrix.MSKEW_Y] == 0) {
            sx = Math.abs(v[Matrix.MSCALE_X]);
            sy = Math.abs(v[Matrix.MSCALE_Y]);
        }
        final int rw = Math.min(VectorDrawableState.MAX_RENDITION, (int) (w * sx));
        final int rh = Math.min(VectorDrawableState.MAX_RENDITION, (int) (h * sy));
        if (rw <= 0 || rh <= 0) {
            return;
        }
        if (mAnimating) {
            drawTree(canvas, b, alpha);
            return;
        }
        final Bitmap rendition = state.rendition(rw, rh);
        // Color filters override tint filters (AOSP). Without one, every instance of the state
        // draws with the state's paint, so icons repeated in a list share one paint record.
        final ColorFilter filter;
        final Paint p;
        if (mColorFilter != null) {
            filter = mColorFilter;
            if (mFilterPaint == null) {
                mFilterPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
            }
            p = mFilterPaint;
        } else {
            filter = state.mTintFilter;
            p = state.mPaint;
        }
        if (p.getAlpha() != alpha) {
            p.setAlpha(alpha);
        }
        if (p.getColorFilter() != filter) {
            p.setColorFilter(filter);
        }
        if (isAutoMirrored() && getLayoutDirection() == LayoutDirection.RTL) {
            final int save = canvas.save();
            canvas.translate(b.right, b.top);
            canvas.scale(-1f, 1f);
            mTmpRect.set(0, 0, w, h);
            canvas.drawBitmap(rendition, null, mTmpRect, p);
            canvas.restoreToCount(save);
        } else {
            canvas.drawBitmap(rendition, null, b, p);
        }
    }

    /**
     * Draws the tree into {@code canvas} at {@code b}: a layer applies the root alpha and the
     * tint or color filter, as the rendition's paint does.
     */
    private void drawTree(Canvas canvas, Rect b, int alpha) {
        final VectorDrawableState state = mVectorState;
        final ColorFilter filter = mColorFilter != null ? mColorFilter : state.mTintFilter;
        final int save = canvas.save();
        if (alpha < 255 || filter != null) {
            final Paint p = state.mPaint;
            p.setAlpha(alpha);
            p.setColorFilter(filter);
            canvas.saveLayer(b.left, b.top, b.right, b.bottom, p);
        }
        canvas.clipRect(b);
        if (isAutoMirrored() && getLayoutDirection() == LayoutDirection.RTL) {
            canvas.translate(b.right, b.top);
            canvas.scale(-1f, 1f);
        } else {
            canvas.translate(b.left, b.top);
        }
        canvas.scale(b.width() / state.mViewportWidth, b.height() / state.mViewportHeight);
        state.mRootGroup.prepare();
        state.mRootGroup.drawChildren(canvas);
        canvas.restoreToCount(save);
    }

    /**
     * Set by AnimatedVectorDrawable while its animators run. When the animation stops, the
     * cached renditions are redrawn with the final values.
     */
    void setAnimating(boolean animating) {
        if (mAnimating && !animating) {
            mVectorState.mContent++;
        }
        mAnimating = animating;
    }

    /** The node named {@code name} (or the state, for the root's name), or null. */
    Object getTargetByName(String name) {
        return mVectorState.getTargetByName(name);
    }

    // ---- alpha, filters, tint, state ----

    @Override
    public int getAlpha() {
        return (int) (mVectorState.mRootAlpha * 255);
    }

    @Override
    public void setAlpha(int alpha) {
        final float a = alpha / 255f;
        if (mVectorState.mRootAlpha != a) {
            mVectorState.mRootAlpha = a;
            invalidateSelf();
        }
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        mColorFilter = colorFilter;
        invalidateSelf();
    }

    @Override
    public ColorFilter getColorFilter() {
        return mColorFilter;
    }

    @Override
    public void setTintList(ColorStateList tint) {
        if (mVectorState.mTint != tint) {
            mVectorState.mTint = tint;
            updateTint();
            invalidateSelf();
        }
    }

    @Override
    public void setTintBlendMode(android.graphics.BlendMode blendMode) {
        final PorterDuff.Mode mode = porterDuff(blendMode);
        if (mVectorState.mTintMode != mode) {
            mVectorState.mTintMode = mode;
            updateTint();
            invalidateSelf();
        }
    }

    @Override
    public boolean isStateful() {
        return mVectorState.isStateful();
    }

    @Override
    protected boolean onStateChange(int[] stateSet) {
        // A stateful tree is mutated so the state change does not reach shared instances.
        if (isStateful()) {
            mutate();
        }
        final VectorDrawableState state = mVectorState;
        boolean changed = state.mRootGroup != null && state.mRootGroup.onStateChange(stateSet);
        if (changed) {
            state.mContent++;
        }
        if (state.mTint != null && state.mTintMode != null) {
            updateTint();
            changed = true;
        }
        return changed;
    }

    @Override
    public void setAutoMirrored(boolean mirrored) {
        if (mVectorState.mAutoMirrored != mirrored) {
            mVectorState.mAutoMirrored = mirrored;
            invalidateSelf();
        }
    }

    @Override
    public boolean isAutoMirrored() {
        return mVectorState.mAutoMirrored;
    }

    @Override
    public int getOpacity() {
        return getAlpha() == 0 ? PixelFormat.TRANSPARENT : PixelFormat.TRANSLUCENT;
    }

    // ---- size ----

    @Override
    public int getIntrinsicWidth() {
        if (mDpiScaledDirty) {
            computeVectorSize();
        }
        return mDpiScaledWidth;
    }

    @Override
    public int getIntrinsicHeight() {
        if (mDpiScaledDirty) {
            computeVectorSize();
        }
        return mDpiScaledHeight;
    }

    @Override
    public Insets getOpticalInsets() {
        if (mDpiScaledDirty) {
            computeVectorSize();
        }
        return mDpiScaledInsets;
    }

    /** Sizes at the inflation density scaled to the target density (AOSP). */
    private void computeVectorSize() {
        final VectorDrawableState state = mVectorState;
        final Insets insets = state.mOpticalInsets;
        final int source = state.mDensity;
        final int target = mTargetDensity;
        if (target != source) {
            mDpiScaledWidth = scaleFromDensity(state.mBaseWidth, source, target, true);
            mDpiScaledHeight = scaleFromDensity(state.mBaseHeight, source, target, true);
            mDpiScaledInsets = Insets.of(scaleFromDensity(insets.left, source, target, false),
                    scaleFromDensity(insets.top, source, target, false),
                    scaleFromDensity(insets.right, source, target, false),
                    scaleFromDensity(insets.bottom, source, target, false));
        } else {
            mDpiScaledWidth = state.mBaseWidth;
            mDpiScaledHeight = state.mBaseHeight;
            mDpiScaledInsets = insets;
        }
        mDpiScaledDirty = false;
    }

    /** AOSP {@code Drawable.scaleFromDensity}. */
    private static int scaleFromDensity(int pixels, int sourceDensity, int targetDensity,
            boolean isSize) {
        if (pixels == 0 || sourceDensity == targetDensity) {
            return pixels;
        }
        final float result = pixels * targetDensity / (float) sourceDensity;
        if (!isSize) {
            return (int) result;
        }
        final int rounded = Math.round(result);
        if (rounded != 0) {
            return rounded;
        }
        return pixels > 0 ? 1 : -1;
    }

    // ---- state sharing ----

    @Override
    public Drawable mutate() {
        if (!mMutated && super.mutate() == this) {
            mVectorState = new VectorDrawableState(mVectorState);
            mVectorState.mDrawable = this;
            mMutated = true;
        }
        return this;
    }

    @Override
    public ConstantState getConstantState() {
        mVectorState.mChangingConfigurations = getChangingConfigurations();
        return mVectorState;
    }

    @Override
    public int getChangingConfigurations() {
        return super.getChangingConfigurations() | mVectorState.mChangingConfigurations;
    }

    // ---- inflation ----

    @Override
    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        final VectorDrawableState state = mVectorState;
        state.mRootGroup = new VGroup();
        state.mContent++;
        state.mDensity = resolveDensity(r, 0);

        final TypedArray a = obtainAttributes(r, theme, attrs, VECTOR_ATTRS);
        try {
            updateStateFromTypedArray(a);
        } finally {
            a.recycle();
        }
        mDpiScaledDirty = true;
        inflateChildElements(r, parser, attrs, theme);
        updateLocalState(r);
    }

    private void updateStateFromTypedArray(TypedArray a) throws XmlPullParserException {
        final VectorDrawableState state = mVectorState;
        state.mChangingConfigurations |= a.getChangingConfigurations();
        final String name = a.getString(0);
        if (name != null) {
            state.mRootName = name;
        }
        final int tintMode = a.getInt(6, -1);
        if (tintMode != -1) {
            state.mTintMode = parseTintMode(tintMode, PorterDuff.Mode.SRC_IN);
        }
        final ColorStateList tint = colorStateList(a, 1);
        if (tint != null) {
            state.mTint = tint;
        }
        state.mAutoMirrored = a.getBoolean(5, state.mAutoMirrored);
        state.mViewportWidth = a.getFloat(7, state.mViewportWidth);
        state.mViewportHeight = a.getFloat(8, state.mViewportHeight);
        if (state.mViewportWidth <= 0) {
            throw new XmlPullParserException(a.getPositionDescription()
                    + "<vector> tag requires viewportWidth > 0");
        } else if (state.mViewportHeight <= 0) {
            throw new XmlPullParserException(a.getPositionDescription()
                    + "<vector> tag requires viewportHeight > 0");
        }
        state.mBaseWidth = a.getDimensionPixelSize(3, state.mBaseWidth);
        state.mBaseHeight = a.getDimensionPixelSize(2, state.mBaseHeight);
        if (state.mBaseWidth <= 0) {
            throw new XmlPullParserException(a.getPositionDescription()
                    + "<vector> tag requires width > 0");
        } else if (state.mBaseHeight <= 0) {
            throw new XmlPullParserException(a.getPositionDescription()
                    + "<vector> tag requires height > 0");
        }
        final Insets i = state.mOpticalInsets;
        state.mOpticalInsets = Insets.of(a.getDimensionPixelOffset(9, i.left),
                a.getDimensionPixelOffset(10, i.top), a.getDimensionPixelOffset(11, i.right),
                a.getDimensionPixelOffset(12, i.bottom));
        state.mRootAlpha = a.getFloat(4, state.mRootAlpha);
    }

    private void inflateChildElements(Resources res, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        final VectorDrawableState state = mVectorState;
        boolean noPathTag = true;
        // The top of the stack is the current group.
        final ArrayList<VGroup> groups = new ArrayList<>();
        groups.add(state.mRootGroup);
        int eventType = parser.getEventType();
        final int innerDepth = parser.getDepth() + 1;
        while (eventType != XmlPullParser.END_DOCUMENT
                && (parser.getDepth() >= innerDepth || eventType != XmlPullParser.END_TAG)) {
            if (eventType == XmlPullParser.START_TAG) {
                final String tagName = parser.getName();
                final VGroup current = groups.get(groups.size() - 1);
                if ("path".equals(tagName)) {
                    final VFullPath path = new VFullPath();
                    path.inflate(res, attrs, theme);
                    current.mChildren.add(path);
                    noPathTag = false;
                    state.mChangingConfigurations |= path.mChangingConfigurations;
                } else if ("clip-path".equals(tagName)) {
                    final VClipPath path = new VClipPath();
                    path.inflate(res, attrs, theme);
                    current.mChildren.add(path);
                    current.mHasClip = true;
                } else if ("group".equals(tagName)) {
                    final VGroup group = new VGroup();
                    group.inflate(res, attrs, theme);
                    current.mChildren.add(group);
                    groups.add(group);
                    state.mChangingConfigurations |= group.mChangingConfigurations;
                }
            } else if (eventType == XmlPullParser.END_TAG && "group".equals(parser.getName())) {
                groups.remove(groups.size() - 1);
            }
            eventType = parser.next();
        }
        if (noPathTag) {
            throw new XmlPullParserException("no path defined");
        }
    }

    /** A color state list attribute, or null when unset or an unresolved theme attribute. */
    private static ColorStateList colorStateList(TypedArray a, int index) {
        final TypedValue v = a.peekValue(index);
        if (v == null || v.type == TypedValue.TYPE_ATTRIBUTE) {
            return null;
        }
        return a.getColorStateList(index);
    }

    // ---- the tree ----

    /**
     * A tree node. Copies share immutable data (parsed paths, shaders, color lists). Named
     * nodes are AnimatedVectorDrawable targets: their animatable attributes have setters and
     * {@link Property} objects ({@link #getProperty}), which animators use instead of
     * reflection. The node kinds are in {@link VectorDrawableNodes}.
     */
    abstract static class VNode {
        int mChangingConfigurations;
        String mName;
        /** The state whose targets include this node, told when an animator changes it. */
        VectorDrawableState mOwner;

        abstract VNode copy();

        /** The animatable property {@code name} of this node, or null. */
        Property getProperty(String name) {
            return null;
        }

        /** Adds this node and its named descendants to {@code targets} of {@code owner}. */
        void collectTargets(HashMap<String, Object> targets, VectorDrawableState owner) {
            if (mName != null) {
                targets.put(mName, this);
                mOwner = owner;
            }
        }

        /** An animatable attribute changed: renditions are stale and the drawable redraws. */
        final void changed() {
            if (mOwner != null) {
                mOwner.onTreeChanged(true);
            }
        }

        abstract boolean isStateful();

        abstract boolean onStateChange(int[] state);

        /** Updates the paints from the current colors. */
        abstract void prepare();

        abstract void draw(Canvas canvas);
    }

    /** Replays {@code size} bytes of ops over the pixels of bitmap {@code bitmap}. */
    private static native void nRasterize(ByteBuffer ops, int size, long bitmap);

    static final class VectorDrawableState extends ConstantState {
        int mChangingConfigurations;
        ColorStateList mTint;
        PorterDuff.Mode mTintMode = DEFAULT_TINT_MODE;
        boolean mAutoMirrored;
        int mBaseWidth;
        int mBaseHeight;
        float mViewportWidth;
        float mViewportHeight;
        Insets mOpticalInsets = Insets.NONE;
        int mDensity = DisplayMetrics.DENSITY_DEFAULT;
        float mRootAlpha = 1f;
        VGroup mRootGroup;
        String mRootName;
        /** Named nodes (and the root name to this state): AnimatedVectorDrawable targets. */
        HashMap<String, Object> mTargets;

        PorterDuffColorFilter mTintFilter;
        /** Draws the renditions: bilinear (as hwui), root alpha, tint filter. */
        final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        /** Bumped when the tree's colors change, so renditions redraw. */
        int mContent;
        /**
         * The drawable that mutated into this state, so owns it alone; null while shared.
         * Animated nodes invalidate it ({@link #onTreeChanged}).
         */
        VectorDrawable mDrawable;
        /** Cached renditions by size, least recently used replaced first. */
        static final int RENDITIONS = 2;
        static final int MAX_RENDITION = 2048;
        private final Bitmap[] mRenditions = new Bitmap[RENDITIONS];
        private final int[] mRenditionContent = new int[RENDITIONS];
        private final long[] mRenditionUse = new long[RENDITIONS];
        private long mUses;

        VectorDrawableState() {}

        VectorDrawableState(VectorDrawableState copy) {
            mChangingConfigurations = copy.mChangingConfigurations;
            mTint = copy.mTint;
            mTintMode = copy.mTintMode;
            mTintFilter = copy.mTintFilter;
            mAutoMirrored = copy.mAutoMirrored;
            mBaseWidth = copy.mBaseWidth;
            mBaseHeight = copy.mBaseHeight;
            mViewportWidth = copy.mViewportWidth;
            mViewportHeight = copy.mViewportHeight;
            mOpticalInsets = copy.mOpticalInsets;
            mDensity = copy.mDensity;
            mRootAlpha = copy.mRootAlpha;
            mRootGroup = copy.mRootGroup != null ? new VGroup(copy.mRootGroup) : null;
            mRootName = copy.mRootName;
        }

        /** AOSP {@code VectorDrawableState} root {@code alpha} (0 to 1), animatable. */
        static final Property<VectorDrawableState, Float> ALPHA =
                new FloatProperty<VectorDrawableState>("alpha") {
                    @Override
                    public void setValue(VectorDrawableState state, float value) {
                        state.setAlpha(value);
                    }

                    @Override
                    public Float get(VectorDrawableState state) {
                        return state.getAlpha();
                    }
                };

        Property getProperty(String name) {
            return "alpha".equals(name) ? ALPHA : null;
        }

        float getAlpha() {
            return mRootAlpha;
        }

        void setAlpha(float alpha) {
            if (mRootAlpha != alpha) {
                mRootAlpha = alpha;
                onTreeChanged(false);
            }
        }

        /**
         * An animator changed the tree ({@code content}: more than the root alpha): the
         * renditions are stale and the owning drawable redraws. Unchanged values never get
         * here, so an animation invalidates only on the frames that change something.
         */
        void onTreeChanged(boolean content) {
            if (content) {
                mContent++;
            }
            if (mDrawable != null) {
                mDrawable.invalidateSelf();
            }
        }

        /** The node named {@code name}, this state for the root name, or null. */
        Object getTargetByName(String name) {
            if (mTargets == null) {
                mTargets = new HashMap<>();
                if (mRootGroup != null) {
                    mRootGroup.collectTargets(mTargets, this);
                }
                if (mRootName != null) {
                    mTargets.put(mRootName, this);
                }
            }
            return mTargets.get(name);
        }

        boolean isStateful() {
            return (mTint != null && mTint.isStateful())
                    || (mRootGroup != null && mRootGroup.isStateful());
        }

        /** The tree rasterized at {@code w x h}, from the cache when current. */
        Bitmap rendition(int w, int h) {
            int slot = -1;
            for (int i = 0; i < RENDITIONS; i++) {
                final Bitmap b = mRenditions[i];
                if (b != null && b.getWidth() == w && b.getHeight() == h) {
                    slot = i;
                    break;
                }
            }
            if (slot < 0) {
                slot = 0;
                for (int i = 1; i < RENDITIONS; i++) {
                    if (mRenditionUse[i] < mRenditionUse[slot]) {
                        slot = i;
                    }
                }
            } else if (mRenditionContent[slot] == mContent) {
                mRenditionUse[slot] = ++mUses;
                return mRenditions[slot];
            }
            // A new bitmap, never drawn over: a recorded frame (which the render thread may be
            // replaying) can still draw the replaced one, which is left to the GC.
            final Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            mRenditions[slot] = b;
            rasterize(b, w, h);
            mRenditionContent[slot] = mContent;
            mRenditionUse[slot] = ++mUses;
            return b;
        }

        /** hwui {@code Tree::updateBitmapCache}: the viewport scaled onto the bitmap. */
        private void rasterize(Bitmap b, int w, int h) {
            final DisplayList dl = sRecorder.get();
            final Canvas c = dl.beginRecording(w, h);
            c.scale(w / mViewportWidth, h / mViewportHeight);
            mRootGroup.prepare();
            mRootGroup.drawChildren(c);
            dl.endRecording();
            synchronized (DisplayList.HANDLE_LOCK) {
                nRasterize(dl.buffer(), dl.size(), b.nativeHandle());
            }
        }

        @Override
        public Drawable newDrawable() {
            return new VectorDrawable(this, null);
        }

        @Override
        public Drawable newDrawable(Resources res) {
            return new VectorDrawable(this, res);
        }

        @Override
        public int getChangingConfigurations() {
            return mChangingConfigurations;
        }
    }
}
