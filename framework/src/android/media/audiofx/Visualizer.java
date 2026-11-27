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
// Derived from AOSP frameworks/base/media/java/android/media/audiofx/Visualizer.java @ android-15.0.0_r36 (state machine, listeners)

package android.media.audiofx;

/**
 * Waveform and FFT capture of an audio session's output (0 = everything the app plays), from
 * the native effect engine's capture ring. Like Android it needs RECORD_AUDIO: without it the
 * constructor fails; with "Allow privately" it works but every capture is silence. Periodic
 * capture runs on a timer thread and is delivered on the creating thread's looper.
 */
public class Visualizer {
    private static final String TAG = "Visualizer-JAVA";
    /** AOSP's Visualizer effect type, listed by {@link AudioEffect#queryEffects}. */
    static final java.util.UUID EFFECT_TYPE =
            java.util.UUID.fromString("e46b26a0-dddd-11db-8afd-0002a5d5c51b");
    /** Periodic capture up to 20 Hz, in mHz (AOSP's CAPTURE_RATE_MAX). */
    private static final int MAX_CAPTURE_RATE = 20000;
    private static final int CAPTURE_MIN = 128;
    private static final int CAPTURE_MAX = 1024;

    public static final int STATE_UNINITIALIZED = 0;
    public static final int STATE_INITIALIZED = 1;
    public static final int STATE_ENABLED = 2;
    public static final int SCALING_MODE_NORMALIZED = 0;
    public static final int SCALING_MODE_AS_PLAYED = 1;
    public static final int MEASUREMENT_MODE_NONE = 0;
    public static final int MEASUREMENT_MODE_PEAK_RMS = 1;
    public static final int SUCCESS = 0;
    public static final int ERROR = -1;
    public static final int ALREADY_EXISTS = -2;
    public static final int ERROR_NO_INIT = -3;
    public static final int ERROR_BAD_VALUE = -4;
    public static final int ERROR_INVALID_OPERATION = -5;
    public static final int ERROR_NO_MEMORY = -6;
    public static final int ERROR_DEAD_OBJECT = -7;

    /** Enabled visualizers per session: the native capture runs while any is. */
    private static final java.util.Map<Integer, Integer> ENABLED = new java.util.HashMap<>();
    private static int sNextId = 1;

    private final int mSession;
    /** "Allow privately": captures are silence and nothing native is touched. */
    private final boolean mPrivate;
    private final long mHandle;
    private int mState = STATE_UNINITIALIZED;
    private final Object mStateLock = new Object();
    private final int mId;
    private int mCaptureSize = CAPTURE_MAX;
    private int mScalingMode = SCALING_MODE_NORMALIZED;
    private int mMeasurementMode = MEASUREMENT_MODE_NONE;

    private final Object mListenerLock = new Object();
    private android.os.Handler mNativeEventHandler = null;
    private OnDataCaptureListener mCaptureListener = null;
    private int mCaptureRate;
    private boolean mCaptureWaveform;
    private boolean mCaptureFft;
    private java.util.Timer mCaptureTimer;

    public Visualizer(int audioSession)
            throws UnsupportedOperationException, RuntimeException {
        String answer = android.media.AudioRecord.recordAnswer(null);
        if (answer == null) {
            android.util.Log.e(TAG, "Error code " + ERROR + " when initializing Visualizer.");
            throw new RuntimeException("Cannot initialize Visualizer engine, error: " + ERROR);
        }
        mSession = audioSession;
        mPrivate = droiduin.app.Permissions.PRIVATE.equals(answer);
        mHandle = mPrivate ? 0 : NativeEffects.nSession(audioSession);
        synchronized (Visualizer.class) {
            mId = sNextId++;
        }
        mState = STATE_INITIALIZED;
    }

    public void release() {
        synchronized (mStateLock) {
            if (mState == STATE_UNINITIALIZED) {
                return;
            }
            if (mState == STATE_ENABLED) {
                enableNative(false);
            }
            stopCapture();
            if (mHandle != 0) {
                NativeEffects.nFree(mHandle);
            }
            mState = STATE_UNINITIALIZED;
        }
    }

    @Override
    protected void finalize() {
        release();
    }

    public int setEnabled(boolean enabled) throws IllegalStateException {
        synchronized (mStateLock) {
            if (mState == STATE_UNINITIALIZED) {
                throw new IllegalStateException("setEnabled() called in wrong state: " + mState);
            }
            if (enabled && mState == STATE_INITIALIZED
                    || !enabled && mState == STATE_ENABLED) {
                enableNative(enabled);
                mState = enabled ? STATE_ENABLED : STATE_INITIALIZED;
                updateCapture();
            }
            return SUCCESS;
        }
    }

