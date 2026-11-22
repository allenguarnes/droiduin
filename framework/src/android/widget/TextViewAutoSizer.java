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

// Derived from AOSP frameworks/base/core/java/android/widget/TextView.java @ android-15.0.0_r36 (auto-size)

package android.widget;

import android.content.res.TypedArray;
import android.text.TextPaint;
import android.util.DisplayMetrics;
import android.util.TypedValue;

/**
 * A TextView's auto-size state and algorithm (AOSP's, split out of TextView): the type, the
 * uniform configuration in px, and the sorted distinct sizes to pick from, either preset or
 * stepped from min to max; then the largest of them whose text fits the content box. The
 * TextView says whether it supports auto-sizing and whether its text fits at a size.
 */
final class TextViewAutoSizer {
    // Defaults (AOSP).
    private static final int DEFAULT_MIN_TEXT_SIZE_IN_SP = 12;
    private static final int DEFAULT_MAX_TEXT_SIZE_IN_SP = 112;
    private static final int DEFAULT_GRANULARITY_IN_PX = 1;
    static final float UNSET = -1f;

    private final TextView mView;
    private int mType = TextView.AUTO_SIZE_TEXT_TYPE_NONE;
    private boolean mNeedsAutoSize;
    private float mStepGranularityInPx = UNSET;
    private float mMinTextSizeInPx = UNSET;
    private float mMaxTextSizeInPx = UNSET;
    private int[] mTextSizesInPx = new int[0];
    private boolean mHasPresetValues;

    TextViewAutoSizer(TextView view) {
        mView = view;
    }

    int type() {
        return mType;
    }

    int minTextSize() {
        return Math.round(mMinTextSizeInPx);
    }

    int maxTextSize() {
        return Math.round(mMaxTextSizeInPx);
    }

    int stepGranularity() {
        return Math.round(mStepGranularityInPx);
    }

    int[] availableSizes() {
        return mTextSizesInPx;
    }

    boolean isEnabled() {
        return mView.isAutoSizeSupported() && mType != TextView.AUTO_SIZE_TEXT_TYPE_NONE;
    }

    /** After an explicit text size: don't auto-size on the next layout (AOSP). */
    void skipNext() {
        mNeedsAutoSize = false;
    }

