/*
 * Copyright (C) 2010 The Android Open Source Project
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

// Derived from AOSP frameworks/native/libs/input/VelocityTracker.cpp @ android-15.0.0_r36

package android.view;

/**
 * Tracks the velocity of touch pointers. Pure Java version of the native AOSP tracker's
 * default strategy for {@link MotionEvent#AXIS_X} and {@link MotionEvent#AXIS_Y}: an
 * unweighted least-squares quadratic fit (LSQ2) over at most the last 20 samples within
 * 100 ms of the newest one, cut at the first gap longer than 40 ms. {@code ACTION_UP} and
 * {@code ACTION_POINTER_UP} add no sample (they repeat the last move's position); if they
 * come more than 40 ms after the last event, all pointers are taken to have stopped.
 * {@link MotionEvent#AXIS_SCROLL} (impulse strategy in AOSP) is not tracked.
 */
public final class VelocityTracker {
    private static final int MAX_POINTER_ID = 31;
    private static final int HISTORY_SIZE = 20;
    private static final long HORIZON_NANOS = 100_000_000L;
    private static final long ASSUME_POINTER_STOPPED_NANOS = 40_000_000L;

    private static final Object sPoolLock = new Object();
    private static final VelocityTracker[] sPool = new VelocityTracker[2];
    private static int sPoolSize;

    // Per pointer id: a ring of samples, newest at mHead[id].
    private final long[][] mTime = new long[MAX_POINTER_ID + 1][];
    private final float[][] mX = new float[MAX_POINTER_ID + 1][];
    private final float[][] mY = new float[MAX_POINTER_ID + 1][];
    private final int[] mHead = new int[MAX_POINTER_ID + 1];
    private final int[] mCount = new int[MAX_POINTER_ID + 1];
    private final float[] mVelX = new float[MAX_POINTER_ID + 1];
    private final float[] mVelY = new float[MAX_POINTER_ID + 1];
    /** Bit set of pointer ids present in the last event. */
    private int mCurrentIdBits;
    private int mActivePointerId = -1;
    private long mLastEventTime;

    VelocityTracker() {
    }

    public static android.view.VelocityTracker obtain() {
        synchronized (sPoolLock) {
            if (sPoolSize > 0) {
                final VelocityTracker t = sPool[--sPoolSize];
                sPool[sPoolSize] = null;
                return t;
            }
        }
        return new VelocityTracker();
    }

    public void recycle() {
        clear();
        synchronized (sPoolLock) {
            if (sPoolSize < sPool.length) {
                sPool[sPoolSize++] = this;
            }
        }
    }

    public void clear() {
        java.util.Arrays.fill(mCount, 0);
        java.util.Arrays.fill(mVelX, 0f);
        java.util.Arrays.fill(mVelY, 0f);
        mCurrentIdBits = 0;
        mActivePointerId = -1;
    }

    public void addMovement(android.view.MotionEvent event) {
        final int action = event.getActionMasked();
        final long eventTime = event.getEventTimeNanos();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_HOVER_ENTER:
                // Start a new movement trace for all pointers.
                clear();
                break;
            case MotionEvent.ACTION_POINTER_DOWN: {
                // Start a new movement trace for the pointer that just went down.
                final int id = event.getPointerId(event.getActionIndex());
                if (id >= 0 && id <= MAX_POINTER_ID) {
                    mCount[id] = 0;
                }
                break;
            }
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_HOVER_MOVE:
                break;
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_UP:
                if (eventTime - mLastEventTime > ASSUME_POINTER_STOPPED_NANOS) {
                    java.util.Arrays.fill(mCount, 0);
                }
                // The up event repeats the position of the last move event.
                return;
            default:
                // Other actions carry no movement.
                return;
        }

        final int pointerCount = event.getPointerCount();
        int idBits = 0;
        for (int i = 0; i < pointerCount; i++) {
            final int id = event.getPointerId(i);
            if (id >= 0 && id <= MAX_POINTER_ID) {
                idBits |= 1 << id;
            }
        }
        // Pointers that are no longer down lose their history.
        int gone = mCurrentIdBits & ~idBits;
        while (gone != 0) {
            final int id = Integer.numberOfTrailingZeros(gone);
            mCount[id] = 0;
            gone &= gone - 1;
        }
        mCurrentIdBits = idBits;
        if (mActivePointerId < 0 || (idBits & (1 << mActivePointerId)) == 0) {
            mActivePointerId = idBits == 0 ? -1 : Integer.numberOfTrailingZeros(idBits);
        }

