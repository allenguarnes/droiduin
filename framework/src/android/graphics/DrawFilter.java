/*
 * Copyright (C) 2008 The Android Open Source Project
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

// Derived from AOSP frameworks/base/graphics/java/android/graphics/DrawFilter.java @ android-15.0.0_r36

package android.graphics;

/**
 * A DrawFilter subclass can be installed in a Canvas. When it is present, it
 * can modify the paint that is used to draw (temporarily). With this, a filter
 * can disable/enable antialiasing, or change the color for everything this is
 * drawn.
 *
 * <p>Droiduin: there is no native filter object; a canvas applies the filter in Java to each
 * paint it records, as hwui's {@code SkiaCanvas::filterPaint} does to each paint it draws with.
 */
public class DrawFilter {
    /** {@link PaintFlagsDrawFilter}'s bits (hwui keeps them as uint16). */
    int mClearBits;
    int mSetBits;

    /** The Java paint flags a paint with {@code flags} draws with under this filter. */
    final int filterFlags(int flags) {
        return (flags & ~mClearBits) | mSetBits;
    }

    /** Whether the filter changes anything (hwui makes no native filter otherwise). */
    final boolean isNoOp() {
        return (mClearBits | mSetBits) == 0;
    }
}
