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
// Derived from AOSP frameworks/base libs/WindowManager/Jetpack/src/androidx/window/extensions/WindowExtensionsImpl.java @ android-15.0.0_r36

package androidx.window.extensions;

import android.app.Application;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.window.common.TaskFoldingFeatureProducer;
import androidx.window.extensions.area.WindowAreaComponent;
import androidx.window.extensions.embedding.ActivityEmbeddingComponent;
import androidx.window.extensions.embedding.SplitController;
import androidx.window.extensions.layout.WindowLayoutComponent;
import androidx.window.extensions.layout.WindowLayoutComponentImpl;

import java.util.Objects;

/**
 * The reference implementation of {@link WindowExtensions} and {@link WindowExtensionsProvider},
 * which provides OEM WindowManager Jetpack Extensions APIs.
 *
 * <p>Droiduin: vendor API level 7, the level AOSP's implementation reports on Android 15
 * without its later trunk flags; Activity Embedding for every app (a desktop window is a large
 * screen, where AOSP enables it without a target SDK check); no window areas (no rear display).
 */
class WindowExtensionsImpl implements WindowExtensions {

    private static final String TAG = "WindowExtensionsImpl";

    private static final int EXTENSIONS_VERSION_V7 = 7;

    private final Object mLock = new Object();
    private volatile TaskFoldingFeatureProducer mFoldingFeatureProducer;
    private volatile WindowLayoutComponentImpl mWindowLayoutComponent;
    private volatile SplitController mSplitController;

    WindowExtensionsImpl() {
        Log.i(TAG, "Initializing Window Extensions, vendor API level=" + getVendorApiLevel()
                + ", activity embedding enabled=true");
    }

    // TODO(b/241126279) Introduce constants to better version functionality
    @Override
    public int getVendorApiLevel() {
        return EXTENSIONS_VERSION_V7;
    }

    @NonNull
    private Application getApplication() {
        return Objects.requireNonNull(android.app.ActivityThread.currentApplication());
    }

    @NonNull
    private TaskFoldingFeatureProducer getFoldingFeatureProducer() {
        if (mFoldingFeatureProducer == null) {
            synchronized (mLock) {
                if (mFoldingFeatureProducer == null) {
                    mFoldingFeatureProducer = new TaskFoldingFeatureProducer();
                }
            }
        }
        return mFoldingFeatureProducer;
    }

    @NonNull
    private WindowLayoutComponentImpl getWindowLayoutComponentImpl() {
        if (mWindowLayoutComponent == null) {
            synchronized (mLock) {
                if (mWindowLayoutComponent == null) {
                    mWindowLayoutComponent = new WindowLayoutComponentImpl(getApplication(),
                            getFoldingFeatureProducer());
                }
            }
        }
        return mWindowLayoutComponent;
    }

    /**
     * Returns a reference implementation of the latest {@link WindowLayoutComponent}.
     *
     * The implementation must match the API level reported in
     * {@link WindowExtensions#getVendorApiLevel()}.
     *
     * @return {@link WindowLayoutComponent} OEM implementation
     */
    @NonNull
    @Override
    public WindowLayoutComponent getWindowLayoutComponent() {
        return getWindowLayoutComponentImpl();
    }

    /**
     * Returns a reference implementation of the latest {@link ActivityEmbeddingComponent} if the
     * device supports this feature, {@code null} otherwise.
     *
     * The implementation must match the API level reported in
     * {@link WindowExtensions#getVendorApiLevel()}.
     *
     * @return {@link ActivityEmbeddingComponent} OEM implementation.
     */
    @Nullable
    @Override
    public ActivityEmbeddingComponent getActivityEmbeddingComponent() {
        if (mSplitController == null) {
            synchronized (mLock) {
                if (mSplitController == null) {
                    mSplitController = new SplitController(getApplication(),
                            getWindowLayoutComponentImpl());
                }
            }
        }
        return mSplitController;
    }

    /** No window areas: a desktop window has no rear display to present on. */
    @Nullable
    @Override
    public WindowAreaComponent getWindowAreaComponent() {
        return null;
    }
}
