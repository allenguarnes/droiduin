/*
 * Copyright (C) 2007 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/webkit/JsResult.java @ android-15.0.0_r36

package android.webkit;

/**
 * The answer to a page's JavaScript dialog ({@code alert}, {@code confirm}, the page-leave
 * dialog): the page waits until {@link #confirm} or {@link #cancel}; only the first counts.
 */
public class JsResult {
    /** Who waits for the answer. */
    interface ResultReceiver {
        void onJsResultComplete(JsResult result);
    }

    private final ResultReceiver mReceiver;
    private boolean mResult;
    private boolean mDone;

    JsResult(ResultReceiver receiver) {
        mReceiver = receiver;
    }

    /** Handles the dialog as cancelled ({@code confirm} returns false, {@code prompt} null). */
    public final void cancel() {
        mResult = false;
        wakeUp();
    }

    /** Handles the dialog as confirmed. */
    public final void confirm() {
        mResult = true;
        wakeUp();
    }

    final boolean getResult() {
        return mResult;
    }

    private void wakeUp() {
        if (!mDone) {
            mDone = true;
            mReceiver.onJsResultComplete(this);
        }
    }
}
