/*
 * Copyright (C) 2015 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/webkit/WebMessage.java @ android-15.0.0_r36

package android.webkit;

/** A message for {@link WebView#postWebMessage}: its data and the ports it transfers. */
public class WebMessage {
    private String mData;
    private WebMessagePort[] mPorts;

    public WebMessage(String data) {
        mData = data;
    }

    public WebMessage(String data, WebMessagePort[] ports) {
        mData = data;
        mPorts = ports;
    }

    public String getData() {
        return mData;
    }

    public WebMessagePort[] getPorts() {
        return mPorts;
    }
}
