/*
 * Copyright (C) 2006 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/view/animation/Animation.java @ android-15.0.0_r36

package android.view.animation;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.RectF;
import android.os.Handler;
import android.util.AttributeSet;
import android.util.TypedValue;

/**
 * Abstraction for an Animation that can be applied to Views, Surfaces, or other objects. See
 * the {@link android.view.animation animation package description file}.
 *
 * <p>Droiduin: durations and start offsets are multiplied by the animator duration scale
 * ({@link ValueAnimator#getDurationScale}) when the animation runs, so a scale of 0 jumps to
 * the end on the first frame. AOSP does not scale view animations by it. Window-only
 * attributes ({@code showWallpaper}, {@code hasRoundedCorners}) are ignored.
 */
public abstract class Animation implements Cloneable {
    public static final int INFINITE = -1;
    public static final int RESTART = 1;
    public static final int REVERSE = 2;
    public static final int START_ON_FIRST_FRAME = -1;
    public static final int ABSOLUTE = 0;
    public static final int RELATIVE_TO_SELF = 1;
    public static final int RELATIVE_TO_PARENT = 2;
    public static final int ZORDER_NORMAL = 0;
    public static final int ZORDER_TOP = 1;
    public static final int ZORDER_BOTTOM = -1;

    /** {@code R.styleable.Animation}, sorted by id. */
    private static final int[] ATTRS = {
        android.R.attr.interpolator,     // 0x01010141
        android.R.attr.duration,         // 0x01010198
        android.R.attr.fillBefore,       // 0x010101bc
        android.R.attr.fillAfter,        // 0x010101bd
        android.R.attr.startOffset,      // 0x010101be
        android.R.attr.repeatCount,      // 0x010101bf
        android.R.attr.repeatMode,       // 0x010101c0
        android.R.attr.zAdjustment,      // 0x010101c1
        android.R.attr.fillEnabled,      // 0x0101024f
        android.R.attr.detachWallpaper,  // 0x010102a6
        android.R.attr.showBackdrop,     // 0x0101065c
        android.R.attr.backdropColor,    // 0x01010672
    };
    private static final int A_INTERPOLATOR = 0;
    private static final int A_DURATION = 1;
    private static final int A_FILL_BEFORE = 2;
    private static final int A_FILL_AFTER = 3;
    private static final int A_START_OFFSET = 4;
    private static final int A_REPEAT_COUNT = 5;
    private static final int A_REPEAT_MODE = 6;
    private static final int A_Z_ADJUSTMENT = 7;
    private static final int A_FILL_ENABLED = 8;
    private static final int A_DETACH_WALLPAPER = 9;
    private static final int A_SHOW_BACKDROP = 10;
    private static final int A_BACKDROP_COLOR = 11;

    boolean mEnded = false;
    boolean mStarted = false;
    boolean mCycleFlip = false;
    boolean mInitialized = false;
    boolean mFillBefore = true;
    boolean mFillAfter = false;
    boolean mFillEnabled = false;
    long mStartTime = -1;
    long mStartOffset;
    long mDuration;
    int mRepeatCount = 0;
    int mRepeated = 0;
    int mRepeatMode = RESTART;
    Interpolator mInterpolator;

    // If you need to chain the AnimationListener, wrap the existing Animation into an
    // AnimationSet and add your new listener to that set
    private AnimationListener mListener;
    private int mZAdjustment;
    private int mBackdropColor;
    private float mScaleFactor = 1f;
    private boolean mShowBackdrop;
    private boolean mMore = true;
    private boolean mOneMoreTime = true;

    RectF mPreviousRegion = new RectF();
    RectF mRegion = new RectF();
    Transformation mTransformation = new Transformation();
    Transformation mPreviousTransformation = new Transformation();

    private Handler mListenerHandler;
    private Runnable mOnStart;
    private Runnable mOnRepeat;
    private Runnable mOnEnd;

    /** Creates a new animation with a duration of 0ms, the default interpolator, with
     * fillBefore set to true and fillAfter set to false */
    public Animation() {
        ensureInterpolator();
    }

