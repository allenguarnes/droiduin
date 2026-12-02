/*
 * Copyright (C) 2021 The Android Open Source Project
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

// Derived from AOSP frameworks/base/core/java/android/window/SizeConfigurationBuckets.java @ android-15.0.0_r36

package droiduin.app;

import static android.content.pm.ActivityInfo.CONFIG_SCREEN_LAYOUT;
import static android.content.pm.ActivityInfo.CONFIG_SCREEN_SIZE;
import static android.content.pm.ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE;

import android.content.res.Configuration;

import java.util.Arrays;

/**
 * The size thresholds an app's resources have qualifiers for (w/h/sw-dp, screen layout size
 * and long), which decide whether a size change "crosses" a bucket. Android's system server
 * keeps these per activity and drops size changes that cross none of them before deciding on
 * a relaunch ({@link #filterDiff}): resizing a window only relaunches an activity whose
 * resources could differ.
 */
final class SizeConfigurationBuckets {
    /** AOSP {@code Configuration.SCREENLAYOUT_COMPAT_NEEDED} (hidden). */
    private static final int SCREENLAYOUT_COMPAT_NEEDED = 0x10000000;

    private final int[] mHorizontal;
    private final int[] mVertical;
    private final int[] mSmallest;
    private final int[] mScreenLayoutSize;
    private final boolean mScreenLayoutLongSet;

    SizeConfigurationBuckets(Configuration[] sizeConfigurations) {
        int[] horizontal = new int[sizeConfigurations.length];
        int[] vertical = new int[sizeConfigurations.length];
        int[] smallest = new int[sizeConfigurations.length];
        int[] layoutSize = new int[sizeConfigurations.length];
        int nh = 0;
        int nv = 0;
        int ns = 0;
        int nl = 0;
        boolean screenLayoutLongSet = false;
        for (Configuration config : sizeConfigurations) {
            if (config.screenHeightDp != Configuration.SCREEN_HEIGHT_DP_UNDEFINED) {
                vertical[nv++] = config.screenHeightDp;
            }
            if (config.screenWidthDp != Configuration.SCREEN_WIDTH_DP_UNDEFINED) {
                horizontal[nh++] = config.screenWidthDp;
            }
            if (config.smallestScreenWidthDp
                    != Configuration.SMALLEST_SCREEN_WIDTH_DP_UNDEFINED) {
                smallest[ns++] = config.smallestScreenWidthDp;
            }
            int size = config.screenLayout & Configuration.SCREENLAYOUT_SIZE_MASK;
            if (size != Configuration.SCREENLAYOUT_SIZE_UNDEFINED) {
                layoutSize[nl++] = size;
            }
            if ((config.screenLayout & Configuration.SCREENLAYOUT_LONG_MASK)
                    != Configuration.SCREENLAYOUT_LONG_UNDEFINED) {
                screenLayoutLongSet = true;
            }
        }
        mHorizontal = distinct(horizontal, nh);
        mVertical = distinct(vertical, nv);
        mSmallest = distinct(smallest, ns);
        mScreenLayoutSize = distinct(layoutSize, nl);
        mScreenLayoutLongSet = screenLayoutLongSet;
    }

    private static int[] distinct(int[] values, int n) {
        return Arrays.stream(values, 0, n).distinct().sorted().toArray();
    }

    /**
     * {@code diff} without the screen size, smallest screen size and screen layout changes that
     * cross no threshold of {@code buckets} (all of them stay with null buckets).
     */
    static int filterDiff(int diff, Configuration oldConfig, Configuration newConfig,
            SizeConfigurationBuckets buckets) {
        if (buckets == null) {
            return diff;
        }
        final boolean nonSizeLayoutFieldsUnchanged =
                areNonSizeLayoutFieldsUnchanged(oldConfig.screenLayout, newConfig.screenLayout);
        if ((diff & CONFIG_SCREEN_SIZE) != 0) {
            final boolean crosses = crossesSizeThreshold(buckets.mHorizontal,
                    oldConfig.screenWidthDp, newConfig.screenWidthDp)
                    || crossesSizeThreshold(buckets.mVertical, oldConfig.screenHeightDp,
                            newConfig.screenHeightDp);
            if (!crosses) {
                diff &= ~CONFIG_SCREEN_SIZE;
            }
        }
        if ((diff & CONFIG_SMALLEST_SCREEN_SIZE) != 0
                && !crossesSizeThreshold(buckets.mSmallest, oldConfig.smallestScreenWidthDp,
                        newConfig.smallestScreenWidthDp)) {
            diff &= ~CONFIG_SMALLEST_SCREEN_SIZE;
        }
        if ((diff & CONFIG_SCREEN_LAYOUT) != 0 && nonSizeLayoutFieldsUnchanged) {
            if (!buckets.crossesScreenLayoutSizeThreshold(oldConfig, newConfig)
                    && !buckets.crossesScreenLayoutLongThreshold(oldConfig.screenLayout,
                            newConfig.screenLayout)) {
                diff &= ~CONFIG_SCREEN_LAYOUT;
            }
        }
        return diff;
    }

    private boolean crossesScreenLayoutSizeThreshold(Configuration firstConfig,
            Configuration secondConfig) {
        // If both the old and new screen layout are equal (both can be undefined), then no
        // threshold is crossed.
        if ((firstConfig.screenLayout & Configuration.SCREENLAYOUT_SIZE_MASK)
                == (secondConfig.screenLayout & Configuration.SCREENLAYOUT_SIZE_MASK)) {
            return false;
        }
        // Any time the new layout size is smaller than the old layout size, the activity has
        // crossed a size threshold because layout size represents the smallest possible size the
        // activity can occupy.
        if (!secondConfig.isLayoutSizeAtLeast(firstConfig.screenLayout
                & Configuration.SCREENLAYOUT_SIZE_MASK)) {
            return true;
        }
        // If the new layout size is at least as large as the old layout size, then check if the
        // new layout size has crossed a threshold.
        for (int screenLayoutSize : mScreenLayoutSize) {
            if (firstConfig.isLayoutSizeAtLeast(screenLayoutSize)
                    != secondConfig.isLayoutSizeAtLeast(screenLayoutSize)) {
                return true;
            }
        }
        return false;
    }

    private boolean crossesScreenLayoutLongThreshold(int firstScreenLayout,
            int secondScreenLayout) {
        return mScreenLayoutLongSet && (firstScreenLayout & Configuration.SCREENLAYOUT_LONG_MASK)
                != (secondScreenLayout & Configuration.SCREENLAYOUT_LONG_MASK);
    }

    private static boolean areNonSizeLayoutFieldsUnchanged(int oldScreenLayout,
            int newScreenLayout) {
        final int nonSizeRelatedFields = Configuration.SCREENLAYOUT_LAYOUTDIR_MASK
                | Configuration.SCREENLAYOUT_ROUND_MASK | SCREENLAYOUT_COMPAT_NEEDED;
        return (oldScreenLayout & nonSizeRelatedFields) == (newScreenLayout & nonSizeRelatedFields);
    }

    private static boolean crossesSizeThreshold(int[] thresholds, int firstDp, int secondDp) {
        for (int threshold : thresholds) {
            if ((firstDp < threshold && secondDp >= threshold)
                    || (firstDp >= threshold && secondDp < threshold)) {
                return true;
            }
        }
        return false;
    }
}
