/*
 * Copyright (C) 2015 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/animation/AnimationHandler.java @ android-15.0.0_r36

package android.animation;

import android.os.SystemClock;
import android.view.Choreographer;

import java.util.ArrayList;

/**
 * The per-thread animation pulse: one {@link Choreographer} frame callback per frame drives
 * every running animator of the thread, and none is posted while nothing runs, so an idle app
 * gets no frames. The frame clock locks the animation clock
 * ({@code AnimationUtils.currentAnimationTimeMillis}) to the frame time for the whole frame.
 *
 * <p>Unlike AOSP: frame time comes from the frame callback (Droiduin's Choreographer has no
 * {@code getFrameTime}); there is no commit phase, so {@code commitAnimationFrame} (jank
 * compensation of the start time) is never called; and background pausing of infinite
 * animators is not implemented. Not public API ({@code @hide}).
 */
class AnimationHandler {
    private static final ThreadLocal<AnimationHandler> sAnimatorHandler = new ThreadLocal<>();

    /** Running callbacks; removed ones are nulled during a frame and compacted after it. */
    private final ArrayList<AnimationFrameCallback> mAnimationCallbacks = new ArrayList<>();
    /** Uptime before which callback {@code i} of {@link #mDelayed} is not pulsed. */
    private final ArrayList<AnimationFrameCallback> mDelayed = new ArrayList<>();
    private long[] mDelayedStart = new long[4];
    private ArrayList<Runnable> mPendingEndAnimationListeners;
    private boolean mListDirty;
    private boolean mFramePosted;
    private long mFrameDelay = 10;

    private final Choreographer.FrameCallback mFrameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            mFramePosted = false;
            doAnimationFrame(frameTimeNanos / 1_000_000L);
            if (mAnimationCallbacks.size() > 0) {
                postFrame();
            }
        }
    };

    private final Choreographer.FrameCallback mEndListenersCallback =
            new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            final ArrayList<Runnable> pending = mPendingEndAnimationListeners;
            while (pending.size() > 0) {
                pending.remove(0).run();
            }
        }
    };

    static AnimationHandler getInstance() {
        AnimationHandler handler = sAnimatorHandler.get();
        if (handler == null) {
            handler = new AnimationHandler();
            sAnimatorHandler.set(handler);
        }
        return handler;
    }

    private void postFrame() {
        if (!mFramePosted) {
            mFramePosted = true;
            Choreographer.getInstance().postFrameCallback(mFrameCallback);
        }
    }

    /** Pulses {@code callback} every frame from the next one, after {@code delay} ms. */
    void addAnimationFrameCallback(AnimationFrameCallback callback, long delay) {
        if (mAnimationCallbacks.size() == 0) {
            postFrame();
        }
        if (!mAnimationCallbacks.contains(callback)) {
            mAnimationCallbacks.add(callback);
        }
        if (delay > 0) {
            final int i = mDelayed.indexOf(callback);
            final int at = i >= 0 ? i : mDelayed.size();
            if (i < 0) {
                mDelayed.add(callback);
                if (at == mDelayedStart.length) {
                    mDelayedStart = java.util.Arrays.copyOf(mDelayedStart, at * 2);
                }
            }
            mDelayedStart[at] = SystemClock.uptimeMillis() + delay;
        }
    }

    /** No commit phase in Droiduin: commit callbacks are never run. */
    void addOneShotCommitCallback(AnimationFrameCallback callback) {
    }

    void removeCallback(AnimationFrameCallback callback) {
        removeDelayed(callback);
        final int id = mAnimationCallbacks.indexOf(callback);
        if (id >= 0) {
            mAnimationCallbacks.set(id, null);
            mListDirty = true;
        }
    }

    /** Runs {@code notifyEndAnimation} in the next frame (Animator end-listener posting). */
    void postEndAnimationCallback(Runnable notifyEndAnimation) {
        if (mPendingEndAnimationListeners == null) {
            mPendingEndAnimationListeners = new ArrayList<>();
        }
        mPendingEndAnimationListeners.add(notifyEndAnimation);
        if (mPendingEndAnimationListeners.size() == 1) {
            Choreographer.getInstance().postFrameCallback(mEndListenersCallback);
        }
    }

    private void doAnimationFrame(long frameTime) {
        final long currentTime = SystemClock.uptimeMillis();
        // Callbacks added during the frame start with the next one.
        final int size = mAnimationCallbacks.size();
        for (int i = 0; i < size; i++) {
            final AnimationFrameCallback callback = mAnimationCallbacks.get(i);
            if (callback != null && isCallbackDue(callback, currentTime)) {
                callback.doAnimationFrame(frameTime);
            }
        }
        if (mListDirty) {
            for (int i = mAnimationCallbacks.size() - 1; i >= 0; i--) {
                if (mAnimationCallbacks.get(i) == null) {
                    mAnimationCallbacks.remove(i);
                }
            }
            mListDirty = false;
        }
    }

    private boolean isCallbackDue(AnimationFrameCallback callback, long currentTime) {
        if (mDelayed.isEmpty()) {
            return true;
        }
        final int i = mDelayed.indexOf(callback);
        if (i < 0) {
            return true;
        }
        if (mDelayedStart[i] < currentTime) {
            removeDelayed(callback);
            return true;
        }
        return false;
    }

    private void removeDelayed(AnimationFrameCallback callback) {
        final int i = mDelayed.indexOf(callback);
        if (i >= 0) {
            final int last = mDelayed.size() - 1;
            mDelayed.set(i, mDelayed.get(last));
            mDelayedStart[i] = mDelayedStart[last];
            mDelayed.remove(last);
        }
    }

    /** Running animators of the calling thread. */
    static int getAnimationCount() {
        final AnimationHandler handler = sAnimatorHandler.get();
        if (handler == null) {
            return 0;
        }
        int count = 0;
        for (int i = handler.mAnimationCallbacks.size() - 1; i >= 0; i--) {
            if (handler.mAnimationCallbacks.get(i) != null) {
                count++;
            }
        }
        return count;
    }

    long getFrameDelay() {
        return mFrameDelay;
    }

    /** Stored only: frames come from the display, not a timer. */
    void setFrameDelay(long delay) {
        mFrameDelay = delay;
    }

    void autoCancelBasedOn(ObjectAnimator objectAnimator) {
        for (int i = mAnimationCallbacks.size() - 1; i >= 0; i--) {
            final AnimationFrameCallback cb = mAnimationCallbacks.get(i);
            if (cb != null && objectAnimator.shouldAutoCancel(cb)) {
                ((Animator) cb).cancel();
            }
        }
    }

    /** Callbacks pulsed by the handler (animators and animator sets). */
    interface AnimationFrameCallback {
        /** Runs one frame; returns true when the animation has ended. */
        boolean doAnimationFrame(long frameTime);

        void commitAnimationFrame(long frameTime);
    }
}
