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
// Derived from AOSP frameworks/base/core/java/android/webkit/SslErrorHandler.java @ android-15.0.0_r36

package android.webkit;

import android.os.Handler;

/**
 * The answer to a certificate error ({@link WebViewClient#onReceivedSslError}). The WebView
 * hands out its own subclass; these defaults do nothing, as AOSP's.
 */
public class SslErrorHandler extends Handler {
    SslErrorHandler() {
    }

    /** Loads the page despite the error (remembered until {@link WebView#clearSslPreferences}). */
    public void proceed() {
    }

    /** Stops loading the page. */
    public void cancel() {
    }
}
