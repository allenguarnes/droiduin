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
// Derived from AOSP frameworks/av/media/libeffects/lvm/wrapper/Bundle/EffectBundle.cpp @ android-15.0.0_r36 (BassBoost and Virtualizer parameters)

package android.media.audiofx;

/**
 * BassBoost and Virtualizer of AOSP's effect bundle: a strength from 0 to 1000 (both report
 * strength support), and for the Virtualizer the bundle's virtualization queries. Like the
 * bundle it virtualizes mono and stereo for headphone-type devices; the output counts as wired
 * headphones (the desktop does not say what is plugged in).
 */
final class StrengthEngine extends EffectEngine {
    /** {@code audio_devices_t} values the bundle virtualizes for. */
    private static final int DEVICE_NONE = 0;
    private static final int DEVICE_WIRED_HEADSET = 0x4;
    private static final int DEVICE_WIRED_HEADPHONE = 0x8;
    private static final int DEVICE_A2DP_HEADPHONES = 0x100;
    private static final int DEVICE_USB_HEADSET = 0x4000000;
    private static final int DEVICE_BLE_HEADSET = 0x20000000;
    /** {@code AUDIO_CHANNEL_OUT_FRONT_LEFT/RIGHT}. */
    private static final int FRONT_LEFT = 0x1;
    private static final int FRONT_RIGHT = 0x2;

    private final boolean mVirtualizer;
    private short mStrength;
    private int mForcedDevice = DEVICE_NONE;

    StrengthEngine(int session, AudioEffect.Descriptor descriptor, int kind) {
        super(session, descriptor, kind);
        mVirtualizer = kind == NativeEffects.VIRTUALIZER;
        configure(0);
    }

    private static boolean deviceSupported(int device) {
        return device == DEVICE_WIRED_HEADSET || device == DEVICE_WIRED_HEADPHONE
                || device == DEVICE_A2DP_HEADPHONES || device == DEVICE_USB_HEADSET
                || device == DEVICE_BLE_HEADSET;
    }

    @Override
    int set(java.nio.ByteBuffer p, java.nio.ByteBuffer v) {
        if (p.remaining() != 4) {
            return AudioEffect.ERROR_BAD_VALUE;
        }
        int param = p.getInt(0);
        if (param == BassBoost.PARAM_STRENGTH) { // == Virtualizer.PARAM_STRENGTH
            if (v.remaining() < 2) {
                return AudioEffect.ERROR_BAD_VALUE;
            }
            mStrength = v.getShort(0);
            configure(Math.max(0, Math.min(1000, mStrength)));
            return AudioEffect.SUCCESS;
        }
        if (mVirtualizer && param == Virtualizer.PARAM_FORCE_VIRTUALIZATION_MODE) {
            if (v.remaining() < 4) {
                return AudioEffect.ERROR_BAD_VALUE;
            }
            int device = v.getInt(0);
            if (device != DEVICE_NONE && !deviceSupported(device)) {
                mForcedDevice = DEVICE_NONE;
                return AudioEffect.ERROR_BAD_VALUE;
            }
            mForcedDevice = device == DEVICE_NONE ? DEVICE_NONE : DEVICE_WIRED_HEADPHONE;
            return AudioEffect.SUCCESS;
        }
        return AudioEffect.ERROR_BAD_VALUE;
    }

    @Override
    int get(java.nio.ByteBuffer p, java.nio.ByteBuffer v) {
        if (p.remaining() < 4) {
            return AudioEffect.ERROR_BAD_VALUE;
        }
        int room = v.remaining();
        switch (p.getInt(0)) {
            case BassBoost.PARAM_STRENGTH_SUPPORTED:
                if (room != 4) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                v.putInt(0, 1);
                return 4;
            case BassBoost.PARAM_STRENGTH:
                if (room != 2) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                v.putShort(0, mStrength);
                return 2;
            default:
                break;
        }
        if (!mVirtualizer) {
            return AudioEffect.ERROR_BAD_VALUE;
        }
        switch (p.getInt(0)) {
            case Virtualizer.PARAM_VIRTUAL_SPEAKER_ANGLES: {
                if (p.remaining() < 12) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                int channels = Integer.bitCount(p.getInt(4));
                if (room < 12 * channels) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                if (channels < 1 || channels > 2 || !deviceSupported(p.getInt(8))) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                if (channels == 1) {
                    v.putInt(0, FRONT_LEFT).putInt(4, 0).putInt(8, 0);
                } else {
                    v.putInt(0, FRONT_LEFT).putInt(4, -90).putInt(8, 0);
                    v.putInt(12, FRONT_RIGHT).putInt(16, 90).putInt(20, 0);
                }
                return 12 * channels;
            }
            case Virtualizer.PARAM_VIRTUALIZATION_MODE:
                if (room != 4) {
                    return AudioEffect.ERROR_BAD_VALUE;
                }
                v.putInt(0, !isEnabled() ? DEVICE_NONE
                        : mForcedDevice != DEVICE_NONE ? mForcedDevice : DEVICE_WIRED_HEADPHONE);
                return 4;
            default:
                return AudioEffect.ERROR_BAD_VALUE;
        }
    }
}
