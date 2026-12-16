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
// Derived from AOSP
// frameworks/base/core/java/android/hardware/input/InputDeviceVibratorManager.java
// @ android-15.0.0_r36

package android.hardware.input;

import android.os.Vibrator;
import android.os.VibratorManager;

/**
 * The vibrators of a game controller that rumbles: the strong motor (id 0) and the weak one
 * (id 1), as AOSP's EventHub lists an evdev {@code FF_RUMBLE} device's. Each plays its
 * vibrations on both motors, as AOSP's do; {@link #cancel} stops the manager's own.
 */
@droiduin.Internal
public final class InputDeviceVibratorManager extends VibratorManager {
    private final int mDeviceId;
    private final int mToken = droiduin.display.Gamepads.vibratorToken();
    private final android.util.SparseArray<Vibrator> mVibrators = new android.util.SparseArray<>();

    @droiduin.Internal
    public InputDeviceVibratorManager(int deviceId) {
        mDeviceId = deviceId;
        for (int id : droiduin.display.Gamepads.vibratorIds(deviceId)) {
            mVibrators.put(id, new InputDeviceVibrator(deviceId, id));
        }
    }

    @Override
    public int[] getVibratorIds() {
        final int[] ids = new int[mVibrators.size()];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = mVibrators.keyAt(i);
        }
        return ids;
    }

    @Override
    public Vibrator getVibrator(int vibratorId) {
        final Vibrator v = mVibrators.get(vibratorId);
        return v != null ? v : VibratorManager.defaultVibrator();
    }

    /** Vibrator 0. */
    @Override
    public Vibrator getDefaultVibrator() {
        return mVibrators.size() > 0 ? mVibrators.valueAt(0) : VibratorManager.defaultVibrator();
    }

    @Override
    public void cancel() {
        droiduin.display.Gamepads.cancelVibrate(mDeviceId, mToken);
    }
}