    private void enableNative(boolean enabled) {
        if (mHandle == 0) {
            return;
        }
        synchronized (ENABLED) {
            int n = ENABLED.getOrDefault(mSession, 0) + (enabled ? 1 : -1);
            if (n <= 0) {
                ENABLED.remove(mSession);
            } else {
                ENABLED.put(mSession, n);
            }
            NativeEffects.nSetEnabled(mHandle, NativeEffects.VISUALIZER, n > 0);
        }
    }

    public boolean getEnabled() {
        synchronized (mStateLock) {
            if (mState == STATE_UNINITIALIZED) {
                throw new IllegalStateException("getEnabled() called in wrong state: " + mState);
            }
            return mState == STATE_ENABLED;
        }
    }

    public static int[] getCaptureSizeRange() {
        return new int[] {CAPTURE_MIN, CAPTURE_MAX};
    }

    public static int getMaxCaptureRate() {
        return MAX_CAPTURE_RATE;
    }

    public int setCaptureSize(int size) throws IllegalStateException {
        synchronized (mStateLock) {
            if (mState != STATE_INITIALIZED) {
                throw new IllegalStateException("setCaptureSize() called in wrong state: "
                        + mState);
            }
            if (size < CAPTURE_MIN || size > CAPTURE_MAX || Integer.bitCount(size) != 1) {
                return ERROR_BAD_VALUE;
            }
            mCaptureSize = size;
            return SUCCESS;
        }
    }

    public int getCaptureSize() throws IllegalStateException {
        synchronized (mStateLock) {
            checkInitialized("getCaptureSize()");
            return mCaptureSize;
        }
    }

    public int setScalingMode(int mode) throws IllegalStateException {
        synchronized (mStateLock) {
            checkInitialized("setScalingMode()");
            if (mode != SCALING_MODE_NORMALIZED && mode != SCALING_MODE_AS_PLAYED) {
                return ERROR_BAD_VALUE;
            }
            mScalingMode = mode;
            return SUCCESS;
        }
    }

    public int getScalingMode() throws IllegalStateException {
        synchronized (mStateLock) {
            checkInitialized("getScalingMode()");
            return mScalingMode;
        }
    }

    public int setMeasurementMode(int mode) throws IllegalStateException {
        synchronized (mStateLock) {
            checkInitialized("setMeasurementMode()");
            if (mode != MEASUREMENT_MODE_NONE && mode != MEASUREMENT_MODE_PEAK_RMS) {
                return ERROR_BAD_VALUE;
            }
            mMeasurementMode = mode;
            return SUCCESS;
        }
    }

    public int getMeasurementMode() throws IllegalStateException {
        synchronized (mStateLock) {
            checkInitialized("getMeasurementMode()");
            return mMeasurementMode;
        }
    }

    /** The output rate in mHz: the captured stream's, else the mixer's. */
    public int getSamplingRate() throws IllegalStateException {
        synchronized (mStateLock) {
            checkInitialized("getSamplingRate()");
            return samplingRate();
        }
    }

    private int samplingRate() {
        int hz = mHandle == 0 ? 0 : NativeEffects.nSamplingRate(mHandle);
        return (hz > 0 ? hz : 48000) * 1000;
    }

    private void checkInitialized(String method) {
        if (mState == STATE_UNINITIALIZED) {
            throw new IllegalStateException(method + " called in wrong state: " + mState);
        }
    }

    public int getWaveForm(byte[] waveform) throws IllegalStateException {
        synchronized (mStateLock) {
            if (mState != STATE_ENABLED) {
                throw new IllegalStateException("getWaveForm() called in wrong state: "
                        + mState);
            }
            return capture(waveform, false);
        }
    }

    public int getFft(byte[] fft) throws IllegalStateException {
        synchronized (mStateLock) {
            if (mState != STATE_ENABLED) {
                throw new IllegalStateException("getFft() called in wrong state: " + mState);
            }
            return capture(fft, true);
        }
    }

    /** Fills {@code out} (one capture size) with the waveform or its FFT. */
    private int capture(byte[] out, boolean fft) {
        if (out == null || out.length != mCaptureSize) {
            return ERROR_BAD_VALUE;
        }
        if (mHandle == 0) {
            java.util.Arrays.fill(out, fft ? (byte) 0 : (byte) 0x80);
        } else if (fft) {
            NativeEffects.nFft(mHandle, out, mScalingMode == SCALING_MODE_NORMALIZED);
        } else {
            NativeEffects.nWaveform(mHandle, out, mScalingMode == SCALING_MODE_NORMALIZED);
        }
        return SUCCESS;
    }

