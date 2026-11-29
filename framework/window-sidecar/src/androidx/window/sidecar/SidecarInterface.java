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
// Derived from AOSP frameworks/base libs/WindowManager/Jetpack/window-sidecar-release.aar
// (androidx/window/sidecar/SidecarInterface.class) @ android-15.0.0_r36

package androidx.window.sidecar;

import android.os.IBinder;

/** The Sidecar interface: the legacy device side of Jetpack WindowManager. */
public interface SidecarInterface {
    /** Registers the support library as the callback for the device state changes. */
    void setSidecarCallback(SidecarCallback callback);

    /** Gets current information about the display features present within the application. */
    SidecarWindowLayoutInfo getWindowLayoutInfo(IBinder windowToken);

    /** Notifies the extension that a listener for the window layout of a window was added. */
    void onWindowLayoutChangeListenerAdded(IBinder windowToken);

    /** Notifies the extension that a listener for the window layout of a window was removed. */
    void onWindowLayoutChangeListenerRemoved(IBinder windowToken);

    /** Gets current device state. */
    SidecarDeviceState getDeviceState();

    /** Notifies the extension that a device state listener was added or removed. */
    void onDeviceStateListenersChanged(boolean isEmpty);

    /** Callback from the extension to the support library. */
    interface SidecarCallback {
        /** Called by the extension when the device state changes. */
        void onDeviceStateChanged(SidecarDeviceState newDeviceState);

        /** Called by the extension when the feature layout inside the window changes. */
        void onWindowLayoutChanged(IBinder windowToken, SidecarWindowLayoutInfo newLayout);
    }
}
