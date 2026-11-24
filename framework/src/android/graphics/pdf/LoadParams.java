/*
 * Copyright (C) 2024 The Android Open Source Project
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
// Derived from AOSP packages/providers/MediaProvider/pdf/framework/java/android/graphics/pdf/LoadParams.java @ android-15.0.0_r36

package android.graphics.pdf;

/** Options for opening a document: the password of an encrypted one. */
public final class LoadParams {
    private final String mPassword;

    private LoadParams(String password) {
        mPassword = password;
    }

    public String getPassword() {
        return mPassword;
    }

    public static final class Builder {
        private String mPassword;

        public Builder() {
        }

        public Builder setPassword(String password) {
            mPassword = password;
            return this;
        }

        public LoadParams build() {
            return new LoadParams(mPassword);
        }
    }
}
