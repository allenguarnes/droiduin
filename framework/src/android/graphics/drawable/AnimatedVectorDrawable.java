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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/drawable/AnimatedVectorDrawable.java
// @ android-15.0.0_r36

package android.graphics.drawable;

import android.animation.Animator;
import android.animation.AnimatorInflater;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Insets;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.util.Log;
import android.util.Property;

import java.io.IOException;
import java.util.ArrayList;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

/**
 * An {@code <animated-vector>}: a {@link VectorDrawable} plus {@code <target>} animators, run
 * on the UI thread (AOSP's {@code VectorDrawableAnimatorUI}; there is no render-thread
 * animator). Animators are inflated once per constant state and cloned per drawable; their
 * property values holders get the vector nodes' {@link Property} objects, so frames set
 * values without reflection or boxing.
 *
 * <p>The vector invalidates this drawable when an animator changes one of its nodes, so the
 * owning view redraws only on frames that change something. While the animators run, the
 * vector draws its tree directly instead of re-rasterizing its cached rendition every frame.
 */
public class AnimatedVectorDrawable extends Drawable implements Animatable2 {
    private static final String LOGTAG = "AnimatedVectorDrawable";
    private static final int[] ANIMATED_VECTOR_ATTRS = {android.R.attr.drawable};
    private static final int[] TARGET_ATTRS = {android.R.attr.name, android.R.attr.animation};

    private AnimatedVectorDrawableState mState;
    private boolean mMutated;
    private ArrayList<AnimationCallback> mCallbacks;
    /** This drawable's animators, cloned from the state's on first use. */
    private AnimatorSet mAnimatorSet;
    private Animator.AnimatorListener mAnimatorListener;

