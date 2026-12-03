/*
 * Copyright (C) 2017 The Android Open Source Project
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
// Derived from AOSP frameworks/base/core/java/android/os/VibrationEffect.java and
// core/java/android/os/vibrator/StepSegment.java @ android-15.0.0_r36

package android.os;

/**
 * A vibration pattern. One-shots and waveforms keep their steps ({@link Composed}), which game
 * controllers' vibrators play ({@code android.hardware.input.InputDeviceVibrator}); the host
 * itself has no vibrator. Predefined effects and compositions of primitives, which no input
 * device plays either, are checked as AOSP checks them (VibrationEffect.Composition and
 * PrimitiveSegment) and keep nothing. Envelopes are not implemented.
 */
public abstract class VibrationEffect implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.VibrationEffect> CREATOR = null;
    public static final int DEFAULT_AMPLITUDE = -1;
    public static final int EFFECT_CLICK = 0;
    public static final int EFFECT_DOUBLE_CLICK = 1;
    public static final int EFFECT_HEAVY_CLICK = 5;
    public static final int EFFECT_TICK = 2;
    /** AOSP's {@code MAX_AMPLITUDE} (hidden). */
    private static final int MAX_AMPLITUDE = 255;
    VibrationEffect() {
    }

    /**
     * Steps of a constant amplitude (AOSP's {@code Composed} of {@code StepSegment}s): each
     * lasts its timing at its amplitude, 0..1 or {@link #DEFAULT_AMPLITUDE}; from
     * {@link #getRepeatIndex} again at the end, or -1 to stop there.
     */
    @droiduin.Internal
    public static final class Composed extends VibrationEffect {
        private final long[] mTimings;
        private final float[] mAmplitudes;
        private final int mRepeat;

        Composed(long[] timings, float[] amplitudes, int repeat) {
            mTimings = timings;
            mAmplitudes = amplitudes;
            mRepeat = repeat;
        }

        @droiduin.Internal
        public int getStepCount() {
            return mTimings.length;
        }

        @droiduin.Internal
        public long getDuration(int step) {
            return mTimings[step];
        }

        @droiduin.Internal
        public float getAmplitude(int step) {
            return mAmplitudes[step];
        }

        @droiduin.Internal
        public int getRepeatIndex() {
            return mRepeat;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Composed c && mRepeat == c.mRepeat
                    && java.util.Arrays.equals(mTimings, c.mTimings)
                    && java.util.Arrays.equals(mAmplitudes, c.mAmplitudes);
        }

        @Override
        public int hashCode() {
            return java.util.Arrays.hashCode(mTimings) * 31 + mRepeat;
        }

        @Override
        public String toString() {
            return "Composed{timings=" + java.util.Arrays.toString(mTimings) + ", amplitudes="
                    + java.util.Arrays.toString(mAmplitudes) + ", repeat=" + mRepeat + "}";
        }

        @Override
        public void writeToParcel(Parcel dest, int flags) {
        }
    }

    /** An effect that is never played. */
    private static final class Inert extends VibrationEffect {
        @Override
        public void writeToParcel(Parcel dest, int flags) {
        }
    }

    public static android.os.VibrationEffect createOneShot(long p0, int p1) {
        if (p1 == 0) {
            throw new IllegalArgumentException(
                    "amplitude must either be DEFAULT_AMPLITUDE, "
                            + "or between 1 and 255 inclusive (amplitude=" + p1 + ")");
        }
        return createWaveform(new long[] {p0}, new int[] {p1}, -1);
    }
    public static android.os.VibrationEffect createPredefined(int p0) {
        return new Inert();
    }
    public static android.os.VibrationEffect createRepeatingEffect(android.os.VibrationEffect p0) {
        throw new droiduin.NotImplemented("android.os.VibrationEffect#createRepeatingEffect(android.os.VibrationEffect)");
    }
    public static android.os.VibrationEffect createRepeatingEffect(android.os.VibrationEffect p0, android.os.VibrationEffect p1) {
        throw new droiduin.NotImplemented("android.os.VibrationEffect#createRepeatingEffect(android.os.VibrationEffect,android.os.VibrationEffect)");
    }
    /** Off and on in turn, starting off, at the default amplitude. */
    public static android.os.VibrationEffect createWaveform(long[] p0, int p1) {
        final int[] amplitudes = new int[p0.length];
        for (int i = 0; i < p0.length / 2; i++) {
            amplitudes[i * 2 + 1] = DEFAULT_AMPLITUDE;
        }
        return createWaveform(p0, amplitudes, p1);
    }
    /** Checked as AOSP's {@code Composed.validate} and {@code StepSegment.validate} check. */
    public static android.os.VibrationEffect createWaveform(long[] p0, int[] p1, int p2) {
        if (p0.length != p1.length) {
            throw new IllegalArgumentException(
                    "timing and amplitude arrays must be of equal length"
                            + " (timings.length=" + p0.length
                            + ", amplitudes.length=" + p1.length + ")");
        }
        final long[] timings = new long[p0.length];
        final float[] amplitudes = new float[p0.length];
        boolean hasNonZeroDuration = false;
        for (int i = 0; i < p0.length; i++) {
            // StepSegment keeps an int duration.
            timings[i] = (int) p0[i];
            if (timings[i] < 0) {
                throw new IllegalArgumentException(
                        "duration must be >= 0, got " + timings[i]);
            }
            hasNonZeroDuration |= timings[i] != 0;
            amplitudes[i] = p1[i] == DEFAULT_AMPLITUDE
                    ? DEFAULT_AMPLITUDE : (float) p1[i] / MAX_AMPLITUDE;
            if (p1[i] != DEFAULT_AMPLITUDE && (amplitudes[i] < 0f || amplitudes[i] > 1f)) {
                throw new IllegalArgumentException("amplitude is out of range of [0.0, 1.0] ("
                        + (amplitudes[i] < 0f ? "too low" : "too high") + ")");
            }
        }
        if (!hasNonZeroDuration) {
            throw new IllegalArgumentException("at least one timing must be non-zero");
        }
        if (p2 != -1 && (p2 < 0 || p2 > p0.length - 1)) {
            throw new IllegalArgumentException("repeat index must be within the bounds of the "
                    + "segments (segments.length=" + p0.length + ", index=" + p2 + ")");
        }
        return new Composed(timings, amplitudes, p2);
    }
    public int describeContents() {
        return 0;
    }
    public static android.os.VibrationEffect.Composition startComposition() {
        return new Composition();
    }
    public static final class BasicEnvelopeBuilder {
        public BasicEnvelopeBuilder() {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.BasicEnvelopeBuilder#<init>()");
        }
        public android.os.VibrationEffect.BasicEnvelopeBuilder addControlPoint(float p0, float p1, long p2) {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.BasicEnvelopeBuilder#addControlPoint(float,float,long)");
        }
        public android.os.VibrationEffect build() {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.BasicEnvelopeBuilder#build()");
        }
        public android.os.VibrationEffect.BasicEnvelopeBuilder setInitialSharpness(float p0) {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.BasicEnvelopeBuilder#setInitialSharpness(float)");
        }
    }
    public static final class Composition {
        public static final int DELAY_TYPE_PAUSE = 0;
        public static final int DELAY_TYPE_RELATIVE_START_OFFSET = 1;
        public static final int PRIMITIVE_CLICK = 1;
        public static final int PRIMITIVE_LOW_TICK = 8;
        public static final int PRIMITIVE_QUICK_FALL = 6;
        public static final int PRIMITIVE_QUICK_RISE = 4;
        public static final int PRIMITIVE_SLOW_RISE = 5;
        public static final int PRIMITIVE_SPIN = 3;
        public static final int PRIMITIVE_THUD = 2;
        public static final int PRIMITIVE_TICK = 7;
        /** Primitives added so far (AOSP's segments; only their count matters here). */
        private int mSize;

        Composition() {
        }
        public android.os.VibrationEffect.Composition addPrimitive(int p0) {
            return addPrimitive(p0, 1f, 0);
        }
        public android.os.VibrationEffect.Composition addPrimitive(int p0, float p1) {
            return addPrimitive(p0, p1, 0);
        }
        public android.os.VibrationEffect.Composition addPrimitive(int p0, float p1, int p2) {
            return addPrimitive(p0, p1, p2, DELAY_TYPE_PAUSE);
        }
        /** Checks the primitive as AOSP's PrimitiveSegment.validate does. */
        public android.os.VibrationEffect.Composition addPrimitive(int p0, float p1, int p2, int p3) {
            if (p0 < 0 || p0 > PRIMITIVE_LOW_TICK) {
                throw new IllegalArgumentException("primitiveId is out of range of [0, "
                        + PRIMITIVE_LOW_TICK + "] (" + (p0 < 0 ? "too low" : "too high") + ")");
            }
            if (Float.isNaN(p1)) {
                throw new IllegalArgumentException("scale must not be NaN");
            }
            if (p1 < 0f || p1 > 1f) {
                throw new IllegalArgumentException("scale is out of range of [0.0, 1.0] ("
                        + (p1 < 0f ? "too low" : "too high") + ")");
            }
            if (p2 < 0) {
                throw new IllegalArgumentException("delay must be >= 0, got " + p2);
            }
            mSize++;
            return this;
        }
        public android.os.VibrationEffect compose() {
            if (mSize == 0) {
                throw new IllegalStateException(
                        "Composition must have at least one element to compose.");
            }
            return new Inert();
        }
    }
    public static final class WaveformEnvelopeBuilder {
        public WaveformEnvelopeBuilder() {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.WaveformEnvelopeBuilder#<init>()");
        }
        public android.os.VibrationEffect.WaveformEnvelopeBuilder addControlPoint(float p0, float p1, long p2) {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.WaveformEnvelopeBuilder#addControlPoint(float,float,long)");
        }
        public android.os.VibrationEffect build() {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.WaveformEnvelopeBuilder#build()");
        }
        public android.os.VibrationEffect.WaveformEnvelopeBuilder setInitialFrequencyHz(float p0) {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.WaveformEnvelopeBuilder#setInitialFrequencyHz(float)");
        }
    }
}
