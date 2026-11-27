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
// Derived from AOSP frameworks/base/media/java/android/media/audiofx/AudioEffect.java @ android-15.0.0_r36

package android.media.audiofx;

/**
 * An audio effect attached to an audio session (0 = the global output mix). AOSP's class over
 * Droiduin's engine ({@link EffectEngine}) instead of AudioFlinger: the effects listed by
 * {@link #queryEffects} (equalizer, bass boost, virtualizer, loudness enhancer, reverbs,
 * visualizer) run natively on the session's streams. Platform pre-processing (echo canceler,
 * noise suppressor, gain control), dynamics processing and haptics are not provided, so those
 * report themselves unavailable and apps fall back as on devices without them. The hidden
 * members AOSP's subclasses use stay public (marked internal) for apps that reach them by
 * reflection.
 */
public class AudioEffect {
    private static final String TAG = "AudioEffect-JAVA";

    public static final java.util.UUID EFFECT_TYPE_ENV_REVERB =
            java.util.UUID.fromString("c2e5d5f0-94bd-4763-9cac-4e234d06839e");
    public static final java.util.UUID EFFECT_TYPE_PRESET_REVERB =
            java.util.UUID.fromString("47382d60-ddd8-11db-bf3a-0002a5d5c51b");
    public static final java.util.UUID EFFECT_TYPE_EQUALIZER =
            java.util.UUID.fromString("0bed4300-ddd6-11db-8f34-0002a5d5c51b");
    public static final java.util.UUID EFFECT_TYPE_BASS_BOOST =
            java.util.UUID.fromString("0634f220-ddd4-11db-a0fc-0002a5d5c51b");
    public static final java.util.UUID EFFECT_TYPE_VIRTUALIZER =
            java.util.UUID.fromString("37cc2c00-dddd-11db-8577-0002a5d5c51b");
    public static final java.util.UUID EFFECT_TYPE_AGC =
            java.util.UUID.fromString("0a8abfe0-654c-11e0-ba26-0002a5d5c51b");
    public static final java.util.UUID EFFECT_TYPE_AEC =
            java.util.UUID.fromString("7b491460-8d4d-11e0-bd61-0002a5d5c51b");
    public static final java.util.UUID EFFECT_TYPE_NS =
            java.util.UUID.fromString("58b4b260-8e06-11e0-aa8e-0002a5d5c51b");
    public static final java.util.UUID EFFECT_TYPE_LOUDNESS_ENHANCER =
            java.util.UUID.fromString("fe3199be-aed0-413f-87bb-11260eb63cf1");
    public static final java.util.UUID EFFECT_TYPE_DYNAMICS_PROCESSING =
            java.util.UUID.fromString("7261676f-6d75-7369-6364-28e2fd3ac39e");
    public static final java.util.UUID EFFECT_TYPE_HAPTIC_GENERATOR =
            java.util.UUID.fromString("1411e6d6-aecd-4021-a1cf-a6aceb0d71e5");
    @droiduin.Internal
    public static final java.util.UUID EFFECT_TYPE_NULL =
            java.util.UUID.fromString("ec7178ec-e5e1-4432-a3f4-4657e6795210");

    @droiduin.Internal
    public static final int STATE_UNINITIALIZED = 0;
    @droiduin.Internal
    public static final int STATE_INITIALIZED = 1;
    @droiduin.Internal
    public static final int NATIVE_EVENT_CONTROL_STATUS = 0;
    @droiduin.Internal
    public static final int NATIVE_EVENT_ENABLED_STATUS = 1;
    @droiduin.Internal
    public static final int NATIVE_EVENT_PARAMETER_CHANGED = 2;

    public static final int SUCCESS = 0;
    public static final int ERROR = -1;
    public static final int ALREADY_EXISTS = -2;
    public static final int ERROR_NO_INIT = -3;
    public static final int ERROR_BAD_VALUE = -4;
    public static final int ERROR_INVALID_OPERATION = -5;
    public static final int ERROR_NO_MEMORY = -6;
    public static final int ERROR_DEAD_OBJECT = -7;