    /**
     * The XML configuration: {@code type}, the uniform values in px ({@link #UNSET} for the
     * defaults) and an optional preset sizes array.
     */
    void configureFromXml(int type, float minPx, float maxPx, float stepPx,
            TypedArray presetSizes, DisplayMetrics dm) {
        mType = type;
        if (presetSizes != null) {
            setupUniformPresetSizes(presetSizes);
        }
        if (!mView.isAutoSizeSupported()) {
            mType = TextView.AUTO_SIZE_TEXT_TYPE_NONE;
        } else if (mType == TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM) {
            // Unset uniform values take the defaults, unless preset sizes were given.
            if (!mHasPresetValues) {
                if (minPx == UNSET) {
                    minPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                            DEFAULT_MIN_TEXT_SIZE_IN_SP, dm);
                }
                if (maxPx == UNSET) {
                    maxPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                            DEFAULT_MAX_TEXT_SIZE_IN_SP, dm);
                }
                if (stepPx == UNSET) {
                    stepPx = DEFAULT_GRANULARITY_IN_PX;
                }
                validateAndSetUniformConfiguration(minPx, maxPx, stepPx);
            }
            setupAutoSizeText();
        }
    }

    /** True when the TextView should auto-size now. */
    boolean setUniformWithConfiguration(int min, int max, int step, int unit,
            DisplayMetrics dm) {
        if (!mView.isAutoSizeSupported()) {
            return false;
        }
        validateAndSetUniformConfiguration(TypedValue.applyDimension(unit, min, dm),
                TypedValue.applyDimension(unit, max, dm), TypedValue.applyDimension(unit, step, dm));
        return setupAutoSizeText();
    }

    /** True when the TextView should auto-size now. */
    boolean setUniformWithPresetSizes(int[] sizes, int unit, DisplayMetrics dm) {
        if (!mView.isAutoSizeSupported()) {
            return false;
        }
        if (sizes.length > 0) {
            int[] px;
            if (unit == TypedValue.COMPLEX_UNIT_PX) {
                px = java.util.Arrays.copyOf(sizes, sizes.length);
            } else {
                px = new int[sizes.length];
                for (int i = 0; i < sizes.length; i++) {
                    px[i] = Math.round(TypedValue.applyDimension(unit, sizes[i], dm));
                }
            }
            mTextSizesInPx = cleanupPresetSizes(px);
            if (!setupUniformPresetSizesConfiguration()) {
                throw new IllegalArgumentException("None of the preset sizes is valid: "
                        + java.util.Arrays.toString(sizes));
            }
        } else {
            mHasPresetValues = false;
        }
        return setupAutoSizeText();
    }

    /** True when the TextView should auto-size now. */
    boolean setTypeWithDefaults(int type, DisplayMetrics dm) {
        if (!mView.isAutoSizeSupported()) {
            return false;
        }
        switch (type) {
            case TextView.AUTO_SIZE_TEXT_TYPE_NONE:
                clearConfiguration();
                return false;
            case TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM:
                validateAndSetUniformConfiguration(
                        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                                DEFAULT_MIN_TEXT_SIZE_IN_SP, dm),
                        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                                DEFAULT_MAX_TEXT_SIZE_IN_SP, dm),
                        DEFAULT_GRANULARITY_IN_PX);
                return setupAutoSizeText();
            default:
                throw new IllegalArgumentException("Unknown auto-size text type: " + type);
        }
    }

    private void setupUniformPresetSizes(TypedArray textSizes) {
        final int length = textSizes.length();
        if (length > 0) {
            final int[] parsed = new int[length];
            for (int i = 0; i < length; i++) {
                parsed[i] = textSizes.getDimensionPixelSize(i, -1);
            }
            mTextSizesInPx = cleanupPresetSizes(parsed);
            setupUniformPresetSizesConfiguration();
        }
    }

    private boolean setupUniformPresetSizesConfiguration() {
        final int length = mTextSizesInPx.length;
        mHasPresetValues = length > 0;
        if (mHasPresetValues) {
            mType = TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM;
            mMinTextSizeInPx = mTextSizesInPx[0];
            mMaxTextSizeInPx = mTextSizesInPx[length - 1];
            mStepGranularityInPx = UNSET;
        }
        return mHasPresetValues;
    }

    private void validateAndSetUniformConfiguration(float minPx, float maxPx, float stepPx) {
        if (minPx <= 0) {
            throw new IllegalArgumentException("Minimum auto-size text size (" + minPx
                    + "px) is less or equal to (0px)");
        }
        if (maxPx <= minPx) {
            throw new IllegalArgumentException("Maximum auto-size text size (" + maxPx
                    + "px) is less or equal to minimum auto-size text size (" + minPx + "px)");
        }
        if (stepPx <= 0) {
            throw new IllegalArgumentException("The auto-size step granularity (" + stepPx
                    + "px) is less or equal to (0px)");
        }
        mType = TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM;
        mMinTextSizeInPx = minPx;
        mMaxTextSizeInPx = maxPx;
        mStepGranularityInPx = stepPx;
        mHasPresetValues = false;
    }

    private void clearConfiguration() {
        mType = TextView.AUTO_SIZE_TEXT_TYPE_NONE;
        mMinTextSizeInPx = UNSET;
        mMaxTextSizeInPx = UNSET;
        mStepGranularityInPx = UNSET;
        mTextSizesInPx = new int[0];
        mNeedsAutoSize = false;
    }

    /** Distinct sorted positive values. */
    private static int[] cleanupPresetSizes(int[] values) {
        java.util.Arrays.sort(values);
        return java.util.Arrays.stream(values).filter(v -> v > 0).distinct().toArray();
    }

    private boolean setupAutoSizeText() {
        if (isEnabled()) {
            // Step from min to max unless preset sizes were given.
            if (!mHasPresetValues || mTextSizesInPx.length == 0) {
                final int count = ((int) Math.floor((mMaxTextSizeInPx - mMinTextSizeInPx)
                        / mStepGranularityInPx)) + 1;
                final int[] sizes = new int[count];
                for (int i = 0; i < count; i++) {
                    sizes[i] = Math.round(mMinTextSizeInPx + (i * mStepGranularityInPx));
                }
                mTextSizesInPx = cleanupPresetSizes(sizes);
            }
            mNeedsAutoSize = true;
        } else {
            mNeedsAutoSize = false;
        }
        return mNeedsAutoSize;
    }

    /**
     * The largest available size whose text fits a {@code width} x {@code height} content box,
     * or -1 when there is nothing to do (disabled, skipped once, or no space).
     */
    float autoSize(int width, int height) {
        if (!isEnabled()) {
            return -1;
        }
        float size = -1;
        if (mNeedsAutoSize && width > 0 && height > 0) {
            size = findLargestTextSizeWhichFits(width, height);
        } else if (mNeedsAutoSize) {
            return -1;
        }
        // Always auto-size on the next layout; callers that must not set this to false.
        mNeedsAutoSize = true;
        return size;
    }

    /** Binary search over the available sizes (AOSP's, including its index bookkeeping). */
    private int findLargestTextSizeWhichFits(int width, int height) {
        final int count = mTextSizesInPx.length;
        if (count == 0) {
            throw new IllegalStateException("No available text sizes to choose from.");
        }
        int best = 0;
        int low = 1;
        int high = count - 1;
        final TextPaint probe = new TextPaint(mView.getPaint());
        while (low <= high) {
            final int mid = (low + high) / 2;
            if (mView.textFitsAt(probe, mTextSizesInPx[mid], width, height)) {
                best = low;
                low = mid + 1;
            } else {
                high = mid - 1;
                best = high;
            }
        }
        return mTextSizesInPx[best];
    }
}
