/*
 * Copyright (C) 2010 The Android Open Source Project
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
// Derived from AOSP frameworks/base/media/java/android/media/audiofx/AudioEffect.java @ android-15.0.0_r36 (effect type ids)

package android.media.audiofx;

/**
 * Audio effects. Droiduin has no effect engine: {@link #queryEffects} lists none, so the
 * platform pre-processing (echo canceler, noise suppressor, gain control) reports itself
 * unavailable and apps such as WebRTC fall back to their own software processing. The effect
 * type ids are AOSP's.
 */
public class AudioEffect {
    public static final String ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION = "android.media.action.CLOSE_AUDIO_EFFECT_CONTROL_SESSION";
    public static final String ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL = "android.media.action.DISPLAY_AUDIO_EFFECT_CONTROL_PANEL";
    public static final String ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION = "android.media.action.OPEN_AUDIO_EFFECT_CONTROL_SESSION";
    public static final int ALREADY_EXISTS = -2;
    public static final int CONTENT_TYPE_GAME = 2;
    public static final int CONTENT_TYPE_MOVIE = 1;
    public static final int CONTENT_TYPE_MUSIC = 0;
    public static final int CONTENT_TYPE_VOICE = 3;
    public static final String EFFECT_AUXILIARY = "Auxiliary";
    public static final String EFFECT_INSERT = "Insert";
    public static final String EFFECT_POST_PROCESSING = "Post Processing";
    public static final String EFFECT_PRE_PROCESSING = "Pre Processing";
    public static final java.util.UUID EFFECT_TYPE_AEC =
            java.util.UUID.fromString("7b491460-8d4d-11e0-bd61-0002a5d5c51b");
    public static final java.util.UUID EFFECT_TYPE_AGC =
            java.util.UUID.fromString("0a8abfe0-654c-11e0-ba26-0002a5d5c51b");
    public static final java.util.UUID EFFECT_TYPE_BASS_BOOST =
            java.util.UUID.fromString("0634f220-ddd4-11db-a0fc-0002a5d5c51b");
    public static final java.util.UUID EFFECT_TYPE_DYNAMICS_PROCESSING =
            java.util.UUID.fromString("7261676f-6d75-7369-6364-28e2fd3ac39e");
    public static final java.util.UUID EFFECT_TYPE_ENV_REVERB =
            java.util.UUID.fromString("c2e5d5f0-94bd-4763-9cac-4e234d06839e");
    public static final java.util.UUID EFFECT_TYPE_EQUALIZER =
            java.util.UUID.fromString("0bed4300-ddd6-11db-8f34-0002a5d5c51b");
    public static final java.util.UUID EFFECT_TYPE_HAPTIC_GENERATOR =
            java.util.UUID.fromString("1411e6d6-aecd-4021-a1cf-a6aceb0d71e5");
    public static final java.util.UUID EFFECT_TYPE_LOUDNESS_ENHANCER =
            java.util.UUID.fromString("fe3199be-aed0-413f-87bb-11260eb63cf1");
    public static final java.util.UUID EFFECT_TYPE_NS =
            java.util.UUID.fromString("58b4b260-8e06-11e0-aa8e-0002a5d5c51b");
    public static final java.util.UUID EFFECT_TYPE_PRESET_REVERB =
            java.util.UUID.fromString("47382d60-ddd8-11db-bf3a-0002a5d5c51b");
    public static final java.util.UUID EFFECT_TYPE_VIRTUALIZER =
            java.util.UUID.fromString("37cc2c00-dddd-11db-8577-0002a5d5c51b");
    public static final int ERROR = -1;
    public static final int ERROR_BAD_VALUE = -4;
    public static final int ERROR_DEAD_OBJECT = -7;
    public static final int ERROR_INVALID_OPERATION = -5;
    public static final int ERROR_NO_INIT = -3;
    public static final int ERROR_NO_MEMORY = -6;
    public static final String EXTRA_AUDIO_SESSION = "android.media.extra.AUDIO_SESSION";
    public static final String EXTRA_CONTENT_TYPE = "android.media.extra.CONTENT_TYPE";
    public static final String EXTRA_PACKAGE_NAME = "android.media.extra.PACKAGE_NAME";
    public static final int SUCCESS = 0;
    AudioEffect() {
    }
    protected void finalize() {
        release();
    }
    public android.media.audiofx.AudioEffect.Descriptor getDescriptor() throws java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.audiofx.AudioEffect#getDescriptor()");
    }
    public boolean getEnabled() throws java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.audiofx.AudioEffect#getEnabled()");
    }
    public int getId() throws java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.audiofx.AudioEffect#getId()");
    }
    public boolean hasControl() throws java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.audiofx.AudioEffect#hasControl()");
    }
    public static android.media.audiofx.AudioEffect.Descriptor[] queryEffects() {
        return new Descriptor[0];
    }
    public void release() {
        // Nothing to free: no effect is ever created.
    }
    public void setControlStatusListener(android.media.audiofx.AudioEffect.OnControlStatusChangeListener p0) {
        throw new droiduin.NotImplemented("android.media.audiofx.AudioEffect#setControlStatusListener(android.media.audiofx.AudioEffect.OnControlStatusChangeListener)");
    }
    public void setEnableStatusListener(android.media.audiofx.AudioEffect.OnEnableStatusChangeListener p0) {
        throw new droiduin.NotImplemented("android.media.audiofx.AudioEffect#setEnableStatusListener(android.media.audiofx.AudioEffect.OnEnableStatusChangeListener)");
    }
    public int setEnabled(boolean p0) throws java.lang.IllegalStateException {
        throw new droiduin.NotImplemented("android.media.audiofx.AudioEffect#setEnabled(boolean)");
    }
    public static class Descriptor {
        public String connectMode;
        public String implementor;
        public String name;
        public java.util.UUID type;
        public java.util.UUID uuid;
        public Descriptor() {
        }
        public Descriptor(String p0, String p1, String p2, String p3, String p4) {
            type = java.util.UUID.fromString(p0);
            uuid = java.util.UUID.fromString(p1);
            connectMode = p2;
            name = p3;
            implementor = p4;
        }
    }
    public static interface OnControlStatusChangeListener {
        public void onControlStatusChange(android.media.audiofx.AudioEffect p0, boolean p1);
    }
    public static interface OnEnableStatusChangeListener {
        public void onEnableStatusChange(android.media.audiofx.AudioEffect p0, boolean p1);
    }
}
