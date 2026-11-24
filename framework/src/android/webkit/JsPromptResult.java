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
// Derived from AOSP frameworks/base/core/java/android/webkit/JsPromptResult.java @ android-15.0.0_r36

package android.webkit;

/** The answer to a page's {@code prompt}: {@link #confirm(String)} with the text. */
public class JsPromptResult extends JsResult {
    private String mStringResult;

    JsPromptResult(ResultReceiver receiver) {
        super(receiver);
    }

    /** Handles the prompt as confirmed with {@code result} as the user's input. */
    public void confirm(String result) {
        mStringResult = result;
        confirm();
    }

    String getStringResult() {
        return mStringResult;
    }
}
