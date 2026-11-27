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
// Derived from AOSP frameworks/av/media/libeffects/lvm/wrapper/Bundle/EffectBundle.cpp and EffectBundle.h @ android-15.0.0_r36 (Equalizer parameters, bands, presets)

package android.media.audiofx;

/**
 * The equalizer of AOSP's effect bundle: five bands (60, 230, 910, 3600 and 14000 Hz) with
 * levels from -15 to +15 dB set in whole decibels, and its ten presets with their band levels.
 * The native engine runs a peaking filter per band.
 */
final class EqualizerEngine extends EffectEngine {
    private static final int BANDS = 5;
    private static final int PRESET_CUSTOM = -1;
    /** Equalizer's private PARAM_PROPERTIES. */
    private static final int PROPERTIES = 9;
    /** Band centers in Hz and band edges in mHz (EffectBundle.h). */
    private static final int[] CENTERS = {60, 230, 910, 3600, 14000};
    private static final int[][] FREQ_RANGES = {
        {30000, 120000}, {120001, 460000}, {460001, 1800000}, {1800001, 7000000},
        {7000001, 20000000},
    };
    private static final String[] PRESETS = {
        "Normal", "Classical", "Dance", "Flat", "Folk", "Heavy Metal", "Hip Hop", "Jazz", "Pop",
        "Rock",
    };
    /** EQNB_5BandSoftPresets: band levels in dB per preset. */
    private static final int[] PRESET_LEVELS = {
        3, 0, 0, 0, 3, // Normal
        5, 3, -2, 4, 4, // Classical
        6, 0, 2, 4, 1, // Dance
        0, 0, 0, 0, 0, // Flat
        3, 0, 0, 2, -1, // Folk
        4, 1, 9, 3, 0, // Heavy Metal
        5, 3, 0, 1, 3, // Hip Hop
        4, 2, -2, 2, 5, // Jazz
        -1, 2, 5, 1, -2, // Pop
        5, 3, -1, 3, 5, // Rock
    };

    private final int[] mGainDb = new int[BANDS];
    private int mPreset = PRESET_CUSTOM;

    EqualizerEngine(int session, AudioEffect.Descriptor descriptor) {
        super(session, descriptor, NativeEffects.EQUALIZER);
        // The bundle starts custom, with the first preset's levels.
        System.arraycopy(PRESET_LEVELS, 0, mGainDb, 0, BANDS);
        push();
    }

    private void push() {
        int[] mb = new int[BANDS];
        for (int i = 0; i < BANDS; i++) {
            mb[i] = mGainDb[i] * 100;
        }
        configure(mb);
    }

    private void setBandLevel(int band, short level) {
        mGainDb[band] = level > 0 ? (level + 50) / 100 : (level - 50) / 100;
        mPreset = PRESET_CUSTOM;
    }

    private void setPreset(int preset) {
        mPreset = preset;
        System.arraycopy(PRESET_LEVELS, preset * BANDS, mGainDb, 0, BANDS);
    }

    private static int band(int milliHertz) {
        if (milliHertz < FREQ_RANGES[0][0]) {
            return -1;
        }
        int band = 0;
        for (int i = 0; i < BANDS; i++) {
            if (milliHertz > FREQ_RANGES[i][0] && milliHertz <= FREQ_RANGES[i][1]) {
                band = i;
            }
        }
        return band;
    }