    public static class Descriptor {
        public java.util.UUID type;
        public java.util.UUID uuid;
        public String connectMode;
        public String name;
        public String implementor;

        public Descriptor() {
        }

        public Descriptor(String type, String uuid, String connectMode, String name,
                String implementor) {
            this.type = java.util.UUID.fromString(type);
            this.uuid = java.util.UUID.fromString(uuid);
            this.connectMode = connectMode;
            this.name = name;
            this.implementor = implementor;
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(type, uuid, connectMode, name, implementor);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof Descriptor)) {
                return false;
            }
            Descriptor that = (Descriptor) o;
            return type.equals(that.type) && uuid.equals(that.uuid)
                    && connectMode.equals(that.connectMode) && name.equals(that.name)
                    && implementor.equals(that.implementor);
        }
    }

    public static final String EFFECT_INSERT = "Insert";
    public static final String EFFECT_AUXILIARY = "Auxiliary";
    public static final String EFFECT_PRE_PROCESSING = "Pre Processing";
    public static final String EFFECT_POST_PROCESSING = "Post Processing";

    private int mState = STATE_UNINITIALIZED;
    private final Object mStateLock = new Object();
    private int mId;
    private Descriptor mDescriptor;
    private EffectEngine mEngine;
    private OnEnableStatusChangeListener mEnableStatusChangeListener = null;
    private OnControlStatusChangeListener mControlChangeStatusListener = null;
    private OnParameterChangeListener mParameterChangeListener = null;
    private final Object mListenerLock = new Object();
    private volatile android.os.Handler mNativeEventHandler = null;

    /** For the platform pre-processing classes, whose instances are never created. */
    AudioEffect() {
    }

    /** An effect of {@code type} that is not provided: fails as AOSP for a missing type. */
    AudioEffect(java.util.UUID type) {
        throw new IllegalArgumentException("Effect type: " + type + " not supported.");
    }

    /** What instance members of an unprovided effect would throw (never reached). */
    static IllegalStateException uninitialized() {
        return new IllegalStateException("AudioEffect not initialized");
    }

    @droiduin.Internal
    public AudioEffect(java.util.UUID type, java.util.UUID uuid, int priority, int audioSession)
            throws IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        mEngine = EffectEngine.attach(type, uuid, priority, audioSession, this);
        if (mEngine == null) {
            android.util.Log.e(TAG, "Error code " + ERROR_BAD_VALUE
                    + " when initializing AudioEffect.");
            throw new IllegalArgumentException("Effect type: " + type + " not supported.");
        }
        mId = mEngine.mId;
        mDescriptor = mEngine.mDescriptor;
        synchronized (mStateLock) {
            mState = STATE_INITIALIZED;
        }
    }

    public void release() {
        synchronized (mStateLock) {
            if (mEngine != null) {
                mEngine.detach(this);
            }
            mState = STATE_UNINITIALIZED;
        }
    }

    @Override
    protected void finalize() {
        release();
    }

    public Descriptor getDescriptor() throws IllegalStateException {
        checkState("getDescriptor()");
        return mDescriptor;
    }

    public static Descriptor[] queryEffects() {
        Descriptor[] all = EffectEngine.DESCRIPTORS;
        Descriptor[] copy = new Descriptor[all.length];
        for (int i = 0; i < all.length; i++) {
            Descriptor d = all[i];
            copy[i] = new Descriptor(d.type.toString(), d.uuid.toString(), d.connectMode, d.name,
                    d.implementor);
        }
        return copy;
    }

    @droiduin.Internal
    public static Descriptor[] queryPreProcessings(int audioSession) {
        // No pre-processing is ever attached to capture sessions.
        return new Descriptor[0];
    }

    @droiduin.Internal
    public static boolean isEffectTypeAvailable(java.util.UUID type) {
        for (Descriptor d : queryEffects()) {
            if (d.type.equals(type)) {
                return true;
            }
        }
        return false;
    }

    public int setEnabled(boolean enabled) throws IllegalStateException {
        checkState("setEnabled()");
        return mEngine.setEnabled(this, enabled);
    }

    @droiduin.Internal
    public int setParameter(byte[] param, byte[] value) throws IllegalStateException {
        checkState("setParameter()");
        if (param.length == 0 || value.length == 0) {
            return ERROR_BAD_VALUE;
        }
        return mEngine.setParameter(this, param, value);
    }

    @droiduin.Internal
    public int setParameter(int param, int value) throws IllegalStateException {
        return setParameter(intToByteArray(param), intToByteArray(value));
    }

    @droiduin.Internal
    public int setParameter(int param, short value) throws IllegalStateException {
        return setParameter(intToByteArray(param), shortToByteArray(value));
    }

    @droiduin.Internal
    public int setParameter(int param, byte[] value) throws IllegalStateException {
        return setParameter(intToByteArray(param), value);
    }

    @droiduin.Internal
    public int setParameter(int[] param, int[] value) throws IllegalStateException {
        if (param.length > 2 || value.length > 2) {
            return ERROR_BAD_VALUE;
        }
        byte[] v = intToByteArray(value[0]);
        if (value.length > 1) {
            v = concatArrays(v, intToByteArray(value[1]));
        }
        return setParameter(paramBytes(param), v);
    }

    @droiduin.Internal
    public int setParameter(int[] param, short[] value) throws IllegalStateException {
        if (param.length > 2 || value.length > 2) {
            return ERROR_BAD_VALUE;
        }
        byte[] v = shortToByteArray(value[0]);
        if (value.length > 1) {
            v = concatArrays(v, shortToByteArray(value[1]));
        }
        return setParameter(paramBytes(param), v);
    }

    @droiduin.Internal
    public int setParameter(int[] param, byte[] value) throws IllegalStateException {
        if (param.length > 2) {
            return ERROR_BAD_VALUE;
        }
        return setParameter(paramBytes(param), value);
    }

    /** One or two int parameters as bytes. */
    private static byte[] paramBytes(int[] param) {
        byte[] p = intToByteArray(param[0]);
        return param.length > 1 ? concatArrays(p, intToByteArray(param[1])) : p;
    }

    @droiduin.Internal
    public int getParameter(byte[] param, byte[] value) throws IllegalStateException {
        checkState("getParameter()");
        if (param.length == 0 || value.length == 0) {
            return ERROR_BAD_VALUE;
        }
        return mEngine.getParameter(param, value);
    }

    @droiduin.Internal
    public int getParameter(int param, byte[] value) throws IllegalStateException {
        return getParameter(intToByteArray(param), value);
    }

    @droiduin.Internal
    public int getParameter(int param, int[] value) throws IllegalStateException {
        return getParameter(new int[] {param}, value);
    }

    @droiduin.Internal
    public int getParameter(int param, short[] value) throws IllegalStateException {
        return getParameter(new int[] {param}, value);
    }

    @droiduin.Internal
    public int getParameter(int[] param, int[] value) throws IllegalStateException {
        if (param.length > 2 || value.length > 2) {
            return ERROR_BAD_VALUE;
        }
        byte[] v = new byte[value.length * 4];
        int status = getParameter(paramBytes(param), v);
        if (status == 4 || status == 8) {
            value[0] = byteArrayToInt(v);
            if (status == 8) {
                value[1] = byteArrayToInt(v, 4);
            }
            status /= 4;
        } else {
            status = ERROR;
        }
        return status;
    }

    @droiduin.Internal
    public int getParameter(int[] param, short[] value) throws IllegalStateException {
        if (param.length > 2 || value.length > 2) {
            return ERROR_BAD_VALUE;
        }
        byte[] v = new byte[value.length * 2];
        int status = getParameter(paramBytes(param), v);
        if (status == 2 || status == 4) {
            value[0] = byteArrayToShort(v);
            if (status == 4) {
                value[1] = byteArrayToShort(v, 2);
            }
            status /= 2;
        } else {
            status = ERROR;
        }
        return status;
    }

    @droiduin.Internal
    public int getParameter(int[] param, byte[] value) throws IllegalStateException {
        if (param.length > 2) {
            return ERROR_BAD_VALUE;
        }
        return getParameter(paramBytes(param), value);
    }

    /** Effect-specific commands: none are supported. */
    @droiduin.Internal
    public int command(int cmdCode, byte[] command, byte[] reply) throws IllegalStateException {
        checkState("command()");
        return ERROR_INVALID_OPERATION;
    }

    public int getId() throws IllegalStateException {
        checkState("getId()");
        return mId;
    }

    public boolean getEnabled() throws IllegalStateException {
        checkState("getEnabled()");
        return mEngine.isEnabled();
    }

    public boolean hasControl() throws IllegalStateException {
        checkState("hasControl()");
        return mEngine.hasControl(this);
    }

    public void setEnableStatusListener(OnEnableStatusChangeListener listener) {
        synchronized (mListenerLock) {
            mEnableStatusChangeListener = listener;
        }
        if (listener != null && mNativeEventHandler == null) {
            createNativeEventHandler();
        }
    }

    public void setControlStatusListener(OnControlStatusChangeListener listener) {
        synchronized (mListenerLock) {
            mControlChangeStatusListener = listener;
        }
        if (listener != null && mNativeEventHandler == null) {
            createNativeEventHandler();
        }
    }

    @droiduin.Internal
    public void setParameterListener(OnParameterChangeListener listener) {
        synchronized (mListenerLock) {
            mParameterChangeListener = listener;
        }
        if (listener != null && mNativeEventHandler == null) {
            createNativeEventHandler();
        }
    }

    private void createNativeEventHandler() {
        android.os.Looper looper = android.os.Looper.myLooper();
        if (looper == null) {
            looper = android.os.Looper.getMainLooper();
        }
        mNativeEventHandler = looper == null ? null
                : new android.os.Handler(looper, this::handleEvent);
    }

    public interface OnEnableStatusChangeListener {
        void onEnableStatusChange(AudioEffect effect, boolean enabled);
    }

    public interface OnControlStatusChangeListener {
        void onControlStatusChange(AudioEffect effect, boolean controlGranted);
    }

    @droiduin.Internal
    public interface OnParameterChangeListener {
        void onParameterChange(AudioEffect effect, int status, byte[] param, byte[] value);
    }

    public static final String ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL =
            "android.media.action.DISPLAY_AUDIO_EFFECT_CONTROL_PANEL";
    public static final String ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION =
            "android.media.action.OPEN_AUDIO_EFFECT_CONTROL_SESSION";
    public static final String ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION =
            "android.media.action.CLOSE_AUDIO_EFFECT_CONTROL_SESSION";
    public static final String EXTRA_AUDIO_SESSION = "android.media.extra.AUDIO_SESSION";
    public static final String EXTRA_PACKAGE_NAME = "android.media.extra.PACKAGE_NAME";
    public static final String EXTRA_CONTENT_TYPE = "android.media.extra.CONTENT_TYPE";
    public static final int CONTENT_TYPE_MUSIC = 0;
    public static final int CONTENT_TYPE_MOVIE = 1;
    public static final int CONTENT_TYPE_GAME = 2;
    public static final int CONTENT_TYPE_VOICE = 3;

    /** An engine event for this handle (AOSP's postEventFromNative). */
    void postEvent(int what, int arg1, Object obj) {
        android.os.Handler h = mNativeEventHandler;
        if (h != null) {
            h.sendMessage(h.obtainMessage(what, arg1, 0, obj));
        }
    }

    private boolean handleEvent(android.os.Message msg) {
        switch (msg.what) {
            case NATIVE_EVENT_ENABLED_STATUS: {
                OnEnableStatusChangeListener l;
                synchronized (mListenerLock) {
                    l = mEnableStatusChangeListener;
                }
                if (l != null) {
                    l.onEnableStatusChange(this, msg.arg1 != 0);
                }
                break;
            }
            case NATIVE_EVENT_CONTROL_STATUS: {
                OnControlStatusChangeListener l;
                synchronized (mListenerLock) {
                    l = mControlChangeStatusListener;
                }
                if (l != null) {
                    l.onControlStatusChange(this, msg.arg1 != 0);
                }
                break;
            }
            case NATIVE_EVENT_PARAMETER_CHANGED: {
                OnParameterChangeListener l;
                synchronized (mListenerLock) {
                    l = mParameterChangeListener;
                }
                if (l != null) {
                    // arg1: offset of the value in the effect_param_t bytes.
                    int vOffset = msg.arg1;
                    byte[] p = (byte[]) msg.obj;
                    int status = byteArrayToInt(p, 0);
                    int psize = byteArrayToInt(p, 4);
                    int vsize = byteArrayToInt(p, 8);
                    byte[] param = new byte[psize];
                    byte[] value = new byte[vsize];
                    System.arraycopy(p, 12, param, 0, psize);
                    System.arraycopy(p, vOffset, value, 0, vsize);
                    l.onParameterChange(this, status, param, value);
                }
                break;
            }
            default:
                android.util.Log.e(TAG, "handleMessage() Unknown event type: " + msg.what);
                break;
        }
        return true;
    }

    @droiduin.Internal
    public void checkState(String methodName) throws IllegalStateException {
        synchronized (mStateLock) {
            if (mState != STATE_INITIALIZED) {
                throw new IllegalStateException(methodName
                        + " called on uninitialized AudioEffect.");
            }
        }
    }

    @droiduin.Internal
    public void checkStatus(int status) {
        if (isError(status)) {
            switch (status) {
                case AudioEffect.ERROR_BAD_VALUE:
                    throw new IllegalArgumentException("AudioEffect: bad parameter value");
                case AudioEffect.ERROR_INVALID_OPERATION:
                    throw new UnsupportedOperationException(
                            "AudioEffect: invalid parameter operation");
                default:
                    throw new RuntimeException("AudioEffect: set/get parameter error");
            }
        }
    }

    @droiduin.Internal
    public static boolean isError(int status) {
        return status < 0;
    }

    @droiduin.Internal
    public static int byteArrayToInt(byte[] valueBuf) {
        return byteArrayToInt(valueBuf, 0);
    }

    @droiduin.Internal
    public static int byteArrayToInt(byte[] valueBuf, int offset) {
        return EffectEngine.wrap(valueBuf).getInt(offset);
    }

    @droiduin.Internal
    public static byte[] intToByteArray(int value) {
        byte[] b = new byte[4];
        EffectEngine.wrap(b).putInt(value);
        return b;
    }

    @droiduin.Internal
    public static short byteArrayToShort(byte[] valueBuf) {
        return byteArrayToShort(valueBuf, 0);
    }

    @droiduin.Internal
    public static short byteArrayToShort(byte[] valueBuf, int offset) {
        return EffectEngine.wrap(valueBuf).getShort(offset);
    }

    @droiduin.Internal
    public static byte[] shortToByteArray(short value) {
        byte[] b = new byte[2];
        EffectEngine.wrap(b).putShort(value);
        return b;
    }

    @droiduin.Internal
    public static float byteArrayToFloat(byte[] valueBuf) {
        return byteArrayToFloat(valueBuf, 0);
    }

    @droiduin.Internal
    public static float byteArrayToFloat(byte[] valueBuf, int offset) {
        return EffectEngine.wrap(valueBuf).getFloat(offset);
    }

    @droiduin.Internal
    public static byte[] floatToByteArray(float value) {
        byte[] b = new byte[4];
        EffectEngine.wrap(b).putFloat(value);
        return b;
    }

    @droiduin.Internal
    public static byte[] concatArrays(byte[]... arrays) {
        int len = 0;
        for (byte[] a : arrays) {
            len += a.length;
        }
        byte[] b = new byte[len];
        int offs = 0;
        for (byte[] a : arrays) {
            System.arraycopy(a, 0, b, offs, a.length);
            offs += a.length;
        }
        return b;
    }
}