    /** Creates a new animation whose parameters come from the specified context and attributes
     * set. */
    public Animation(Context context, AttributeSet attrs) {
        TypedArray a = context.obtainStyledAttributes(attrs, ATTRS);

        setDuration((long) a.getInt(A_DURATION, 0));
        setStartOffset((long) a.getInt(A_START_OFFSET, 0));

        setFillEnabled(a.getBoolean(A_FILL_ENABLED, mFillEnabled));
        setFillBefore(a.getBoolean(A_FILL_BEFORE, mFillBefore));
        setFillAfter(a.getBoolean(A_FILL_AFTER, mFillAfter));

        setRepeatCount(a.getInt(A_REPEAT_COUNT, mRepeatCount));
        setRepeatMode(a.getInt(A_REPEAT_MODE, RESTART));

        setZAdjustment(a.getInt(A_Z_ADJUSTMENT, ZORDER_NORMAL));

        setBackdropColor(a.getInt(A_BACKDROP_COLOR, 0));

        setDetachWallpaper(a.getBoolean(A_DETACH_WALLPAPER, false));
        setShowBackdrop(a.getBoolean(A_SHOW_BACKDROP, false));

        final int resID = a.getResourceId(A_INTERPOLATOR, 0);

        a.recycle();

        if (resID > 0) {
            setInterpolator(context, resID);
        }

        ensureInterpolator();
    }

    @Override
    protected Animation clone() throws CloneNotSupportedException {
        final Animation animation = (Animation) super.clone();
        animation.mPreviousRegion = new RectF();
        animation.mRegion = new RectF();
        animation.mTransformation = new Transformation();
        animation.mPreviousTransformation = new Transformation();
        return animation;
    }

    /** Reset the initialization state of this animation. */
    public void reset() {
        mPreviousRegion.setEmpty();
        mPreviousTransformation.clear();
        mInitialized = false;
        mCycleFlip = false;
        mRepeated = 0;
        mMore = true;
        mOneMoreTime = true;
        mListenerHandler = null;
    }

    /**
     * Cancel the animation. Cancelling an animation invokes the animation listener, if set, to
     * notify the end of the animation.
     */
    public void cancel() {
        if (mStarted && !mEnded) {
            fireAnimationEnd();
            mEnded = true;
        }
        // Make sure we move the animation to the end
        mStartTime = Long.MIN_VALUE;
        mMore = mOneMoreTime = false;
    }

    /** Detaches the animation (AOSP hidden {@code detach}): ends it without moving it. */
    @droiduin.Internal
    public void detach() {
        if (mStarted && !mEnded) {
            mEnded = true;
            fireAnimationEnd();
        }
    }

    public boolean isInitialized() {
        return mInitialized;
    }

    /**
     * Initialize this animation with the dimensions of the object being animated as well as
     * the objects parents.
     */
    public void initialize(int width, int height, int parentWidth, int parentHeight) {
        reset();
        mInitialized = true;
    }

    /** Sets the handler used to invoke listeners (AOSP hidden). */
    @droiduin.Internal
    public void setListenerHandler(Handler handler) {
        if (mListenerHandler == null) {
            mOnStart = new Runnable() {
                public void run() {
                    dispatchAnimationStart();
                }
            };
            mOnRepeat = new Runnable() {
                public void run() {
                    dispatchAnimationRepeat();
                }
            };
            mOnEnd = new Runnable() {
                public void run() {
                    dispatchAnimationEnd();
                }
            };
        }
        mListenerHandler = handler;
    }

    public void setInterpolator(Context context, int resID) {
        setInterpolator(AnimationUtils.loadInterpolator(context, resID));
    }

    public void setInterpolator(Interpolator i) {
        mInterpolator = i;
    }

    public void setStartOffset(long startOffset) {
        mStartOffset = startOffset;
    }

    public void setDuration(long durationMillis) {
        if (durationMillis < 0) {
            throw new IllegalArgumentException("Animation duration cannot be negative");
        }
        mDuration = durationMillis;
    }

