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
// Derived from AOSP frameworks/base libs/WindowManager/Jetpack/src/androidx/window/sidecar/SidecarImpl.java @ android-15.0.0_r36

package androidx.window.sidecar;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.os.IBinder;
import android.util.ArraySet;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.window.common.BaseDataProducer;
import androidx.window.common.EmptyLifecycleCallbacksAdapter;
import androidx.window.common.TaskFoldingFeatureProducer;
import androidx.window.common.layout.CommonFoldingFeature;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Reference implementation of androidx.window.sidecar OEM interface for use with
 * WindowManager Jetpack.
 *
 * <p>Droiduin: the features are the task window's ({@link TaskFoldingFeatureProducer}: the
 * Foldable preview's hinge), heard of again on every layout change and when an activity a
 * listener watches is created.
 */
class SidecarImpl implements SidecarInterface {

    private static final String TAG = "WindowManagerSidecar";

    @Nullable
    private SidecarCallback mSidecarCallback;
    private final ArraySet<IBinder> mWindowLayoutChangeListenerTokens = new ArraySet<>();
    private boolean mDeviceStateChangeListenerRegistered;
    @NonNull
    private List<CommonFoldingFeature> mStoredFeatures = new ArrayList<>();

    SidecarImpl(Context context) {
        ((Application) context.getApplicationContext())
                .registerActivityLifecycleCallbacks(new SidecarImpl.NotifyOnActivityCreated());
        BaseDataProducer<List<CommonFoldingFeature>> foldingFeatureProducer =
                new TaskFoldingFeatureProducer();
        foldingFeatureProducer.addDataChangedCallback(this::onDisplayFeaturesChanged);
    }

    @NonNull
    @Override
    public SidecarDeviceState getDeviceState() {
        return SidecarHelper.calculateDeviceState(mStoredFeatures);
    }

    @NonNull
    @Override
    public SidecarWindowLayoutInfo getWindowLayoutInfo(@NonNull IBinder windowToken) {
        return SidecarHelper.calculateWindowLayoutInfo(windowToken, mStoredFeatures);
    }

    @Override
    public void setSidecarCallback(@NonNull SidecarCallback sidecarCallback) {
        mSidecarCallback = sidecarCallback;
    }

    @Override
    public void onWindowLayoutChangeListenerAdded(@NonNull IBinder iBinder) {
        mWindowLayoutChangeListenerTokens.add(iBinder);
        onListenersChanged();
    }

    @Override
    public void onWindowLayoutChangeListenerRemoved(@NonNull IBinder iBinder) {
        mWindowLayoutChangeListenerTokens.remove(iBinder);
        onListenersChanged();
    }

    @Override
    public void onDeviceStateListenersChanged(boolean isEmpty) {
        mDeviceStateChangeListenerRegistered = !isEmpty;
        onListenersChanged();
    }

    private void setStoredFeatures(@NonNull List<CommonFoldingFeature> storedFeatures) {
        mStoredFeatures = Objects.requireNonNull(storedFeatures);
    }

    private void onDisplayFeaturesChanged(@NonNull List<CommonFoldingFeature> storedFeatures) {
        setStoredFeatures(storedFeatures);
        updateDeviceState(getDeviceState());
        for (IBinder windowToken : getWindowsListeningForLayoutChanges()) {
            SidecarWindowLayoutInfo newLayout = getWindowLayoutInfo(windowToken);
            updateWindowLayout(windowToken, newLayout);
        }
    }

    void updateDeviceState(@NonNull SidecarDeviceState newState) {
        if (mSidecarCallback != null) {
            try {
                mSidecarCallback.onDeviceStateChanged(newState);
            } catch (AbstractMethodError e) {
                Log.e(TAG, "App is using an outdated Window Jetpack library", e);
            }
        }
    }

    void updateWindowLayout(@NonNull IBinder windowToken,
            @NonNull SidecarWindowLayoutInfo newLayout) {
        if (mSidecarCallback != null) {
            try {
                mSidecarCallback.onWindowLayoutChanged(windowToken, newLayout);
            } catch (AbstractMethodError e) {
                Log.e(TAG, "App is using an outdated Window Jetpack library", e);
            }
        }
    }

    @NonNull
    private Set<IBinder> getWindowsListeningForLayoutChanges() {
        return mWindowLayoutChangeListenerTokens;
    }

    protected boolean hasListeners() {
        return !mWindowLayoutChangeListenerTokens.isEmpty() || mDeviceStateChangeListenerRegistered;
    }

    private void onListenersChanged() {
        if (hasListeners()) {
            onDisplayFeaturesChanged(mStoredFeatures);
        }
    }

    private final class NotifyOnActivityCreated extends EmptyLifecycleCallbacksAdapter {
        @Override
        public void onActivityCreated(@NonNull Activity activity,
                @Nullable Bundle savedInstanceState) {
            super.onActivityCreated(activity, savedInstanceState);
            IBinder token = activity.getWindow().getAttributes().token;
            if (token == null || mWindowLayoutChangeListenerTokens.contains(token)) {
                onDisplayFeaturesChanged(mStoredFeatures);
            }
        }
    }
}
