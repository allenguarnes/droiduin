/*
 * Copyright 2017 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/webkit/TracingConfig.java @ android-15.0.0_r36

package android.webkit;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** What {@link TracingController#start} records: categories and the buffer mode. */
public class TracingConfig {
    private int mPredefinedCategories;
    private final List<String> mCustomIncludedCategories = new ArrayList<String>();
    private int mTracingMode;

    public static final int CATEGORIES_NONE = 0;
    public static final int CATEGORIES_ALL = 1 << 0;
    public static final int CATEGORIES_ANDROID_WEBVIEW = 1 << 1;
    public static final int CATEGORIES_WEB_DEVELOPER = 1 << 2;
    public static final int CATEGORIES_INPUT_LATENCY = 1 << 3;
    public static final int CATEGORIES_RENDERING = 1 << 4;
    public static final int CATEGORIES_JAVASCRIPT_AND_RENDERING = 1 << 5;
    public static final int CATEGORIES_FRAME_VIEWER = 1 << 6;

    public static final int RECORD_UNTIL_FULL = 0;
    public static final int RECORD_CONTINUOUSLY = 1;

    TracingConfig(int predefinedCategories, List<String> customIncludedCategories,
            int tracingMode) {
        mPredefinedCategories = predefinedCategories;
        mCustomIncludedCategories.addAll(customIncludedCategories);
        mTracingMode = tracingMode;
    }

    public int getPredefinedCategories() {
        return mPredefinedCategories;
    }

    public List<String> getCustomIncludedCategories() {
        return mCustomIncludedCategories;
    }

    public int getTracingMode() {
        return mTracingMode;
    }

    public static class Builder {
        private int mPredefinedCategories = CATEGORIES_NONE;
        private final List<String> mCustomIncludedCategories = new ArrayList<String>();
        private int mTracingMode = RECORD_CONTINUOUSLY;

        public Builder() {}

        public TracingConfig build() {
            return new TracingConfig(mPredefinedCategories, mCustomIncludedCategories,
                    mTracingMode);
        }

        public Builder addCategories(int... predefinedCategories) {
            for (int categorySet : predefinedCategories) {
                mPredefinedCategories |= categorySet;
            }
            return this;
        }

        public Builder addCategories(String... categories) {
            for (String category : categories) {
                mCustomIncludedCategories.add(category);
            }
            return this;
        }

        public Builder addCategories(Collection<String> categories) {
            mCustomIncludedCategories.addAll(categories);
            return this;
        }

        public Builder setTracingMode(int tracingMode) {
            mTracingMode = tracingMode;
            return this;
        }
    }
}
