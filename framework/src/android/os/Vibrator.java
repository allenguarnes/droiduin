/*
 * Copyright (C) 2008 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/os/Vibrator.java @ android-15.0.0_r36

package android.os;

/**
 * A device vibrator. The host has none: the default one ({@link #NONE}, AOSP's
 * {@code NullVibrator}) reports no vibrator, supports no effects and accepts and drops every
 * request. Game controllers that rumble have their own
 * ({@code android.hardware.input.InputDeviceVibrator}). Every request comes to
 * {@link #vibrate(VibrationEffect, VibrationAttributes)}, as AOSP's come to its hidden
 * {@code vibrate(uid, ...)}; here it does nothing.
 */
public abstract class Vibrator {
    public static final int VIBRATION_EFFECT_SUPPORT_NO = 2;
    public static final int VIBRATION_EFFECT_SUPPORT_UNKNOWN = 0;
    public static final int VIBRATION_EFFECT_SUPPORT_YES = 1;
    /** The vibrator of a device without one. */
    static final Vibrator NONE = new Vibrator() {
        @Override
        public void cancel() {
        }

        @Override
        public boolean hasAmplitudeControl() {
            return false;
        }

        @Override
        public boolean hasVibrator() {
            return false;
        }
    };

    @droiduin.Internal
    public Vibrator() {
    }
    public final int areAllEffectsSupported(int... p0) {
        return VIBRATION_EFFECT_SUPPORT_NO;
    }
    public final boolean areAllPrimitivesSupported(int... p0) {
        return false;
    }
    public int[] areEffectsSupported(int... p0) {
        int[] out = new int[p0.length];
        java.util.Arrays.fill(out, VIBRATION_EFFECT_SUPPORT_NO);
        return out;
    }
    public boolean areEnvelopeEffectsSupported() {
        return false;
    }
    public boolean[] arePrimitivesSupported(int... p0) {
        return new boolean[p0.length];
    }
    public abstract void cancel();
    public android.os.vibrator.VibratorEnvelopeEffectInfo getEnvelopeEffectInfo() {
        throw new droiduin.NotImplemented("android.os.Vibrator#getEnvelopeEffectInfo()");
    }
    public android.os.vibrator.VibratorFrequencyProfile getFrequencyProfile() {
        return null;
    }
    public int getId() {
        return -1;
    }
    public int[] getPrimitiveDurations(int... p0) {
        return new int[p0.length];
    }
    public float getQFactor() {
        return Float.NaN;
    }
    public float getResonantFrequency() {
        return Float.NaN;
    }
    public abstract boolean hasAmplitudeControl();
    public abstract boolean hasVibrator();
    @Deprecated public void vibrate(long p0) {
        vibrate(p0, null);
    }
    @Deprecated public void vibrate(long p0, android.media.AudioAttributes p1) {
        try {
            // AOSP ignores all exceptions to stay compatible with pre-O implementations.
            vibrate(VibrationEffect.createOneShot(p0, VibrationEffect.DEFAULT_AMPLITUDE), p1);
        } catch (IllegalArgumentException iae) {
            android.util.Log.e("Vibrator", "Failed to create VibrationEffect", iae);
        }
    }
    @Deprecated public void vibrate(long[] p0, int p1) {
        vibrate(p0, p1, null);
    }
    @Deprecated public void vibrate(long[] p0, int p1, android.media.AudioAttributes p2) {
        if (p1 < -1 || p1 >= p0.length) {
            android.util.Log.e("Vibrator", "vibrate called with repeat index out of bounds"
                    + " (pattern.length=" + p0.length + ", index=" + p1 + ")");
            throw new ArrayIndexOutOfBoundsException();
        }
        try {
            vibrate(VibrationEffect.createWaveform(p0, p1), p2);
        } catch (IllegalArgumentException iae) {
            android.util.Log.e("Vibrator", "Failed to create VibrationEffect", iae);
        }
    }
    public void vibrate(android.os.VibrationEffect p0) {
        vibrate(p0, (VibrationAttributes) null);
    }
    @Deprecated public void vibrate(android.os.VibrationEffect p0, android.media.AudioAttributes p1) {
        vibrate(p0, (VibrationAttributes) null);
    }
    /** Where every request comes; the vibrators that play effects override it. */
    public void vibrate(android.os.VibrationEffect p0, android.os.VibrationAttributes p1) {
    }
}