    /**
     * Ensure that the duration that this animation will run is not longer than
     * <var>durationMillis</var>.
     */
    public void restrictDuration(long durationMillis) {
        // If we start after the duration, then we just won't run.
        if (mStartOffset > durationMillis) {
            mStartOffset = durationMillis;
            mDuration = 0;
            mRepeatCount = 0;
            return;
        }

        long dur = mDuration + mStartOffset;
        if (dur > durationMillis) {
            mDuration = durationMillis - mStartOffset;
            dur = durationMillis;
        }
        // If the duration is 0 or less, then we won't run.
        if (mDuration <= 0) {
            mDuration = 0;
            mRepeatCount = 0;
            return;
        }
        // Reduce the number of repeats to keep below the maximum duration.
        // The comparison between mRepeatCount and duration is to catch
        // overflows after multiplying them.
        if (mRepeatCount < 0 || mRepeatCount > durationMillis
                || (dur * mRepeatCount) > durationMillis) {
            // Figure out how many times to do the animation.  Subtract 1 since
            // repeat count is the number of times to repeat so 0 runs once.
            mRepeatCount = (int) (durationMillis / dur) - 1;
            if (mRepeatCount < 0) {
                mRepeatCount = 0;
            }
        }
    }

    public void scaleCurrentDuration(float scale) {
        mDuration = (long) (mDuration * scale);
        mStartOffset = (long) (mStartOffset * scale);
    }

    public void setStartTime(long startTimeMillis) {
        mStartTime = startTimeMillis;
        mStarted = mEnded = false;
        mCycleFlip = false;
        mRepeated = 0;
        mMore = true;
    }

    /** Convenience method to start the animation the first time getTransformation is
     * invoked. */
    public void start() {
        setStartTime(-1);
    }

    /** Convenience method to start the animation at the current time in milliseconds. */
    public void startNow() {
        setStartTime(AnimationUtils.currentAnimationTimeMillis());
    }

    public void setRepeatMode(int repeatMode) {
        mRepeatMode = repeatMode;
    }

    public void setRepeatCount(int repeatCount) {
        if (repeatCount < 0) {
            repeatCount = INFINITE;
        }
        mRepeatCount = repeatCount;
    }

    public boolean isFillEnabled() {
        return mFillEnabled;
    }

    public void setFillEnabled(boolean fillEnabled) {
        mFillEnabled = fillEnabled;
    }

    public void setFillBefore(boolean fillBefore) {
        mFillBefore = fillBefore;
    }

    public void setFillAfter(boolean fillAfter) {
        mFillAfter = fillAfter;
    }

    public void setZAdjustment(int zAdjustment) {
        mZAdjustment = zAdjustment;
    }

    /** @deprecated None of window animations are running with background color. */
    @Deprecated
    public void setBackgroundColor(int bg) {
        // The background color is not needed any more, do nothing.
    }

    protected float getScaleFactor() {
        return mScaleFactor;
    }

    /** @deprecated All window animations are running with detached wallpaper. */
    @Deprecated
    public void setDetachWallpaper(boolean detachWallpaper) {
    }

    public void setShowBackdrop(boolean showBackdrop) {
        mShowBackdrop = showBackdrop;
    }

    public void setBackdropColor(int backdropColor) {
        mBackdropColor = backdropColor;
    }

    public Interpolator getInterpolator() {
        return mInterpolator;
    }

    public long getStartTime() {
        return mStartTime;
    }

    public long getDuration() {
        return mDuration;
    }

    public long getStartOffset() {
        return mStartOffset;
    }

    public int getRepeatMode() {
        return mRepeatMode;
    }

    public int getRepeatCount() {
        return mRepeatCount;
    }

    public boolean getFillBefore() {
        return mFillBefore;
    }

    public boolean getFillAfter() {
        return mFillAfter;
    }

    public int getZAdjustment() {
        return mZAdjustment;
    }

    /** @deprecated None of window animations are running with background color. */
    @Deprecated
    public int getBackgroundColor() {
        return 0;
    }

    /** @deprecated All window animations are running with detached wallpaper. */
    @Deprecated
    public boolean getDetachWallpaper() {
        return true;
    }

    public boolean getShowBackdrop() {
        return mShowBackdrop;
    }

    public int getBackdropColor() {
        return mBackdropColor;
    }

    /** Indicates whether or not this animation will affect the transformation matrix. */
    public boolean willChangeTransformationMatrix() {
        // assume we will change the matrix
        return true;
    }

    /** Indicates whether or not this animation will affect the bounds of the animated view. */
    public boolean willChangeBounds() {
        // assume we will change the bounds
        return true;
    }

    private boolean hasAnimationListener() {
        return mListener != null;
    }

    public void setAnimationListener(AnimationListener listener) {
        mListener = listener;
    }