    /** Forwards the vector's invalidations as this drawable's. */
    private final Callback mCallback = new Callback() {
        @Override
        public void invalidateDrawable(Drawable who) {
            invalidateSelf();
        }

        @Override
        public void scheduleDrawable(Drawable who, Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override
        public void unscheduleDrawable(Drawable who, Runnable what) {
            unscheduleSelf(what);
        }
    };

    public AnimatedVectorDrawable() {
        this(null, null);
    }

    private AnimatedVectorDrawable(AnimatedVectorDrawableState state, Resources res) {
        mState = new AnimatedVectorDrawableState(state, mCallback, res);
    }

    // ---- Animatable2 ----

    /** The animator set, created from the state's animators on first use (AOSP). */
    private AnimatorSet ensureAnimatorSet() {
        if (mAnimatorSet == null) {
            mAnimatorSet = new AnimatorSet();
            mState.prepareLocalAnimators(mAnimatorSet);
            if (mAnimatorListener != null) {
                mAnimatorSet.addListener(mAnimatorListener);
            }
        }
        return mAnimatorSet;
    }

    private void setVectorAnimating(boolean animating) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setAnimating(animating);
        }
    }

    @Override
    public void start() {
        final AnimatorSet set = ensureAnimatorSet();
        if (set.isStarted()) {
            return;
        }
        setVectorAnimating(true);
        set.start();
        invalidateSelf();
    }

    /** Ends the animation: the vector jumps to the animators' end values (AOSP). */
    @Override
    public void stop() {
        if (mAnimatorSet != null) {
            mAnimatorSet.end();
        }
    }

    /** Resets the vector to the animators' start values. */
    public void reset() {
        final AnimatorSet set = ensureAnimatorSet();
        setVectorAnimating(true);
        if (!set.isStarted()) {
            set.start();
        }
        set.cancel();
        invalidateSelf();
    }

    /** Plays the animation backwards from its current point; AOSP {@code @hide}. */
    @droiduin.Internal
    public void reverse() {
        final AnimatorSet set = ensureAnimatorSet();
        if (!set.canReverse()) {
            Log.w(LOGTAG, "AnimatedVectorDrawable can't reverse()");
            return;
        }
        setVectorAnimating(true);
        set.reverse();
        invalidateSelf();
    }

    /** Whether every animator can play backwards; AOSP {@code @hide}. */
    @droiduin.Internal
    public boolean canReverse() {
        return ensureAnimatorSet().canReverse();
    }

    @Override
    public boolean isRunning() {
        return mAnimatorSet != null && mAnimatorSet.isRunning();
    }

    /** The total duration of the animation, or {@link Animator#DURATION_INFINITE}. */
    @droiduin.Internal
    public long getTotalDuration() {
        return ensureAnimatorSet().getTotalDuration();
    }

    @Override
    public void registerAnimationCallback(AnimationCallback callback) {
        if (callback == null) {
            return;
        }
        if (mCallbacks == null) {
            mCallbacks = new ArrayList<>();
        }
        mCallbacks.add(callback);
        if (mAnimatorListener == null) {
            // One listener reports to every callback (AOSP).
            mAnimatorListener = new AnimatorListenerAdapter() {
                @Override
                public void onAnimationStart(Animator animation) {
                    final ArrayList<AnimationCallback> tmp = new ArrayList<>(mCallbacks);
                    for (int i = 0, n = tmp.size(); i < n; i++) {
                        tmp.get(i).onAnimationStart(AnimatedVectorDrawable.this);
                    }
                }

                @Override
                public void onAnimationEnd(Animator animation) {
                    final ArrayList<AnimationCallback> tmp = new ArrayList<>(mCallbacks);
                    for (int i = 0, n = tmp.size(); i < n; i++) {
                        tmp.get(i).onAnimationEnd(AnimatedVectorDrawable.this);
                    }
                }
            };
            if (mAnimatorSet != null) {
                mAnimatorSet.addListener(mAnimatorListener);
            }
        }
    }

    @Override
    public boolean unregisterAnimationCallback(AnimationCallback callback) {
        if (mCallbacks == null || callback == null) {
            return false;
        }
        final boolean removed = mCallbacks.remove(callback);
        if (mCallbacks.isEmpty()) {
            removeAnimatorListener();
        }
        return removed;
    }

    @Override
    public void clearAnimationCallbacks() {
        removeAnimatorListener();
        if (mCallbacks != null) {
            mCallbacks.clear();
        }
    }

    private void removeAnimatorListener() {
        if (mAnimatorListener != null) {
            if (mAnimatorSet != null) {
                mAnimatorSet.removeListener(mAnimatorListener);
            }
            mAnimatorListener = null;
        }
    }

    // ---- drawing, delegated to the vector ----

    @Override
    public void draw(Canvas canvas) {
        // Unlike AOSP's onDraw, no invalidation per frame: the vector invalidates when an
        // animator changes one of its nodes, so start delays and holds draw nothing.
        final boolean started = mAnimatorSet != null && mAnimatorSet.isStarted();
        final VectorDrawable vd = mState.mVectorDrawable;
        if (vd != null) {
            vd.setAnimating(started);
            vd.draw(canvas);
        }
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setBounds(bounds);
        }
    }

    @Override
    protected boolean onStateChange(int[] state) {
        return mState.mVectorDrawable != null && mState.mVectorDrawable.setState(state);
    }

    @Override
    protected boolean onLevelChange(int level) {
        return mState.mVectorDrawable != null && mState.mVectorDrawable.setLevel(level);
    }

    @Override
    public boolean onLayoutDirectionChanged(int layoutDirection) {
        return mState.mVectorDrawable != null
                && mState.mVectorDrawable.setLayoutDirection(layoutDirection);
    }

    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        final AnimatorSet set = mAnimatorSet;
        if (set != null && set.isStarted()
                && set.getTotalDuration() == Animator.DURATION_INFINITE) {
            // Infinite animations pause while hidden (AOSP).
            if (visible) {
                set.resume();
            } else {
                set.pause();
            }
        }
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setVisible(visible, restart);
        }
        return super.setVisible(visible, restart);
    }

    @Override
    public int getAlpha() {
        return mState.mVectorDrawable != null ? mState.mVectorDrawable.getAlpha() : 0xFF;
    }

    @Override
    public void setAlpha(int alpha) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setAlpha(alpha);
        }
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setColorFilter(colorFilter);
        }
    }

    @Override
    public ColorFilter getColorFilter() {
        return mState.mVectorDrawable != null ? mState.mVectorDrawable.getColorFilter() : null;
    }

    @Override
    public void setTintList(ColorStateList tint) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setTintList(tint);
        }
    }

    @Override
    public void setTintBlendMode(android.graphics.BlendMode blendMode) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setTintBlendMode(blendMode);
        }
    }

    @Override
    public void setAutoMirrored(boolean mirrored) {
        if (mState.mVectorDrawable != null) {
            mState.mVectorDrawable.setAutoMirrored(mirrored);
        }
    }

    @Override
    public boolean isAutoMirrored() {
        return mState.mVectorDrawable != null && mState.mVectorDrawable.isAutoMirrored();
    }

    @Override
    public boolean isStateful() {
        return mState.mVectorDrawable != null && mState.mVectorDrawable.isStateful();
    }

    @Override
    public int getOpacity() {
        return android.graphics.PixelFormat.TRANSLUCENT;
    }

    @Override
    public int getIntrinsicWidth() {
        return mState.mVectorDrawable != null ? mState.mVectorDrawable.getIntrinsicWidth() : -1;
    }

    @Override
    public int getIntrinsicHeight() {
        return mState.mVectorDrawable != null ? mState.mVectorDrawable.getIntrinsicHeight() : -1;
    }

    @Override
    public Insets getOpticalInsets() {
        return mState.mVectorDrawable != null ? mState.mVectorDrawable.getOpticalInsets()
                : Insets.NONE;
    }

    @Override
    public int getChangingConfigurations() {
        return super.getChangingConfigurations() | mState.mChangingConfigurations;
    }

    // ---- state sharing ----

    @Override
    public Drawable mutate() {
        if (!mMutated && super.mutate() == this) {
            mState = new AnimatedVectorDrawableState(mState, mCallback, null);
            if (mAnimatorSet != null && !mAnimatorSet.isStarted()) {
                // Rebuilt on the new vector's nodes.
                if (mAnimatorListener != null) {
                    mAnimatorSet.removeListener(mAnimatorListener);
                }
                mAnimatorSet = null;
            }
            mMutated = true;
        }
        return this;
    }

    @Override
    public ConstantState getConstantState() {
        mState.mChangingConfigurations = getChangingConfigurations();
        return mState;
    }

    // ---- inflation ----

    @Override
    public void inflate(Resources res, XmlPullParser parser, AttributeSet attrs,
            Resources.Theme theme) throws XmlPullParserException, IOException {
        final AnimatedVectorDrawableState state = mState;
        int eventType = parser.getEventType();
        final int innerDepth = parser.getDepth() + 1;
        while (eventType != XmlPullParser.END_DOCUMENT
                && (parser.getDepth() >= innerDepth || eventType != XmlPullParser.END_TAG)) {
            if (eventType == XmlPullParser.START_TAG) {
                final String tagName = parser.getName();
                if ("animated-vector".equals(tagName)) {
                    final TypedArray a = obtainAttributes(res, theme, attrs,
                            ANIMATED_VECTOR_ATTRS);
                    final int drawableRes = a.getResourceId(0, 0);
                    state.mChangingConfigurations |= a.getChangingConfigurations();
                    a.recycle();
                    if (drawableRes != 0) {
                        final VectorDrawable vd =
                                (VectorDrawable) res.getDrawable(drawableRes, theme).mutate();
                        vd.setCallback(mCallback);
                        if (state.mVectorDrawable != null) {
                            state.mVectorDrawable.setCallback(null);
                        }
                        state.mVectorDrawable = vd;
                    }
                } else if ("target".equals(tagName)) {
                    final TypedArray a = obtainAttributes(res, theme, attrs, TARGET_ATTRS);
                    final String target = a.getString(0);
                    final int animResId = a.getResourceId(1, 0);
                    a.recycle();
                    if (animResId != 0) {
                        final Animator animator = AnimatorInflater.loadAnimator(res, theme,
                                animResId, pathErrorScale(state.mVectorDrawable));
                        updateAnimatorProperty(animator, target, state.mVectorDrawable);
                        state.mTargetNames.add(target);
                        state.mAnimators.add(animator);
                    }
                }
            }
            eventType = parser.next();
        }
        if (state.mVectorDrawable != null) {
            state.mVectorDrawable.setBounds(getBounds());
        }
    }

    /**
     * AOSP {@code VectorDrawable.getPixelSize}: the size of one viewport unit in pixels, which
     * scales the error allowed when path motion is approximated.
     */
    private static float pathErrorScale(VectorDrawable vd) {
        if (vd == null) {
            return 1;
        }
        final VectorDrawable.VectorDrawableState vs =
                (VectorDrawable.VectorDrawableState) vd.getConstantState();
        if (vs.mBaseWidth == 0 || vs.mBaseHeight == 0 || vs.mViewportHeight == 0
                || vs.mViewportWidth == 0) {
            return 1;
        }
        final float intrinsicWidth = vs.mBaseWidth;
        final float intrinsicHeight = vs.mBaseHeight;
        final float scaleX = vs.mViewportWidth / intrinsicWidth;
        final float scaleY = vs.mViewportHeight / intrinsicHeight;
        return Math.min(scaleX, scaleY);
    }

    /**
     * Replaces reflection on the target's property names with the vector nodes' properties
     * (AOSP), recursively through sets.
     */
    private static void updateAnimatorProperty(Animator animator, String targetName,
            VectorDrawable vectorDrawable) {
        if (animator instanceof ObjectAnimator oa) {
            if (vectorDrawable == null) {
                return;
            }
            final Object target = vectorDrawable.getTargetByName(targetName);
            final PropertyValuesHolder[] holders = oa.getValues();
            for (int i = 0; i < holders.length; i++) {
                final PropertyValuesHolder pvh = holders[i];
                final String propertyName = pvh.getPropertyName();
                Property property = null;
                if (target instanceof VectorDrawable.VNode node) {
                    property = node.getProperty(propertyName);
                } else if (target instanceof VectorDrawable.VectorDrawableState vs) {
                    property = vs.getProperty(propertyName);
                }
                if (property != null) {
                    if (containsSameValueType(pvh, property)) {
                        pvh.setProperty(property);
                    } else {
                        throw new RuntimeException("Wrong valueType for Property: "
                                + propertyName + ".  Expected type: "
                                + property.getType().toString() + ". Actual type defined in "
                                + "resources: " + pvh.getValueType().toString());
                    }
                }
            }
        } else if (animator instanceof AnimatorSet set) {
            for (Animator anim : set.getChildAnimations()) {
                updateAnimatorProperty(anim, targetName, vectorDrawable);
            }
        }
    }

    private static boolean containsSameValueType(PropertyValuesHolder holder, Property property) {
        final Class type1 = holder.getValueType();
        final Class type2 = property.getType();
        if (type1 == float.class || type1 == Float.class) {
            return type2 == float.class || type2 == Float.class;
        } else if (type1 == int.class || type1 == Integer.class) {
            return type2 == int.class || type2 == Integer.class;
        } else {
            return type1 == type2;
        }
    }

    static final class AnimatedVectorDrawableState extends ConstantState {
        int mChangingConfigurations;
        VectorDrawable mVectorDrawable;
        /** {@code <target>} names and their inflated animators (prototypes, never run). */
        final ArrayList<String> mTargetNames;
        final ArrayList<Animator> mAnimators;

        AnimatedVectorDrawableState(AnimatedVectorDrawableState copy, Callback owner,
                Resources res) {
            if (copy == null) {
                mTargetNames = new ArrayList<>();
                mAnimators = new ArrayList<>();
                return;
            }
            mChangingConfigurations = copy.mChangingConfigurations;
            mTargetNames = copy.mTargetNames;
            mAnimators = copy.mAnimators;
            if (copy.mVectorDrawable != null) {
                final ConstantState cs = copy.mVectorDrawable.getConstantState();
                mVectorDrawable = (VectorDrawable) (res != null ? cs.newDrawable(res)
                        : cs.newDrawable()).mutate();
                mVectorDrawable.setCallback(owner);
                mVectorDrawable.setLayoutDirection(copy.mVectorDrawable.getLayoutDirection());
                mVectorDrawable.setBounds(copy.mVectorDrawable.getBounds());
            }
        }

        /** Adds clones of the animators, on this state's vector nodes, to {@code set}. */
        void prepareLocalAnimators(AnimatorSet set) {
            final int count = mAnimators.size();
            if (count == 0) {
                return;
            }
            final AnimatorSet.Builder builder = set.play(prepareLocalAnimator(0));
            for (int i = 1; i < count; i++) {
                builder.with(prepareLocalAnimator(i));
            }
        }

        private Animator prepareLocalAnimator(int index) {
            final Animator local = mAnimators.get(index).clone();
            final String targetName = mTargetNames.get(index);
            final Object target = mVectorDrawable != null
                    ? mVectorDrawable.getTargetByName(targetName) : null;
            if (target == null) {
                throw new IllegalStateException("Target with the name \"" + targetName
                        + "\" cannot be found in the VectorDrawable to be animated.");
            }
            local.setTarget(target);
            return local;
        }

        @Override
        public Drawable newDrawable() {
            return new AnimatedVectorDrawable(this, null);
        }

        @Override
        public Drawable newDrawable(Resources res) {
            return new AnimatedVectorDrawable(this, res);
        }

        @Override
        public int getChangingConfigurations() {
            return mChangingConfigurations;
        }
    }
}
