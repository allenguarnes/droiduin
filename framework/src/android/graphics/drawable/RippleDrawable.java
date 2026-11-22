/*
 * Copyright (C) 2013 The Android Open Source Project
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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/RippleDrawable.java @ android-15.0.0_r36

package android.graphics.drawable;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.TimeInterpolator;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.util.FloatProperty;
import android.view.animation.AnimationUtils;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * {@code <ripple>}: the content layers, then AOSP's solid-style ripple: a press grows a circle
 * from the hotspot ({@code drawableHotspotChanged}) towards the center while it fades in
 * ({@link RippleForeground}), a release fades it out, and focus or hover fade in a background
 * circle ({@link RippleBackground}), all with AOSP's timings, run by property animators on the
 * frame clock. Ripples are clipped to the bounds; a translucent mask (the
 * {@code android:id/mask} layer, else the content) keeps only the ripple pixels where the mask
 * draws, through a layer. Without layers the ripple is unbounded (a circle of
 * {@code android:radius} or half the hotspot bounds' diagonal). The patterned (sparkle) style
 * is not implemented.
 */
public class RippleDrawable extends LayerDrawable {
    public static final int RADIUS_AUTO = -1;

    private static final int[] ATTRS = {android.R.attr.color, android.R.attr.radius};
    /** The most ripples exiting at once (AOSP). */
    private static final int MAX_RIPPLES = 10;

    private RippleState mState;
    /** The hotspot bounds: the drawable bounds unless overridden. */
    private final Rect mHotspotBounds = new Rect();
    private boolean mOverrideBounds;
    /** The hotspot set before the ripple starts. */
    private boolean mHasPending;
    private float mPendingX;
    private float mPendingY;
    /** The press ripple, and released ones still fading out. */
    private RippleForeground mRipple;
    private RippleForeground[] mExitingRipples;
    private int mExitingRipplesCount;
    private boolean mRippleActive;
    /** The focus/hover background, created when first needed. */
    private RippleBackground mBackground;
    private Paint mRipplePaint;
    /** Composites a mask layer onto the ripple layer, keeping ripple pixels under the mask. */
    private Paint mMaskPaint;
    private int mDensity;

    RippleDrawable() {
        this(null, null);
    }

    public RippleDrawable(ColorStateList color, Drawable content, Drawable mask) {
        this(null, null);
        if (color == null) {
            throw new IllegalArgumentException("RippleDrawable requires a non-null color");
        }
        if (content != null) {
            addLayer(content);
        }
        if (mask != null) {
            setId(addLayer(mask), android.R.id.mask);
        }
        setColor(color);
        ensurePadding();
        refreshPadding();
    }

    private RippleDrawable(RippleState state, Resources res) {
        super(state, res);
        mState = (RippleState) mLayerState;
        mDensity = resolveDensity(res, 0);
    }

    @Override
    LayerState createConstantState(LayerState state, Resources res) {
        return new RippleState(state, this, res);
    }

    @Override
    public void inflate(Resources r, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        final TypedArray a = obtainAttributes(r, theme, attrs, ATTRS);
        final ColorStateList color = a.getColorStateList(0);
        if (color != null) {
            mState.mColor = color;
        }
        mState.mMaxRadius = a.getDimensionPixelSize(1, mState.mMaxRadius);
        mState.mChangingConfigurations |= a.getChangingConfigurations();
        a.recycle();
        mDensity = resolveDensity(r, 0);
        super.inflate(r, parser, attrs, theme);
    }

    public void setColor(ColorStateList color) {
        if (color == null) {
            throw new IllegalArgumentException("color cannot be null");
        }
        mState.mColor = color;
        invalidateSelf();
    }

    public void setEffectColor(ColorStateList color) {
        if (color == null) {
            throw new IllegalArgumentException("color cannot be null");
        }
        mState.mEffectColor = color;
        invalidateSelf();
    }

    public ColorStateList getEffectColor() {
        return mState.mEffectColor;
    }

    public void setRadius(int radius) {
        mState.mMaxRadius = radius;
        invalidateSelf();
    }

    public int getRadius() {
        return mState.mMaxRadius;
    }

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    public boolean hasFocusStateSpecified() {
        return true;
    }