    /**
     * Gurantees that this animation has an interpolator. Will use a
     * AccelerateDecelerateInterpolator is nothing else was specified.
     */
    protected void ensureInterpolator() {
        if (mInterpolator == null) {
            mInterpolator = new AccelerateDecelerateInterpolator();
        }
    }

    /** Compute a hint at how long the entire animation may last, in milliseconds. */
    public long computeDurationHint() {
        return (getStartOffset() + getDuration()) * (getRepeatCount() + 1);
    }

    /** Gets the transformation to apply a specific point in time (AOSP hidden). */
    @droiduin.Internal
    public void getTransformationAt(float normalizedTime, Transformation outTransformation) {
        final float interpolatedTime = mInterpolator.getInterpolation(normalizedTime);
        applyTransformation(interpolatedTime, outTransformation);
    }

    /**
     * Gets the transformation to apply at a specified point in time. Implementations of this
     * method should always replace the specified Transformation or document they are doing
     * otherwise.
     *
     * @return True if the animation is still running
     */
    public boolean getTransformation(long currentTime, Transformation outTransformation) {
        if (mStartTime == -1) {
            mStartTime = currentTime;
        }

        // Droiduin: the animator duration scale applies to view animations too.
        final float durationScale = ValueAnimator.getDurationScale();
        final long startOffset = (long) (getStartOffset() * durationScale);
        final long duration = (long) (mDuration * durationScale);
        float normalizedTime;
        if (duration != 0) {
            normalizedTime = ((float) (currentTime - (mStartTime + startOffset)))
                    / (float) duration;
        } else {
            // time is a step-change with a zero duration
            normalizedTime = currentTime < mStartTime + startOffset ? 0.0f : 1.0f;
        }

        final boolean expired = normalizedTime >= 1.0f || isCanceled();
        mMore = !expired;

        if (!mFillEnabled) normalizedTime = Math.max(Math.min(normalizedTime, 1.0f), 0.0f);

        if ((normalizedTime >= 0.0f || mFillBefore) && (normalizedTime <= 1.0f || mFillAfter)) {
            if (!mStarted) {
                fireAnimationStart();
                mStarted = true;
            }

            if (mFillEnabled) normalizedTime = Math.max(Math.min(normalizedTime, 1.0f), 0.0f);

            if (mCycleFlip) {
                normalizedTime = 1.0f - normalizedTime;
            }

            getTransformationAt(normalizedTime, outTransformation);
        }

        if (expired) {
            if (mRepeatCount == mRepeated || isCanceled()) {
                if (!mEnded) {
                    mEnded = true;
                    fireAnimationEnd();
                }
            } else {
                if (mRepeatCount > 0) {
                    mRepeated++;
                }

                if (mRepeatMode == REVERSE) {
                    mCycleFlip = !mCycleFlip;
                }

                mStartTime = -1;
                mMore = true;

                fireAnimationRepeat();
            }
        }

        if (!mMore && mOneMoreTime) {
            mOneMoreTime = false;
            return true;
        }

        return mMore;
    }

    private boolean isCanceled() {
        return mStartTime == Long.MIN_VALUE;
    }

    private void fireAnimationStart() {
        if (hasAnimationListener()) {
            if (mListenerHandler == null) dispatchAnimationStart();
            else mListenerHandler.postAtFrontOfQueue(mOnStart);
        }
    }

    private void fireAnimationRepeat() {
        if (hasAnimationListener()) {
            if (mListenerHandler == null) dispatchAnimationRepeat();
            else mListenerHandler.postAtFrontOfQueue(mOnRepeat);
        }
    }

    private void fireAnimationEnd() {
        if (hasAnimationListener()) {
            if (mListenerHandler == null) dispatchAnimationEnd();
            else mListenerHandler.postAtFrontOfQueue(mOnEnd);
        }
    }

    void dispatchAnimationStart() {
        if (mListener != null) {
            mListener.onAnimationStart(this);
        }
    }

    void dispatchAnimationRepeat() {
        if (mListener != null) {
            mListener.onAnimationRepeat(this);
        }
    }

    void dispatchAnimationEnd() {
        if (mListener != null) {
            mListener.onAnimationEnd(this);
        }
    }

    /**
     * Gets the transformation to apply at a specified point in time.
     *
     * @param scale Scaling factor to apply to any inputs to the transform operation, such
     *        pivot points being rotated or scaled around.
     */
    public boolean getTransformation(long currentTime, Transformation outTransformation,
            float scale) {
        mScaleFactor = scale;
        return getTransformation(currentTime, outTransformation);
    }

