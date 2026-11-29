/*
 * Copyright (C) 2020 The Android Open Source Project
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
// Derived from AOSP frameworks/base libs/WindowManager/Jetpack/window-sidecar-release.aar
// (androidx/window/sidecar/SidecarDisplayFeature.class) @ android-15.0.0_r36

package androidx.window.sidecar;

import android.graphics.Rect;

/** A feature of the display: a fold or a hinge, and where it is in the window. */
public final class SidecarDisplayFeature {
    public static final int TYPE_FOLD = 1;
    public static final int TYPE_HINGE = 2;

    private final Rect mRect = new Rect();
    private int mType;

    public Rect getRect() {
        return mRect;
    }

    public void setRect(Rect rect) {
        mRect.set(rect);
    }

    public int getType() {
        return mType;
    }

    public void setType(int type) {
        mType = type;
    }
}