    @Override
    int set(java.nio.ByteBuffer p, java.nio.ByteBuffer v) {
        if (p.remaining() < 4) {
            return AudioEffect.ERROR_BAD_VALUE;
        }
        switch (p.getInt(0)) {
            case Equalizer.PARAM_CURRENT_PRESET: {
                if (v.remaining() < 2) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                int preset = v.getShort(0) & 0xffff;
                if (preset >= PRESETS.length) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                setPreset(preset);
                break;
            }
            case Equalizer.PARAM_BAND_LEVEL: {
                if (p.remaining() < 8 || v.remaining() < 2) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                int band = p.getInt(4);
                if (band < 0 || band >= BANDS) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                setBandLevel(band, v.getShort(0));
                break;
            }
            case PROPERTIES: {
                if (v.remaining() < 2) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                int preset = v.getShort(0);
                if (preset >= PRESETS.length) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                if (preset >= 0) {
                    setPreset(preset);
                } else {
                    if (v.remaining() < (2 + BANDS) * 2 || v.getShort(2) != BANDS) {
                        return AudioEffect.ERROR_BAD_VALUE;
                    }
                    for (int i = 0; i < BANDS; i++) {
                        setBandLevel(i, v.getShort(4 + 2 * i));
                    }
                }
                break;
            }
            default:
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
        int arg = p.remaining() >= 8 ? p.getInt(4) : Integer.MIN_VALUE;
        boolean hasArg = p.remaining() >= 8;
        int room = v.remaining();
        switch (param) {
            case Equalizer.PARAM_NUM_BANDS:
                return room < 2 ? AudioEffect.ERROR_BAD_VALUE : putShorts(v, BANDS);
            case Equalizer.PARAM_CURRENT_PRESET:
                return room < 2 ? AudioEffect.ERROR_BAD_VALUE : putShorts(v, mPreset);
            case Equalizer.PARAM_GET_NUM_OF_PRESETS:
                return room < 2 ? AudioEffect.ERROR_BAD_VALUE : putShorts(v, PRESETS.length);
            case Equalizer.PARAM_GET_BAND:
                if (!hasArg || room < 2) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                return putShorts(v, band(arg));
            case Equalizer.PARAM_BAND_LEVEL:
                if (!hasArg || room < 2 || arg < 0 || arg >= BANDS) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                return putShorts(v, mGainDb[arg] * 100);
            case Equalizer.PARAM_LEVEL_RANGE:
                return room < 4 ? AudioEffect.ERROR_BAD_VALUE : putShorts(v, -1500, 1500);
            case Equalizer.PARAM_BAND_FREQ_RANGE:
                if (!hasArg || room < 8 || arg < 0 || arg >= BANDS) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                v.putInt(0, FREQ_RANGES[arg][0]).putInt(4, FREQ_RANGES[arg][1]);
                return 8;
            case Equalizer.PARAM_CENTER_FREQ:
                if (!hasArg || room < 4 || arg < 0 || arg >= BANDS) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                v.putInt(0, CENTERS[arg] * 1000);
                return 4;
            case Equalizer.PARAM_GET_PRESET_NAME: {
                if (!hasArg || room < 1 || (arg < 0 && arg != PRESET_CUSTOM)
                        || arg >= PRESETS.length) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                // The name cut to fit with a NUL; the size leaves the NUL out (the AIDL-era
                // bundle counts it, which puts a stray U+0000 into getPresetName's strings).
                byte[] name = (arg == PRESET_CUSTOM ? "Custom" : PRESETS[arg])
                        .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
                int n = Math.min(name.length, room - 1);
                for (int i = 0; i < n; i++) {
                    v.put(i, name[i]);
                }
                v.put(n, (byte) 0);
                return n;
            }
            case PROPERTIES: {
                if (room < (2 + BANDS) * 2) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                v.putShort(0, (short) mPreset).putShort(2, (short) BANDS);
                for (int i = 0; i < BANDS; i++) {
                    v.putShort(4 + 2 * i, (short) (mGainDb[i] * 100));
                }
                return (2 + BANDS) * 2;
            }
            default:
                return AudioEffect.ERROR_BAD_VALUE;
        }
    }

    private static int putShorts(java.nio.ByteBuffer v, int... values) {
        for (int i = 0; i < values.length; i++) {
            v.putShort(2 * i, (short) values[i]);
        }
        return 2 * values.length;
    }
}