    public boolean hasStarted() {
        return mStarted;
    }

    public boolean hasEnded() {
        return mEnded;
    }

    /**
     * Helper for getTransformation. Subclasses should implement this to apply their transforms
     * given an interpolation value.
     */
    protected void applyTransformation(float interpolatedTime, Transformation t) {
    }

    /**
     * Convert the information in the description of a size to an actual dimension.
     */
    protected float resolveSize(int type, float value, int size, int parentSize) {
        switch (type) {
            case ABSOLUTE:
                return value;
            case RELATIVE_TO_SELF:
                return size * value;
            case RELATIVE_TO_PARENT:
                return parentSize * value;
            default:
                return value;
        }
    }

    /** AOSP hidden: the region to invalidate for {@code transformation}. */
    @droiduin.Internal
    public void getInvalidateRegion(int left, int top, int right, int bottom,
            RectF invalidate, Transformation transformation) {

        final RectF tempRegion = mRegion;
        final RectF previousRegion = mPreviousRegion;

        invalidate.set(left, top, right, bottom);
        transformation.getMatrix().mapRect(invalidate);
        // Enlarge the invalidate region to account for rounding errors
        invalidate.inset(-1.0f, -1.0f);
        tempRegion.set(invalidate);
        invalidate.union(previousRegion);

        previousRegion.set(tempRegion);

        final Transformation tempTransformation = mTransformation;
        final Transformation previousTransformation = mPreviousTransformation;

        tempTransformation.set(transformation);
        transformation.set(previousTransformation);
        previousTransformation.set(tempTransformation);
    }

    /** AOSP hidden: the initial invalidate region. */
    @droiduin.Internal
    public void initializeInvalidateRegion(int left, int top, int right, int bottom) {
        final RectF region = mPreviousRegion;
        region.set(left, top, right, bottom);
        // Enlarge the invalidate region to account for rounding errors
        region.inset(-1.0f, -1.0f);
        if (mFillBefore) {
            final Transformation previousTransformation = mPreviousTransformation;
            applyTransformation(mInterpolator.getInterpolation(0.0f), previousTransformation);
        }
    }

    /** Return true if this animation changes the view's alpha property (AOSP hidden). */
    @droiduin.Internal
    public boolean hasAlpha() {
        return false;
    }

    /** Utility class to parse a string description of a size. */
    protected static class Description {
        /** One of Animation.ABSOLUTE, Animation.RELATIVE_TO_SELF, or
         * Animation.RELATIVE_TO_PARENT. */
        public int type;

        /** The absolute or relative dimension for this Description. */
        public float value;

        protected Description() {
        }

        /** Size descriptions can appear in four forms: absolute, %, %p, or a dimension. */
        static Description parseValue(TypedValue value, Context context) {
            Description d = new Description();
            if (value == null) {
                d.type = ABSOLUTE;
                d.value = 0;
            } else {
                if (value.type == TypedValue.TYPE_FRACTION) {
                    d.type = (value.data & TypedValue.COMPLEX_UNIT_MASK)
                            == TypedValue.COMPLEX_UNIT_FRACTION_PARENT
                                    ? RELATIVE_TO_PARENT : RELATIVE_TO_SELF;
                    d.value = TypedValue.complexToFloat(value.data);
                    return d;
                } else if (value.type == TypedValue.TYPE_FLOAT) {
                    d.type = ABSOLUTE;
                    d.value = value.getFloat();
                    return d;
                } else if (value.type >= TypedValue.TYPE_FIRST_INT
                        && value.type <= TypedValue.TYPE_LAST_INT) {
                    d.type = ABSOLUTE;
                    d.value = value.data;
                    return d;
                } else if (value.type == TypedValue.TYPE_DIMENSION) {
                    d.type = ABSOLUTE;
                    d.value = TypedValue.complexToDimension(value.data,
                            context.getResources().getDisplayMetrics());
                    return d;
                }
            }

            d.type = ABSOLUTE;
            d.value = 0.0f;
            return d;
        }
    }

    /** An animation listener receives notifications from an animation. */
    public static interface AnimationListener {
        void onAnimationStart(Animation animation);

        void onAnimationEnd(Animation animation);

        void onAnimationRepeat(Animation animation);
    }
}
