/*
 * Copyright 2017 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/view/DisplayCutout.java @ android-15.0.0_r36

package android.view;

import android.graphics.Insets;
import android.graphics.Path;
import android.graphics.Rect;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The areas of a display that are not functional for showing content (camera notches, curved
 * waterfall edges). A desktop window has none: {@link WindowInsets#getDisplayCutout} and
 * {@link Display#getCutout} answer null, so instances come only from the app's own
 * constructors or {@link Builder}, and behave as AOSP's. The cutout path is the one given to
 * {@link Builder#setCutoutPath}; there are no device cutout specifications to parse.
 */
public final class DisplayCutout {
    private static final Rect ZERO_RECT = new Rect();
    private static final int BOUNDS_POSITION_LEFT = 0;
    private static final int BOUNDS_POSITION_TOP = 1;
    private static final int BOUNDS_POSITION_RIGHT = 2;
    private static final int BOUNDS_POSITION_BOTTOM = 3;
    private static final int BOUNDS_POSITION_LENGTH = 4;

    private final Rect mSafeInsets;
    private final Insets mWaterfallInsets;
    /** Left, top, right, bottom; empty rects where there is no cutout. */
    private final Rect[] mBounds;
    private final Path mCutoutPath;

    public DisplayCutout(Insets safeInsets, Rect boundLeft, Rect boundTop, Rect boundRight,
            Rect boundBottom) {
        this(safeInsets, boundLeft, boundTop, boundRight, boundBottom, Insets.NONE);
    }

    public DisplayCutout(Insets safeInsets, Rect boundLeft, Rect boundTop, Rect boundRight,
            Rect boundBottom, Insets waterfallInsets) {
        this(copy(safeInsets.toRect()), waterfallInsets,
                new Rect[] {copy(boundLeft), copy(boundTop), copy(boundRight), copy(boundBottom)},
                null);
    }

    @Deprecated
    public DisplayCutout(Rect safeInsets, List<Rect> boundingRects) {
        this(copy(safeInsets), Insets.NONE, copyAll(extractBoundsFromList(safeInsets, boundingRects)),
                null);
    }

    private DisplayCutout(Rect safeInsets, Insets waterfallInsets, Rect[] bounds, Path cutoutPath) {
        mSafeInsets = safeInsets;
        mWaterfallInsets = waterfallInsets == null ? Insets.NONE : waterfallInsets;
        mBounds = bounds;
        mCutoutPath = cutoutPath;
    }

    private static Rect copy(Rect r) {
        return r == null ? ZERO_RECT : new Rect(r);
    }

    private static Rect[] copyAll(Rect[] rects) {
        Rect[] out = new Rect[rects.length];
        for (int i = 0; i < rects.length; i++) {
            out[i] = copy(rects[i]);
        }
        return out;
    }

    /** AOSP: bounding rects sorted to the short edges the safe insets say the cutouts are on. */
    private static Rect[] extractBoundsFromList(Rect safeInsets, List<Rect> boundingRects) {
        Rect[] sortedBounds = new Rect[BOUNDS_POSITION_LENGTH];
        Arrays.fill(sortedBounds, ZERO_RECT);
        if (safeInsets != null && boundingRects != null) {
            // There is at most one non-functional area per short edge of the device, but none
            // on the long edges, so either a) safeInsets.top and safeInsets.bottom is 0, or
            // b) safeInsets.left and safeInset.right is 0.
            final boolean topBottomInset = safeInsets.top > 0 || safeInsets.bottom > 0;
            for (Rect bound : boundingRects) {
                if (topBottomInset) {
                    if (bound.top == 0) {
                        sortedBounds[BOUNDS_POSITION_TOP] = bound;
                    } else {
                        sortedBounds[BOUNDS_POSITION_BOTTOM] = bound;
                    }
                } else {
                    if (bound.left == 0) {
                        sortedBounds[BOUNDS_POSITION_LEFT] = bound;
                    } else {
                        sortedBounds[BOUNDS_POSITION_RIGHT] = bound;
                    }
                }
            }
        }
        return sortedBounds;
    }