    @Override
    public boolean isProjected() {
        return getNumberOfLayers() == 0;
    }

    /** The first non-mask layer with a non-empty outline (AOSP). */
    @Override
    public void getOutline(android.graphics.Outline outline) {
        final int n = getNumberOfLayers();
        for (int i = 0; i < n; i++) {
            if (getId(i) != android.R.id.mask) {
                getDrawable(i).getOutline(outline);
                if (!outline.isEmpty()) {
                    return;
                }
            }
        }
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    private boolean isBounded() {
        return getNumberOfLayers() > 0;
    }

    // ---- state and hotspot (AOSP) ----

    @Override
    protected boolean onStateChange(int[] stateSet) {
        final boolean changed = super.onStateChange(stateSet);
        boolean enabled = false;
        boolean pressed = false;
        boolean focused = false;
        boolean hovered = false;
        for (int state : stateSet) {
            if (state == android.R.attr.state_enabled) {
                enabled = true;
            } else if (state == android.R.attr.state_focused) {
                focused = true;
            } else if (state == android.R.attr.state_pressed) {
                pressed = true;
            } else if (state == android.R.attr.state_hovered) {
                hovered = true;
            }
        }
        setRippleActive(enabled && pressed);
        setBackgroundActive(hovered, focused, pressed);
        return changed;
    }

    private void setRippleActive(boolean active) {
        if (mRippleActive != active) {
            mRippleActive = active;
            if (active) {
                tryRippleEnter();
            } else {
                tryRippleExit();
            }
        }
    }

    private void setBackgroundActive(boolean hovered, boolean focused, boolean pressed) {
        if (mBackground == null && (hovered || focused)) {
            mBackground = new RippleBackground(this, mHotspotBounds);
            mBackground.setup(mState.mMaxRadius, mDensity);
        }
        if (mBackground != null) {
            mBackground.setState(focused, hovered, pressed);
        }
    }

    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        final boolean changed = super.setVisible(visible, restart);
        if (!visible) {
            clearHotspots();
        } else if (changed) {
            // A drawable that was invisible may have missed state changes.
            if (mRippleActive) {
                tryRippleEnter();
            }
            jumpToCurrentState();
        }
        return changed;
    }

    @Override
    public void jumpToCurrentState() {
        super.jumpToCurrentState();
        if (mRipple != null) {
            mRipple.end();
        }
        if (mBackground != null) {
            mBackground.jumpToFinal();
        }
        cancelExitingRipples();
    }

    private void cancelExitingRipples() {
        final int count = mExitingRipplesCount;
        final RippleForeground[] ripples = mExitingRipples;
        for (int i = 0; i < count; i++) {
            ripples[i].end();
        }
        if (ripples != null) {
            Arrays.fill(ripples, 0, count, null);
        }
        mExitingRipplesCount = 0;
        // Always draw an additional "clean" frame after canceling animations.
        invalidateSelf();
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        if (!mOverrideBounds) {
            mHotspotBounds.set(bounds);
            onHotspotBoundsChanged();
        }
        final int count = mExitingRipplesCount;
        for (int i = 0; i < count; i++) {
            mExitingRipples[i].onBoundsChange();
        }
        if (mBackground != null) {
            mBackground.onBoundsChange();
        }
        if (mRipple != null) {
            mRipple.onBoundsChange();
        }
    }

    @Override
    public void setHotspot(float x, float y) {
        mPendingX = x;
        mPendingY = y;
        if (mRipple == null || mBackground == null) {
            mHasPending = true;
        }
        if (mRipple != null) {
            mRipple.move(x, y);
        }
    }

    @Override
    public void setHotspotBounds(int left, int top, int right, int bottom) {
        mOverrideBounds = true;
        mHotspotBounds.set(left, top, right, bottom);
        onHotspotBoundsChanged();
    }

    @Override
    public void getHotspotBounds(Rect outRect) {
        outRect.set(mHotspotBounds);
    }

    private void onHotspotBoundsChanged() {
        final int count = mExitingRipplesCount;
        for (int i = 0; i < count; i++) {
            mExitingRipples[i].onHotspotBoundsChanged();
        }
        if (mRipple != null) {
            mRipple.onHotspotBoundsChanged();
        }
        if (mBackground != null) {
            mBackground.onHotspotBoundsChanged();
        }
    }

