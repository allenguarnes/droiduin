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
// Derived from AOSP frameworks/base/core/java/android/view/DisplayEventReceiver.java @ android-15.0.0_r36

package android.view;

import android.os.Looper;
import android.os.MessageQueue;

/**
 * The hidden AOSP class ({@code @hide}) that receives display events (vsync) on a Looper's
 * thread. AOSP's {@link Choreographer} holds one, {@code mDisplayEventReceiver}, whose vsync
 * message it posts to the Looper; apps find that message in the queue by it (TikTok). Here
 * vsync comes from {@code droiduin.view.Frames} (Wayland frame callbacks), so this class holds
 * only the Looper's queue, as AOSP's does, and no native receiver. Not public API.
 */
@droiduin.Internal
public abstract class DisplayEventReceiver {
    private MessageQueue mMessageQueue;

    /** AOSP: a receiver whose events arrive on {@code looper}'s thread. */
    public DisplayEventReceiver(Looper looper) {
        if (looper == null) {
            throw new IllegalArgumentException("looper must not be null");
        }
        mMessageQueue = looper.getQueue();
    }

    /** AOSP {@code dispose}: the receiver gets no more events. */
    public void dispose() {
        mMessageQueue = null;
    }
}
