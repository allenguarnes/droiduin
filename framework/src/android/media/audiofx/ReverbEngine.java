/*
 * Copyright (C) 2010-2010 NXP Software
 * Copyright (C) 2009 The Android Open Source Project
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
// Derived from AOSP frameworks/av/media/libeffects/lvm/wrapper/Reverb/EffectReverb.cpp @ android-15.0.0_r36 (reverb parameters, presets)

package android.media.audiofx;

/**
 * PresetReverb and EnvironmentalReverb as AOSP's reverb wrapper speaks them: a preset effect
 * takes only {@link PresetReverb#PARAM_PRESET} (none, then six rooms and halls defined in
 * environmental terms), an environmental one the ten I3DL2 parameters one by one or as a
 * packed 26-byte property block. Both drive the native reverb; auxiliary variants (session 0)
 * act as inserts on the whole output, so attaching players to them changes nothing.
 */
final class ReverbEngine extends EffectEngine {
    private static final int PARAMS = 10;
    private static final int PROPERTIES = 10;
    private static final int PROPERTY_SIZE = 26;
    /** Value size per parameter: 4 for times, 2 for levels and ratios. */
    private static final int[] SIZES = {2, 2, 4, 2, 2, 4, 2, 4, 2, 2};
    /** {@code sReverbPresets}: room, room HF, decay, decay HF ratio, reflections level and
     * delay, reverb level and delay, diffusion, density. */
    private static final int[][] PRESETS = {
        {-400, -600, 1100, 830, -400, 5, 500, 10, 1000, 1000}, // SMALLROOM
        {-400, -600, 1300, 830, -1000, 20, -200, 20, 1000, 1000}, // MEDIUMROOM
        {-400, -600, 1500, 830, -1600, 5, -1000, 40, 1000, 1000}, // LARGEROOM
        {-400, -600, 1800, 700, -1300, 15, -800, 30, 1000, 1000}, // MEDIUMHALL
        {-400, -600, 1800, 700, -2000, 30, -1400, 60, 1000, 1000}, // LARGEHALL
        {-400, -200, 1300, 900, 0, 2, 0, 10, 1000, 750}, // PLATE
    };
    /** No reverb: the wet level far below hearing. */
    private static final int[] SILENT = {-9600, 0, 1000, 1000, -9600, 0, -9600, 0, 1000, 1000};

    private final boolean mPreset;
    private short mPresetIndex = PresetReverb.PRESET_NONE;
    /** The wrapper's starting environment. */
    private final int[] mParams = {-6000, 0, 1490, 830, -9600, 0, -6000, 0, 1000, 1000};

    ReverbEngine(int session, AudioEffect.Descriptor descriptor, boolean preset) {
        super(session, descriptor, NativeEffects.REVERB);
        mPreset = preset;
        push();
    }

    private void push() {
        if (!mPreset) {
            configure(mParams);
        } else if (mPresetIndex == PresetReverb.PRESET_NONE) {
            configure(SILENT);
        } else {
            configure(PRESETS[mPresetIndex - 1]);
        }
    }

    private static int read(java.nio.ByteBuffer v, int at, int size) {
        return size == 4 ? v.getInt(at) : v.getShort(at);
    }

    @Override
    int set(java.nio.ByteBuffer p, java.nio.ByteBuffer v) {
        if (p.remaining() < 4) {
            return AudioEffect.ERROR_BAD_VALUE;
        }
        int param = p.getInt(0);
        if (mPreset) {
            if (param != PresetReverb.PARAM_PRESET || v.remaining() < 2) {
                return AudioEffect.ERROR_BAD_VALUE;
            }
            int preset = v.getShort(0) & 0xffff;
            if (preset > PresetReverb.PRESET_PLATE) {
                return AudioEffect.ERROR_BAD_VALUE;
            }
            mPresetIndex = (short) preset;
        } else if (param == PROPERTIES) {
            if (v.remaining() < PROPERTY_SIZE) {
                return AudioEffect.ERROR_BAD_VALUE;
            }
            for (int i = 0, at = 0; i < PARAMS; at += SIZES[i], i++) {
                mParams[i] = read(v, at, SIZES[i]);
            }
        } else if (param >= 0 && param < PARAMS) {
            if (v.remaining() < SIZES[param]) {
                return AudioEffect.ERROR_BAD_VALUE;
            }
            mParams[param] = read(v, 0, SIZES[param]);
        } else {
            return AudioEffect.ERROR_BAD_VALUE;
        }
        push();
        return AudioEffect.SUCCESS;
    }

    @Override
    int get(java.nio.ByteBuffer p, java.nio.ByteBuffer v) {
        if (p.remaining() < 4) {
            return AudioEffect.ERROR_BAD_VALUE;
        }
        int param = p.getInt(0);
        if (mPreset) {
            if (param != PresetReverb.PARAM_PRESET || v.remaining() < 2) {
                return AudioEffect.ERROR_BAD_VALUE;
            }
            v.putShort(0, mPresetIndex);
            return 2;
        }
        if (param == PROPERTIES) {
            if (v.remaining() != PROPERTY_SIZE) {
                return AudioEffect.ERROR_BAD_VALUE;
            }
            for (int i = 0, at = 0; i < PARAMS; at += SIZES[i], i++) {
                write(v, at, SIZES[i], mParams[i]);
            }
            return PROPERTY_SIZE;
        }
        if (param < 0 || param >= PARAMS || v.remaining() != SIZES[param]) {
            return AudioEffect.ERROR_BAD_VALUE;
        }
        write(v, 0, SIZES[param], mParams[param]);
        return SIZES[param];
    }

    private static void write(java.nio.ByteBuffer v, int at, int size, int value) {
        if (size == 4) {
            v.putInt(at, value);
        } else {
            v.putShort(at, (short) value);
        }
    }
}