    private void tryRippleEnter() {
        if (mExitingRipplesCount >= MAX_RIPPLES) {
            return;
        }
        if (mRipple == null) {
            final float x;
            final float y;
            if (mHasPending) {
                mHasPending = false;
                x = mPendingX;
                y = mPendingY;
            } else {
                x = mHotspotBounds.exactCenterX();
                y = mHotspotBounds.exactCenterY();
            }
            mRipple = new RippleForeground(this, mHotspotBounds, x, y);
        }
        mRipple.setup(mState.mMaxRadius, mDensity);
        mRipple.enter();
    }

    private void tryRippleExit() {
        if (mRipple != null) {
            if (mExitingRipples == null) {
                mExitingRipples = new RippleForeground[MAX_RIPPLES];
            }
            mExitingRipples[mExitingRipplesCount++] = mRipple;
            mRipple.exit();
            mRipple = null;
        }
    }

    private void clearHotspots() {
        if (mRipple != null) {
            mRipple.end();
            mRipple = null;
            mRippleActive = false;
        }
        if (mBackground != null) {
            mBackground.setState(false, false, false);
        }
        cancelExitingRipples();
    }

    // ---- drawing ----

    @Override
    public void draw(Canvas canvas) {
        pruneRipples();
        final Rect bounds = getBounds();
        final int saveCount = canvas.save();
        if (isBounded()) {
            canvas.clipRect(bounds);
        }
        final int maskIndex = findIndexByLayerId(android.R.id.mask);
        final int n = getNumberOfLayers();
        for (int i = 0; i < n; i++) {
            final Drawable dr = getDrawable(i);
            if (i != maskIndex && dr != null) {
                dr.draw(canvas);
            }
        }
        drawBackgroundAndRipples(canvas, maskIndex);
        canvas.restoreToCount(saveCount);
    }

    private void pruneRipples() {
        int remaining = 0;
        final RippleForeground[] ripples = mExitingRipples;
        final int count = mExitingRipplesCount;
        for (int i = 0; i < count; i++) {
            if (!ripples[i].hasFinishedExit()) {
                ripples[remaining++] = ripples[i];
            }
        }
        for (int i = remaining; i < count; i++) {
            ripples[i] = null;
        }
        mExitingRipplesCount = remaining;
    }

    /**
     * The mask the ripples are kept under: the mask layer, else the content when it is not
     * opaque (opaque content needs only the clip), as AOSP {@code getMaskType}; or -1 for none,
     * or -2 for all the content layers.
     */
    private int maskLayer(int maskIndex) {
        if (maskIndex >= 0) {
            final Drawable mask = getDrawable(maskIndex);
            return mask != null && mask.getOpacity() != PixelFormat.OPAQUE ? maskIndex : -1;
        }
        final int n = getNumberOfLayers();
        for (int i = 0; i < n; i++) {
            final Drawable dr = getDrawable(i);
            if (dr != null && dr.getOpacity() != PixelFormat.OPAQUE) {
                return -2;
            }
        }
        return -1;
    }

    private void drawBackgroundAndRipples(Canvas canvas, int maskIndex) {
        final RippleForeground active = mRipple;
        final RippleBackground background = mBackground;
        final int count = mExitingRipplesCount;
        if (active == null && count <= 0 && (background == null || !background.isVisible())) {
            return;
        }
        final Rect b = getBounds();
        final int mask = isBounded() ? maskLayer(maskIndex) : -1;
        final int layer = mask != -1 ? canvas.saveLayer(b.left, b.top, b.right, b.bottom, null)
                : -1;
        final float x = mHotspotBounds.exactCenterX();
        final float y = mHotspotBounds.exactCenterY();
        canvas.translate(x, y);
        final Paint p = updateRipplePaint();
        if (background != null && background.isVisible()) {
            background.draw(canvas, p);
        }
        for (int i = 0; i < count; i++) {
            mExitingRipples[i].draw(canvas, p);
        }
        if (active != null) {
            active.draw(canvas, p);
        }
        canvas.translate(-x, -y);
        if (layer != -1) {
            // Keep the ripple pixels under the mask: the mask in a layer composited DST_IN.
            if (mMaskPaint == null) {
                mMaskPaint = new Paint();
                mMaskPaint.setBlendMode(BlendMode.DST_IN);
            }
            canvas.saveLayer(b.left, b.top, b.right, b.bottom, mMaskPaint);
            if (mask >= 0) {
                getDrawable(mask).draw(canvas);
            } else {
                for (int i = 0, n = getNumberOfLayers(); i < n; i++) {
                    final Drawable dr = getDrawable(i);
                    if (i != maskIndex && dr != null) {
                        dr.draw(canvas);
                    }
                }
            }
            canvas.restoreToCount(layer);
        }
    }