    public Insets getWaterfallInsets() {
        return mWaterfallInsets;
    }

    public int getSafeInsetTop() {
        return mSafeInsets.top;
    }

    public int getSafeInsetBottom() {
        return mSafeInsets.bottom;
    }

    public int getSafeInsetLeft() {
        return mSafeInsets.left;
    }

    public int getSafeInsetRight() {
        return mSafeInsets.right;
    }

    /** Copies of the non-empty bounding rects, left, top, right, bottom. */
    public List<Rect> getBoundingRects() {
        List<Rect> result = new ArrayList<>();
        for (Rect bound : mBounds) {
            if (!bound.isEmpty()) {
                result.add(new Rect(bound));
            }
        }
        return result;
    }

    public Rect getBoundingRectLeft() {
        return new Rect(mBounds[BOUNDS_POSITION_LEFT]);
    }

    public Rect getBoundingRectTop() {
        return new Rect(mBounds[BOUNDS_POSITION_TOP]);
    }

    public Rect getBoundingRectRight() {
        return new Rect(mBounds[BOUNDS_POSITION_RIGHT]);
    }

    public Rect getBoundingRectBottom() {
        return new Rect(mBounds[BOUNDS_POSITION_BOTTOM]);
    }

    /** The {@link Builder#setCutoutPath} path, else null (as AOSP without a cutout spec). */
    public Path getCutoutPath() {
        return mCutoutPath;
    }

    @Override
    public int hashCode() {
        int result = 0;
        result = 48271 * result + mSafeInsets.hashCode();
        result = 48271 * result + Arrays.hashCode(mBounds);
        result = 48271 * result + mWaterfallInsets.hashCode();
        return result;
    }

    @Override
    public boolean equals(Object o) {
        if (o == this) {
            return true;
        }
        if (o instanceof DisplayCutout c) {
            return mSafeInsets.equals(c.mSafeInsets) && Arrays.equals(mBounds, c.mBounds)
                    && mWaterfallInsets.equals(c.mWaterfallInsets)
                    && mCutoutPath == c.mCutoutPath;
        }
        return false;
    }

    @Override
    public String toString() {
        return "DisplayCutout{insets=" + mSafeInsets
                + " waterfall=" + mWaterfallInsets
                + " boundingRect={Bounds=" + Arrays.toString(mBounds) + "}"
                + "}";
    }

    public static final class Builder {
        private Insets mSafeInsets = Insets.NONE;
        private Insets mWaterfallInsets = Insets.NONE;
        private Path mCutoutPath;
        private final Rect mBoundingRectLeft = new Rect();
        private final Rect mBoundingRectTop = new Rect();
        private final Rect mBoundingRectRight = new Rect();
        private final Rect mBoundingRectBottom = new Rect();

        public Builder() {
        }

        public DisplayCutout build() {
            return new DisplayCutout(mSafeInsets.toRect(), mWaterfallInsets,
                    new Rect[] {new Rect(mBoundingRectLeft), new Rect(mBoundingRectTop),
                            new Rect(mBoundingRectRight), new Rect(mBoundingRectBottom)},
                    mCutoutPath);
        }

        public Builder setSafeInsets(Insets safeInsets) {
            mSafeInsets = safeInsets;
            return this;
        }

        public Builder setWaterfallInsets(Insets waterfallInsets) {
            mWaterfallInsets = waterfallInsets;
            return this;
        }

        public Builder setBoundingRectLeft(Rect boundingRectLeft) {
            mBoundingRectLeft.set(boundingRectLeft);
            return this;
        }

        public Builder setBoundingRectTop(Rect boundingRectTop) {
            mBoundingRectTop.set(boundingRectTop);
            return this;
        }

        public Builder setBoundingRectRight(Rect boundingRectRight) {
            mBoundingRectRight.set(boundingRectRight);
            return this;
        }

        public Builder setBoundingRectBottom(Rect boundingRectBottom) {
            mBoundingRectBottom.set(boundingRectBottom);
            return this;
        }

        public Builder setCutoutPath(Path cutoutPath) {
            mCutoutPath = cutoutPath;
            return this;
        }
    }
}