    public static final class MeasurementPeakRms {
        public int mPeak;
        public int mRms;

        public MeasurementPeakRms() {
        }
    }

    public int getMeasurementPeakRms(MeasurementPeakRms measurement) {
        if (measurement == null) {
            android.util.Log.e(TAG, "Cannot store measurements in a null object");
            return ERROR_BAD_VALUE;
        }
        synchronized (mStateLock) {
            if (mState != STATE_ENABLED) {
                throw new IllegalStateException("getMeasurementPeakRms() called in wrong state: "
                        + mState);
            }
            if (mMeasurementMode != MEASUREMENT_MODE_PEAK_RMS) {
                return ERROR_INVALID_OPERATION;
            }
            int[] out = {-9600, -9600};
            if (mHandle != 0) {
                NativeEffects.nPeakRms(mHandle, out);
            }
            measurement.mPeak = out[0];
            measurement.mRms = out[1];
            return SUCCESS;
        }
    }

    public interface OnDataCaptureListener {
        void onWaveFormDataCapture(Visualizer visualizer, byte[] waveform, int samplingRate);

        void onFftDataCapture(Visualizer visualizer, byte[] fft, int samplingRate);
    }

    public int setDataCaptureListener(OnDataCaptureListener listener, int rate,
            boolean waveform, boolean fft) {
        if (listener == null) {
            waveform = false;
            fft = false;
        }
        if (rate > MAX_CAPTURE_RATE || (waveform || fft) && rate <= 0) {
            return ERROR_BAD_VALUE;
        }
        synchronized (mStateLock) {
            if (mState == STATE_UNINITIALIZED) {
                return ERROR_NO_INIT;
            }
            synchronized (mListenerLock) {
                mCaptureListener = listener;
                mCaptureRate = rate;
                mCaptureWaveform = waveform;
                mCaptureFft = fft;
                if (listener != null && mNativeEventHandler == null) {
                    android.os.Looper looper = android.os.Looper.myLooper();
                    if (looper == null) {
                        looper = android.os.Looper.getMainLooper();
                    }
                    if (looper == null) {
                        return ERROR_NO_INIT;
                    }
                    mNativeEventHandler = new android.os.Handler(looper);
                }
            }
            updateCapture();
        }
        return SUCCESS;
    }

    /** Runs the periodic capture while enabled with something to capture. Holds mStateLock. */
    private void updateCapture() {
        stopCapture();
        synchronized (mListenerLock) {
            if (mState != STATE_ENABLED || !(mCaptureWaveform || mCaptureFft)) {
                return;
            }
            long periodMs = Math.max(1, 1000000L / mCaptureRate);
            mCaptureTimer = new java.util.Timer("Visualizer capture", true);
            mCaptureTimer.scheduleAtFixedRate(new java.util.TimerTask() {
                @Override
                public void run() {
                    periodicCapture();
                }
            }, periodMs, periodMs);
        }
    }

    private void stopCapture() {
        synchronized (mListenerLock) {
            if (mCaptureTimer != null) {
                mCaptureTimer.cancel();
                mCaptureTimer = null;
            }
        }
    }

    private void periodicCapture() {
        byte[] wave = null;
        byte[] fft = null;
        int rate;
        synchronized (mStateLock) {
            if (mState != STATE_ENABLED) {
                return;
            }
            if (mCaptureWaveform) {
                wave = new byte[mCaptureSize];
                capture(wave, false);
            }
            if (mCaptureFft) {
                fft = new byte[mCaptureSize];
                capture(fft, true);
            }
            rate = samplingRate();
        }
        android.os.Handler handler;
        OnDataCaptureListener listener;
        synchronized (mListenerLock) {
            handler = mNativeEventHandler;
            listener = mCaptureListener;
        }
        if (handler == null || listener == null) {
            return;
        }
        byte[] w = wave;
        byte[] f = fft;
        handler.post(() -> {
            if (w != null) {
                listener.onWaveFormDataCapture(this, w, rate);
            }
            if (f != null) {
                listener.onFftDataCapture(this, f, rate);
            }
        });
    }

    @droiduin.Internal
    public interface OnServerDiedListener {
        void onServerDied();
    }

    /** The engine runs in-process and never dies. */
    @droiduin.Internal
    public int setServerDiedListener(OnServerDiedListener listener) {
        return SUCCESS;
    }
}
