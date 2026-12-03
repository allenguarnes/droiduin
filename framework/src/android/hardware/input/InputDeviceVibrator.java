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
// Derived from AOSP frameworks/base/core/java/android/hardware/input/InputDeviceVibrator.java
// @ android-15.0.0_r36

package android.hardware.input;

import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;

/**
 * A vibrator of a game controller that rumbles ({@link droiduin.display.Gamepads}): one of its
 * two motors, or both ({@link #VIBRATOR_ID_ALL}), with amplitude control and no predefined
 * effects, as AOSP's. Whichever it is, a vibration plays on both motors, as AOSP's input
 * reader plays it. Only one-shots and waveforms play; {@link #cancel} stops this vibrator's own
 * vibration only.
 */
@droiduin.Internal
public final class InputDeviceVibrator extends Vibrator {
    /** AOSP {@code InputDevice.VIBRATOR_ID_ALL}: the vibrator of {@code getVibrator()}. */
    static final int VIBRATOR_ID_ALL = -1;

    private final int mDeviceId;
    private final int mVibratorId;
    /** Stands for AOSP's binder token: which vibrator started a vibration. */
    private final int mToken = droiduin.display.Gamepads.vibratorToken();

    InputDeviceVibrator(int deviceId, int vibratorId) {
        mDeviceId = deviceId;
        mVibratorId = vibratorId;
    }

    @Override
    public int getId() {
        return mVibratorId;
    }

    @Override
    public boolean hasVibrator() {
        return true;
    }

    @Override
    public boolean hasAmplitudeControl() {
        return true;
    }

    @Override
    public void vibrate(VibrationEffect effect, VibrationAttributes attributes) {
        droiduin.display.Gamepads.vibrate(mDeviceId, effect, mToken);
    }

    @Override
    public void cancel() {
        droiduin.display.Gamepads.cancelVibrate(mDeviceId, mToken);
    }

    /** The vibrator of a whole device ({@code InputDevice.getVibrator()}). */
    @droiduin.Internal
    public static Vibrator forDevice(int deviceId) {
        return new InputDeviceVibrator(deviceId, VIBRATOR_ID_ALL);
    }
}
