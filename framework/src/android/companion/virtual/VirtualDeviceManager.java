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

// Derived from AOSP frameworks/base/core/java/android/companion/virtual/VirtualDeviceManager.java
// @ android-15.0.0_r36

package android.companion.virtual;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * System level service for creation and management of virtual devices.
 *
 * <p>Phones have the service ({@code config_enableVirtualDeviceManager} is on). Making a
 * virtual device needs {@code CREATE_VIRTUAL_DEVICE}, which only privileged apps hold, so none
 * exists here: the lists are empty and listeners are never called.
 */
public final class VirtualDeviceManager {
    private static final VirtualDeviceManager INSTANCE = new VirtualDeviceManager();

    private VirtualDeviceManager() {
    }

    @droiduin.Internal
    public static VirtualDeviceManager get() {
        return INSTANCE;
    }

    /**
     * Returns the details of all available virtual devices.
     *
     * <p>The returned objects are read-only representations that expose the properties of all
     * existing virtual devices.</p>
     */
    public List<VirtualDevice> getVirtualDevices() {
        return new ArrayList<>();
    }

    /**
     * Returns the details of the virtual device with the given ID, if any.
     *
     * @return the virtual device with the requested ID, or {@code null} if no such device exists or
     *   it has already been closed.
     */
    public VirtualDevice getVirtualDevice(int deviceId) {
        // Never a device: DEVICE_ID_INVALID and DEVICE_ID_DEFAULT are none, and no other exists.
        return null;
    }

    /**
     * Registers a virtual device listener to receive notifications when virtual devices are created
     * or closed.
     *
     * @param executor The executor where the listener is executed on.
     * @param listener The listener to add.
     * @see #unregisterVirtualDeviceListener
     */
    public void registerVirtualDeviceListener(Executor executor,
            VirtualDeviceListener listener) {
        Objects.requireNonNull(executor);
        Objects.requireNonNull(listener);
    }

    /**
     * Unregisters a virtual device listener previously registered with
     * {@link #registerVirtualDeviceListener}.
     *
     * @param listener The listener to unregister.
     * @see #registerVirtualDeviceListener
     */
    public void unregisterVirtualDeviceListener(VirtualDeviceListener listener) {
        Objects.requireNonNull(listener);
    }

    /**
     * Listener for available virtual devices.
     *
     * @see #registerVirtualDeviceListener
     */
    public interface VirtualDeviceListener {
        /**
         * Called whenever a new virtual device has been added to the system.
         *
         * @param deviceId The id of the virtual device that was added.
         */
        default void onVirtualDeviceCreated(int deviceId) {}

        /**
         * Called whenever a virtual device has been removed from the system.
         *
         * @param deviceId The id of the virtual device that was removed.
         */
        default void onVirtualDeviceClosed(int deviceId) {}
    }
}