    /** The ripple paint in the current state's color (AOSP). */
    Paint updateRipplePaint() {
        if (mRipplePaint == null) {
            mRipplePaint = new Paint();
            mRipplePaint.setAntiAlias(true);
            mRipplePaint.setStyle(Paint.Style.FILL);
        }
        mRipplePaint.setColor(mState.mColor.getColorForState(getState(), Color.BLACK));
        return mRipplePaint;
    }

    // ---- ripple components (AOSP RippleComponent, RippleForeground, RippleBackground) ----

    /** A circle tied to the hotspot bounds, drawn around their center. */
    abstract static class RippleComponent {
        final RippleDrawable mOwner;
        /** The hotspot bounds (the owner's rect, shared). */
        final Rect mBounds;
        private boolean mHasMaxRadius;
        float mTargetRadius;

        RippleComponent(RippleDrawable owner, Rect bounds) {
            mOwner = owner;
            mBounds = bounds;
        }

        void onBoundsChange() {
            if (!mHasMaxRadius) {
                mTargetRadius = targetRadius(mBounds);
                onTargetRadiusChanged(mTargetRadius);
            }
        }

        final void setup(float maxRadius, int densityDpi) {
            if (maxRadius >= 0) {
                mHasMaxRadius = true;
                mTargetRadius = maxRadius;
            } else {
                mTargetRadius = targetRadius(mBounds);
            }
            onTargetRadiusChanged(mTargetRadius);
        }

        private static float targetRadius(Rect bounds) {
            final float halfWidth = bounds.width() / 2.0f;
            final float halfHeight = bounds.height() / 2.0f;
            return (float) Math.sqrt(halfWidth * halfWidth + halfHeight * halfHeight);
        }

        final void invalidateSelf() {
            mOwner.invalidateSelf();
        }

        final void onHotspotBoundsChanged() {
            onBoundsChange();
        }

        void onTargetRadiusChanged(float targetRadius) {}
    }

    /** The press ripple: grows from the hotspot to the center, fades in, then out on exit. */
    static final class RippleForeground extends RippleComponent {
        private static final TimeInterpolator LINEAR_INTERPOLATOR = new LinearInterpolator();
        /** {@code @interpolator/fast_out_slow_in}. */
        private static final TimeInterpolator DECELERATE_INTERPOLATOR =
                new PathInterpolator(0.4f, 0f, 0.2f, 1f);
        private static final int RIPPLE_ENTER_DURATION = 225;
        private static final int RIPPLE_ORIGIN_DURATION = 225;
        private static final int OPACITY_ENTER_DURATION = 75;
        private static final int OPACITY_EXIT_DURATION = 150;
        private static final int OPACITY_HOLD_DURATION = OPACITY_ENTER_DURATION + 150;

        private static final FloatProperty<RippleForeground> TWEEN_RADIUS =
                new FloatProperty<RippleForeground>("tweenRadius") {
                    @Override
                    public void setValue(RippleForeground object, float value) {
                        object.mTweenRadius = value;
                        object.invalidateSelf();
                    }

                    @Override
                    public Float get(RippleForeground object) {
                        return object.mTweenRadius;
                    }
                };
        private static final FloatProperty<RippleForeground> TWEEN_ORIGIN =
                new FloatProperty<RippleForeground>("tweenOrigin") {
                    @Override
                    public void setValue(RippleForeground object, float value) {
                        object.mTweenX = value;
                        object.mTweenY = value;
                        object.invalidateSelf();
                    }

                    @Override
                    public Float get(RippleForeground object) {
                        return object.mTweenX;
                    }
                };
        private static final FloatProperty<RippleForeground> OPACITY =
                new FloatProperty<RippleForeground>("opacity") {
                    @Override
                    public void setValue(RippleForeground object, float value) {
                        object.mOpacity = value;
                        object.invalidateSelf();
                    }

                    @Override
                    public Float get(RippleForeground object) {
                        return object.mOpacity;
                    }
                };

