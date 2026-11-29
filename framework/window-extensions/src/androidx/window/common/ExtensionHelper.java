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
// Derived from AOSP frameworks/base libs/WindowManager/Jetpack/src/androidx/window/common/ExtensionHelper.java @ android-15.0.0_r36

package androidx.window.common;

import android.graphics.Rect;

import androidx.annotation.NonNull;

/**
 * Util class for both Sidecar and Extensions.
 *
 * <p>Droiduin: no display rotation (the task window is the display, never rotated), so only
 * the transform into a window's space is kept.
 */
public final class ExtensionHelper {

    private ExtensionHelper() {
        // Util class, no instances should be created.
    }

    /**
     * Transforms {@code inOutRect}, in the task window's coordinates, into those of the window
     * of {@code bounds}; empty when it is outside it.
     */
    public static void transformToWindowSpaceRect(@NonNull Rect bounds, @NonNull Rect inOutRect) {
        if (!inOutRect.intersect(bounds)) {
            inOutRect.setEmpty();
            return;
        }
        inOutRect.offset(-bounds.left, -bounds.top);
    }

    /**
     * Returns {@code true} if the rectangle has 0 width and 0 height.
     */
    public static boolean isZero(@NonNull Rect rect) {
        return rect.height() == 0 && rect.width() == 0;
    }
}
