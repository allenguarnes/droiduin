/*
 * Copyright (C) 2011 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/view/AccessibilityInteractionController.java @ android-15.0.0_r36

package android.view;

import android.os.Message;

/**
 * The hidden AOSP class ({@code @hide}) that answers accessibility services' queries about a
 * window's view hierarchy, one per {@link ViewRootImpl}. Droiduin has no accessibility
 * services to answer, so no window makes one and no request message reaches the
 * {@code *UiThread} handlers, which do nothing here. Native libraries look the class and those
 * members up from their JNI_OnLoad (TikTok's network library). Not public API.
 */
@droiduin.Internal
public final class AccessibilityInteractionController {
    private final ViewRootImpl mViewRootImpl;

    public AccessibilityInteractionController(ViewRootImpl viewRootImpl) {
        mViewRootImpl = viewRootImpl;
    }

    /** AOSP: performs a service's action on a view; no service sends one here. */
    private void performAccessibilityActionUiThread(Message message) {
    }
}