        private float mStartingX;
        private float mStartingY;
        private float mClampedStartingX;
        private float mClampedStartingY;
        private float mOpacity;
        private float mTweenRadius;
        private float mTweenX;
        private float mTweenY;
        private final float mStartRadius;
        private boolean mHasFinishedExit;
        private long mEnterStartedAtMillis;
        private final ArrayList<Animator> mRunningAnimators = new ArrayList<>();

        private final AnimatorListenerAdapter mAnimationListener = new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animator) {
                mHasFinishedExit = true;
                pruneFinished();
                // A last frame without this ripple.
                invalidateSelf();
            }
        };

        RippleForeground(RippleDrawable owner, Rect bounds, float startingX, float startingY) {
            super(owner, bounds);
            mStartingX = startingX;
            mStartingY = startingY;
            // 60% of the larger side, halved, as the starting radius.
            mStartRadius = Math.max(bounds.width(), bounds.height()) * 0.3f;
            clampStartingPosition();
        }

        @Override
        void onTargetRadiusChanged(float targetRadius) {
            clampStartingPosition();
            invalidateSelf();
        }

        void move(float x, float y) {
            mStartingX = x;
            mStartingY = y;
            clampStartingPosition();
        }

        boolean hasFinishedExit() {
            return mHasFinishedExit;
        }

        private void pruneFinished() {
            for (int i = mRunningAnimators.size() - 1; i >= 0; i--) {
                if (!mRunningAnimators.get(i).isRunning()) {
                    mRunningAnimators.remove(i);
                }
            }
        }

        private long computeFadeOutDelay() {
            final long timeSinceEnter =
                    AnimationUtils.currentAnimationTimeMillis() - mEnterStartedAtMillis;
            if (timeSinceEnter > 0 && timeSinceEnter < OPACITY_HOLD_DURATION) {
                return OPACITY_HOLD_DURATION - timeSinceEnter;
            }
            return 0;
        }

        void enter() {
            mEnterStartedAtMillis = AnimationUtils.currentAnimationTimeMillis();
            for (int i = 0; i < mRunningAnimators.size(); i++) {
                mRunningAnimators.get(i).cancel();
            }
            mRunningAnimators.clear();
            start(ObjectAnimator.ofFloat(this, TWEEN_RADIUS, 1), RIPPLE_ENTER_DURATION,
                    DECELERATE_INTERPOLATOR);
            start(ObjectAnimator.ofFloat(this, TWEEN_ORIGIN, 1), RIPPLE_ORIGIN_DURATION,
                    DECELERATE_INTERPOLATOR);
            start(ObjectAnimator.ofFloat(this, OPACITY, 1), OPACITY_ENTER_DURATION,
                    LINEAR_INTERPOLATOR);
        }

        void exit() {
            final ObjectAnimator opacity = ObjectAnimator.ofFloat(this, OPACITY, 0);
            opacity.addListener(mAnimationListener);
            opacity.setStartDelay(computeFadeOutDelay());
            start(opacity, OPACITY_EXIT_DURATION, LINEAR_INTERPOLATOR);
        }

        private void start(ObjectAnimator animator, long duration,
                TimeInterpolator interpolator) {
            animator.setDuration(duration);
            animator.setInterpolator(interpolator);
            animator.start();
            mRunningAnimators.add(animator);
        }

        void end() {
            for (int i = 0; i < mRunningAnimators.size(); i++) {
                mRunningAnimators.get(i).end();
            }
            mRunningAnimators.clear();
        }

        void draw(Canvas c, Paint p) {
            final int origAlpha = p.getAlpha();
            final int alpha = (int) (origAlpha * mOpacity + 0.5f);
            final float radius = lerp(mStartRadius, mTargetRadius, mTweenRadius);
            if (alpha > 0 && radius > 0) {
                final float x = lerp(mClampedStartingX - mBounds.exactCenterX(), 0, mTweenX);
                final float y = lerp(mClampedStartingY - mBounds.exactCenterY(), 0, mTweenY);
                p.setAlpha(alpha);
                c.drawCircle(x, y, radius, p);
                p.setAlpha(origAlpha);
            }
        }

        private static float lerp(float start, float stop, float amount) {
            return start + (stop - start) * amount;
        }

        /** Keeps the start inside the circle the ripple grows to. */
        private void clampStartingPosition() {
            final float cX = mBounds.exactCenterX();
            final float cY = mBounds.exactCenterY();
            final float dX = mStartingX - cX;
            final float dY = mStartingY - cY;
            final float r = mTargetRadius - mStartRadius;
            if (dX * dX + dY * dY > r * r) {
                final double angle = Math.atan2(dY, dX);
                mClampedStartingX = cX + (float) (Math.cos(angle) * r);
                mClampedStartingY = cY + (float) (Math.sin(angle) * r);
            } else {
                mClampedStartingX = mStartingX;
                mClampedStartingY = mStartingY;
            }
        }
    }

    /** The focus (60% of the color's alpha) or hover (20%) background, faded in 80 ms. */
    static final class RippleBackground extends RippleComponent {
        private static final TimeInterpolator LINEAR_INTERPOLATOR = new LinearInterpolator();
        private static final int OPACITY_DURATION = 80;

        private static final FloatProperty<RippleBackground> OPACITY =
                new FloatProperty<RippleBackground>("opacity") {
                    @Override
                    public void setValue(RippleBackground object, float value) {
                        object.mOpacity = value;
                        object.invalidateSelf();
                    }

                    @Override
                    public Float get(RippleBackground object) {
                        return object.mOpacity;
                    }
                };

        private ObjectAnimator mAnimator;
        private float mOpacity;
        private boolean mFocused;
        private boolean mHovered;

        RippleBackground(RippleDrawable owner, Rect bounds) {
            super(owner, bounds);
        }

        boolean isVisible() {
            return mOpacity > 0;
        }

        void draw(Canvas c, Paint p) {
            final int origAlpha = p.getAlpha();
            final int alpha = Math.min((int) (origAlpha * mOpacity + 0.5f), 255);
            if (alpha > 0) {
                p.setAlpha(alpha);
                c.drawCircle(0, 0, mTargetRadius, p);
                p.setAlpha(origAlpha);
            }
        }

        void setState(boolean focused, boolean hovered, boolean pressed) {
            if (!mFocused) {
                focused = focused && !pressed;
            }
            if (!mHovered) {
                hovered = hovered && !pressed;
            }
            if (mHovered != hovered || mFocused != focused) {
                mHovered = hovered;
                mFocused = focused;
                final float newOpacity = mFocused ? .6f : mHovered ? .2f : 0f;
                if (mAnimator != null) {
                    mAnimator.cancel();
                }
                mAnimator = ObjectAnimator.ofFloat(this, OPACITY, newOpacity);
                mAnimator.setDuration(OPACITY_DURATION);
                mAnimator.setInterpolator(LINEAR_INTERPOLATOR);
                mAnimator.start();
            }
        }

        void jumpToFinal() {
            if (mAnimator != null) {
                mAnimator.end();
                mAnimator = null;
            }
        }
    }

    static final class RippleState extends LayerState {
        ColorStateList mColor = ColorStateList.valueOf(Color.MAGENTA);
        ColorStateList mEffectColor = ColorStateList.valueOf(0x8D000000);
        int mMaxRadius = RADIUS_AUTO;

        RippleState(LayerState orig, RippleDrawable owner, Resources res) {
            super(orig, owner, res);
            if (orig instanceof RippleState origs) {
                mColor = origs.mColor;
                mEffectColor = origs.mEffectColor;
                mMaxRadius = origs.mMaxRadius;
            }
        }

        @Override
        public Drawable newDrawable() {
            return new RippleDrawable(this, null);
        }

        @Override
        public Drawable newDrawable(Resources res) {
            return new RippleDrawable(this, res);
        }
    }
}