        final int historySize = event.getHistorySize();
        for (int h = 0; h < historySize; h++) {
            final long t = event.getHistoricalEventTimeNanos(h);
            for (int i = 0; i < pointerCount; i++) {
                addSample(event.getPointerId(i), t,
                        event.getHistoricalX(i, h), event.getHistoricalY(i, h));
            }
        }
        for (int i = 0; i < pointerCount; i++) {
            addSample(event.getPointerId(i), eventTime, event.getX(i), event.getY(i));
        }
        mLastEventTime = eventTime;
    }

    private void addSample(int id, long time, float x, float y) {
        if (id < 0 || id > MAX_POINTER_ID) {
            return;
        }
        if (mTime[id] == null) {
            mTime[id] = new long[HISTORY_SIZE];
            mX[id] = new float[HISTORY_SIZE];
            mY[id] = new float[HISTORY_SIZE];
        }
        final int head = mCount[id] == 0 ? 0 : (mHead[id] + 1) % HISTORY_SIZE;
        mTime[id][head] = time;
        mX[id][head] = x;
        mY[id][head] = y;
        mHead[id] = head;
        if (mCount[id] < HISTORY_SIZE) {
            mCount[id]++;
        }
    }

    public void computeCurrentVelocity(int units) {
        computeCurrentVelocity(units, Float.MAX_VALUE);
    }

    public void computeCurrentVelocity(int units, float maxVelocity) {
        for (int id = 0; id <= MAX_POINTER_ID; id++) {
            if (mCount[id] == 0) {
                mVelX[id] = 0f;
                mVelY[id] = 0f;
                continue;
            }
            final float scale = units / 1000f;
            mVelX[id] = clamp(estimate(id, mX[id]) * scale, maxVelocity);
            mVelY[id] = clamp(estimate(id, mY[id]) * scale, maxVelocity);
        }
    }

    private static float clamp(float v, float max) {
        return v < -max ? -max : (v > max ? max : v);
    }

    /**
     * Returns the velocity in pixels per second of one axis of pointer {@code id}: the
     * first derivative at the newest sample of a least-squares polynomial (degree 2, or less
     * with fewer samples) through the samples in the horizon. Times are in seconds relative to
     * the newest sample, as in AOSP.
     */
    private float estimate(int id, float[] pos) {
        final long[] times = mTime[id];
        final int head = mHead[id];
        final long newest = times[head];
        // Collect the usable samples, newest first.
        int m = 0;
        long prev = newest;
        double sx = 0, sy = 0, sxx = 0, sxy = 0, sx3 = 0, sx2y = 0, sx4 = 0;
        for (int k = 0; k < mCount[id]; k++) {
            final int i = (head - k + HISTORY_SIZE) % HISTORY_SIZE;
            final long t = times[i];
            if (newest - t > HORIZON_NANOS || prev - t > ASSUME_POINTER_STOPPED_NANOS) {
                break;
            }
            prev = t;
            final double xi = (t - newest) * 1e-9;
            final double yi = pos[i];
            final double xi2 = xi * xi;
            sx += xi;
            sy += yi;
            sxx += xi2;
            sxy += xi * yi;
            sx3 += xi2 * xi;
            sx2y += xi2 * yi;
            sx4 += xi2 * xi2;
            m++;
        }
        if (m < 2) {
            return 0f;
        }
        final double vSxx = sxx - sx * sx / m;
        final double vSxy = sxy - sx * sy / m;
        if (m == 2) {
            // Degree 1: straight line through the two samples.
            return vSxx == 0 ? 0f : (float) (vSxy / vSxx);
        }
        final double vSxx2 = sx3 - sx * sxx / m;
        final double vSx2y = sx2y - sxx * sy / m;
        final double vSx2x2 = sx4 - sxx * sxx / m;
        final double denominator = vSxx * vSx2x2 - vSxx2 * vSxx2;
        if (denominator == 0) {
            return 0f;
        }
        final double b = (vSxy * vSx2x2 - vSx2y * vSxx2) / denominator;
        return (float) b;
    }

    public float getAxisVelocity(int axis, int id) {
        if (id < 0 || id > MAX_POINTER_ID) {
            return 0f;
        }
        switch (axis) {
            case MotionEvent.AXIS_X:
                return mVelX[id];
            case MotionEvent.AXIS_Y:
                return mVelY[id];
            default:
                return 0f;
        }
    }

    public float getAxisVelocity(int axis) {
        return getAxisVelocity(axis, mActivePointerId);
    }

    public float getXVelocity() {
        return getAxisVelocity(MotionEvent.AXIS_X, mActivePointerId);
    }

    public float getXVelocity(int id) {
        return getAxisVelocity(MotionEvent.AXIS_X, id);
    }

    public float getYVelocity() {
        return getAxisVelocity(MotionEvent.AXIS_Y, mActivePointerId);
    }

    public float getYVelocity(int id) {
        return getAxisVelocity(MotionEvent.AXIS_Y, id);
    }

    public boolean isAxisSupported(int axis) {
        return axis == MotionEvent.AXIS_X || axis == MotionEvent.AXIS_Y;
    }
}
