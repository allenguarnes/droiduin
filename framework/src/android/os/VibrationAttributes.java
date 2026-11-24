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
// Derived from AOSP frameworks/base/core/java/android/os/VibrationAttributes.java @ android-15.0.0_r36 (usage mapping from AudioAttributes)

package android.os;

/** What a vibration is for: its usage and flags (the desktop has no vibrator to apply them). */
public final class VibrationAttributes implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.VibrationAttributes> CREATOR =
            new android.os.Parcelable.Creator<VibrationAttributes>() {
                @Override
                public VibrationAttributes createFromParcel(android.os.Parcel in) {
                    return new VibrationAttributes(in.readInt(), in.readInt());
                }

                @Override
                public VibrationAttributes[] newArray(int size) {
                    return new VibrationAttributes[size];
                }
            };
    public static final int FLAG_BYPASS_INTERRUPTION_POLICY = 1;
    public static final int USAGE_ACCESSIBILITY = 66;
    public static final int USAGE_ALARM = 17;
    public static final int USAGE_CLASS_ALARM = 1;
    public static final int USAGE_CLASS_FEEDBACK = 2;
    public static final int USAGE_CLASS_MASK = 15;
    public static final int USAGE_CLASS_MEDIA = 3;
    public static final int USAGE_CLASS_UNKNOWN = 0;
    public static final int USAGE_COMMUNICATION_REQUEST = 65;
    public static final int USAGE_HARDWARE_FEEDBACK = 50;
    public static final int USAGE_IME_FEEDBACK = 82;
    public static final int USAGE_MEDIA = 19;
    public static final int USAGE_NOTIFICATION = 49;
    public static final int USAGE_PHYSICAL_EMULATION = 34;
    public static final int USAGE_RINGTONE = 33;
    public static final int USAGE_TOUCH = 18;
    public static final int USAGE_UNKNOWN = 0;
    private final int mUsage;
    private final int mFlags;

    VibrationAttributes(int usage, int flags) {
        mUsage = usage;
        mFlags = flags;
    }
    public static android.os.VibrationAttributes createForUsage(int p0) {
        return new Builder().setUsage(p0).build();
    }
    public int describeContents() {
        return 0;
    }
    public int getFlags() {
        return mFlags;
    }
    public int getUsage() {
        return mUsage;
    }
    public int getUsageClass() {
        return mUsage & USAGE_CLASS_MASK;
    }
    public boolean isFlagSet(int p0) {
        return (mFlags & p0) != 0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        p0.writeInt(mUsage);
        p0.writeInt(mFlags);
    }
    @Override
    public boolean equals(Object o) {
        return o instanceof VibrationAttributes v && v.mUsage == mUsage && v.mFlags == mFlags;
    }

    @Override
    public int hashCode() {
        return 31 * mUsage + mFlags;
    }

    @Override
    public String toString() {
        return "VibrationAttributes{mUsage=" + mUsage + ", mFlags=" + mFlags + "}";
    }

    public static final class Builder {
        private int mUsage = USAGE_UNKNOWN;
        private int mFlags;

        public Builder() {
        }
        public Builder(android.os.VibrationAttributes p0) {
            if (p0 != null) {
                mUsage = p0.mUsage;
                mFlags = p0.mFlags;
            }
        }
        public Builder(android.media.AudioAttributes p0) {
            // AOSP's mapping of audio usages to vibration usages.
            switch (p0.getUsage()) {
                case android.media.AudioAttributes.USAGE_NOTIFICATION:
                case android.media.AudioAttributes.USAGE_NOTIFICATION_EVENT:
                case android.media.AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_REQUEST:
                case android.media.AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT:
                case android.media.AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_DELAYED:
                    mUsage = USAGE_NOTIFICATION;
                    break;
                case android.media.AudioAttributes.USAGE_MEDIA:
                case android.media.AudioAttributes.USAGE_UNKNOWN:
                case android.media.AudioAttributes.USAGE_GAME:
                case android.media.AudioAttributes.USAGE_ASSISTANT:
                case android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE:
                    mUsage = USAGE_MEDIA;
                    break;
                case android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION:
                case android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING:
                case android.media.AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY:
                    mUsage = USAGE_COMMUNICATION_REQUEST;
                    break;
                case android.media.AudioAttributes.USAGE_ALARM:
                    mUsage = USAGE_ALARM;
                    break;
                case android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE:
                    mUsage = USAGE_RINGTONE;
                    break;
                case android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION:
                    mUsage = USAGE_TOUCH;
                    break;
                default:
                    mUsage = USAGE_UNKNOWN;
            }
            // AudioAttributes.FLAG_BYPASS_INTERRUPTION_POLICY (system API), 1 << 6.
            if ((p0.getFlags() & 0x40) != 0) {
                mFlags |= FLAG_BYPASS_INTERRUPTION_POLICY;
            }
        }
        public android.os.VibrationAttributes build() {
            return new VibrationAttributes(mUsage, mFlags);
        }
        public android.os.VibrationAttributes.Builder setFlags(int p0, int p1) {
            mFlags = (mFlags & ~p1) | (p0 & p1);
            return this;
        }
        public android.os.VibrationAttributes.Builder setUsage(int p0) {
            mUsage = p0;
            return this;
        }
    }
}
