package android.media;

public class AudioRecord implements android.media.AudioRecordingMonitor, android.media.AudioRouting, android.media.MicrophoneDirection {
    public static final int ERROR = -1;
    public static final int ERROR_BAD_VALUE = -2;
    public static final int ERROR_DEAD_OBJECT = -6;
    public static final int ERROR_INVALID_OPERATION = -3;
    public static final int READ_BLOCKING = 0;
    public static final int READ_NON_BLOCKING = 1;
    public static final int RECORDSTATE_RECORDING = 3;
    public static final int RECORDSTATE_STOPPED = 1;
    public static final int STATE_INITIALIZED = 1;
    public static final int STATE_UNINITIALIZED = 0;
    public static final int SUCCESS = 0;
    // Droiduin: each recorder owns a native capture (NativeAudioRecord). Every audio source is
    // PipeWire's default source; VOICE_COMMUNICATION sets the Communication role. The app's
    // RECORD_AUDIO answer decides what it gets: Allow records the real microphone (paced
    // silence while PipeWire gives it no input, e.g. no source to link), Allow
    // privately records silence paced at the requested rate (no device is ever opened), and
    // a denied permission leaves the recorder uninitialized, as on Android. Sources that need
    // a system permission (voice call, remote submix) are uninitialized too. 16-bit and float
    // PCM only; 8/24/32-bit integer PCM is rejected.
    private static final String TAG = "AudioRecord";
    private static final java.lang.ref.Cleaner CLEANER = android.system.SystemCleaner.cleaner();
    /** This process's recording recorders, oldest first (recording configurations). */
    private static final java.util.List<AudioRecord> ACTIVE = new java.util.ArrayList<>();
    private final java.util.Map<AudioManager.AudioRecordingCallback, java.util.concurrent.Executor>
            mRecordingCallbacks = new java.util.LinkedHashMap<>();
    private final Object mReadLock = new Object();
    private final NativeAudioRecord.Ref mRef;
    private final AudioFormat mFormat;
    private final int mSource;
    private final int mSampleRate;
    private final int mChannelCount;
    private final int mEncoding;
    private final int mFrameSize;
    private final int mBufferSizeInBytes;
    private final int mSessionId;
    private final boolean mPrivacySensitive;
    private final long[] mTimestamp = new long[2];
    private int mState = STATE_UNINITIALIZED;
    private int mRecordState = RECORDSTATE_STOPPED;
    private AudioDeviceInfo mPreferredDevice;
    private android.media.metrics.LogSessionId mLogSessionId =
            android.media.metrics.LogSessionId.LOG_SESSION_ID_NONE;

    /** Input channels for a channel mask (also the deprecated configurations 1..3). */
    private static int channelCount(AudioFormat format) {
        if (format.getChannelIndexMask() != 0) {
            return Integer.bitCount(format.getChannelIndexMask());
        }
        switch (format.getChannelMask()) {
            case AudioFormat.CHANNEL_INVALID:
            case AudioFormat.CHANNEL_IN_DEFAULT:
            case AudioFormat.CHANNEL_CONFIGURATION_MONO:
                return 1;
            case AudioFormat.CHANNEL_CONFIGURATION_STEREO:
                return 2;
            default:
                return Integer.bitCount(format.getChannelMask());
        }
    }

    private static int channelCount(int channelConfig) {
        return channelCount(new AudioFormat.Builder().setChannelMask(channelConfig).build());
    }

    private static boolean supportedEncoding(int encoding) {
        return encoding == AudioFormat.ENCODING_PCM_16BIT
                || encoding == AudioFormat.ENCODING_PCM_FLOAT;
    }

    private static boolean validSource(int source) {
        return source >= MediaRecorder.AudioSource.DEFAULT
                && source <= MediaRecorder.AudioSource.VOICE_PERFORMANCE;
    }

    /** Sources a third-party app can't open (they need CAPTURE_AUDIO_OUTPUT). */
    private static boolean privilegedSource(int source) {
        return source == MediaRecorder.AudioSource.VOICE_UPLINK
                || source == MediaRecorder.AudioSource.VOICE_DOWNLINK
                || source == MediaRecorder.AudioSource.VOICE_CALL
                || source == MediaRecorder.AudioSource.REMOTE_SUBMIX;
    }

    private AudioRecord(int source, AudioFormat format, int bufferSizeInBytes,
            boolean privacySensitive, android.content.Context context) {
        if (!validSource(source)) {
            throw new IllegalArgumentException("Invalid audio source " + source);
        }
        int encoding = format.getEncoding() == AudioFormat.ENCODING_DEFAULT
                ? AudioFormat.ENCODING_PCM_16BIT : format.getEncoding();
        if (!supportedEncoding(encoding)) {
            throw new IllegalArgumentException("Unsupported sample encoding " + encoding
                    + ". Should be ENCODING_PCM_16BIT or ENCODING_PCM_FLOAT.");
        }
        int channels = channelCount(format);
        if (channels < 1 || channels > 8) {
            throw new IllegalArgumentException("Unsupported channel configuration.");
        }
        int rate = format.getSampleRate() == AudioFormat.SAMPLE_RATE_UNSPECIFIED
                ? NativeAudio.OUTPUT_RATE : format.getSampleRate();
        if (rate < 4000 || rate > 192000) {
            throw new IllegalArgumentException(rate + "Hz is not a supported sample rate.");
        }
        int frameSize = AudioFormat.bytesPerSample(encoding) * channels;
        if (bufferSizeInBytes < 1 || bufferSizeInBytes % frameSize != 0) {
            throw new IllegalArgumentException("Invalid audio buffer size " + bufferSizeInBytes
                    + " (frame size " + frameSize + ")");
        }
        // As AOSP: the default and the deprecated configurations become mono/stereo masks.
        int mask = format.getChannelMask();
        if (mask == AudioFormat.CHANNEL_INVALID || mask == AudioFormat.CHANNEL_IN_DEFAULT
                || mask == AudioFormat.CHANNEL_CONFIGURATION_MONO
                || mask == AudioFormat.CHANNEL_CONFIGURATION_STEREO) {
            mask = channels == 1 ? AudioFormat.CHANNEL_IN_MONO : AudioFormat.CHANNEL_IN_STEREO;
        }
        AudioFormat.Builder b = new AudioFormat.Builder().setEncoding(encoding).setSampleRate(rate);
        if (format.getChannelIndexMask() != 0) {
            b.setChannelIndexMask(format.getChannelIndexMask());
        } else {
            b.setChannelMask(mask);
        }
        mFormat = b.build();
        mSource = source;
        mSampleRate = rate;
        mChannelCount = channels;
        mEncoding = encoding;
        mFrameSize = frameSize;
        mBufferSizeInBytes = bufferSizeInBytes;
        mSessionId = NativeAudio.newSessionId();
        mPrivacySensitive = privacySensitive;

        String answer = recordAnswer(context);
        if (answer == null || privilegedSource(source)) {
            android.util.Log.e(TAG, "Could not open audio source " + source
                    + (answer == null ? ": RECORD_AUDIO not granted" : ": not permitted"));
            mRef = new NativeAudioRecord.Ref(0);
            return;
        }
        // The ring holds at least two 20 ms periods, whatever the app asked for.
        int frames = Math.max(bufferSizeInBytes / frameSize, rate / 25);
        int latency = Math.max(rate / 200, Math.min(frames / 4, rate / 50));
        long handle = NativeAudioRecord.nCreate(
                encoding == AudioFormat.ENCODING_PCM_FLOAT ? NativeAudioRecord.F32
                        : NativeAudioRecord.S16,
                channels, rate, frames * frameSize, latency,
                droiduin.app.Permissions.ALLOW.equals(answer), source);
        mRef = new NativeAudioRecord.Ref(handle);
        CLEANER.register(this, mRef);
        mState = STATE_INITIALIZED;
    }

    /**
     * The app's RECORD_AUDIO answer: {@code allow} (real microphone), {@code private}
     * (silence), or null when not granted. Without an app context, silence.
     */
    @droiduin.Internal
    public static String recordAnswer(android.content.Context context) {
        if (context == null) {
            context = droiduin.app.Services.application();
        }
        if (context == null) {
            return droiduin.app.Permissions.PRIVATE;
        }
        if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        return droiduin.app.Permissions.isPrivate(context, droiduin.app.Permissions.MICROPHONE)
                ? droiduin.app.Permissions.PRIVATE : droiduin.app.Permissions.ALLOW;
    }

    /** The native handle, or 0 when uninitialized or released. */
    private long handle() {
        return mRef.handle;
    }

    public AudioRecord(int p0, int p1, int p2, int p3, int p4) throws java.lang.IllegalArgumentException {
        this(p0, legacyFormat(p1, p2, p3), p4, false, null);
    }

    private static AudioFormat legacyFormat(int sampleRate, int channelConfig, int encoding) {
        if (channelConfig == AudioFormat.CHANNEL_INVALID) {
            throw new IllegalArgumentException("Unsupported channel configuration.");
        }
        AudioFormat.Builder b = new AudioFormat.Builder().setEncoding(encoding)
                .setChannelMask(channelConfig);
        if (sampleRate != AudioFormat.SAMPLE_RATE_UNSPECIFIED) {
            b.setSampleRate(sampleRate);
        }
        return b.build();
    }
    public void addOnRoutingChangedListener(android.media.AudioRouting.OnRoutingChangedListener p0, android.os.Handler p1) {
        // The input never changes route.
    }
    @Deprecated public void addOnRoutingChangedListener(android.media.AudioRecord.OnRoutingChangedListener p0, android.os.Handler p1) {
        // The input never changes route.
    }
    protected void finalize() {
        // Native resources are freed by a Cleaner.
    }
    public java.util.List<android.media.MicrophoneInfo> getActiveMicrophones() throws java.io.IOException {
        // No microphone characteristics are published (AudioManager.getMicrophones).
        return new java.util.ArrayList<>();
    }
    public android.media.AudioRecordingConfiguration getActiveRecordingConfiguration() {
        synchronized (ACTIVE) {
            return ACTIVE.contains(this) ? configuration() : null;
        }
    }

    private AudioRecordingConfiguration configuration() {
        long h = mRef.handle;
        return new AudioRecordingConfiguration(mSource, mSessionId, mFormat,
                h == 0 || !NativeAudioRecord.nLive(h));
    }

    /** The configurations of this process's recording recorders. */
    static java.util.List<AudioRecordingConfiguration> activeConfigurations() {
        java.util.List<AudioRecordingConfiguration> out = new java.util.ArrayList<>();
        synchronized (ACTIVE) {
            for (AudioRecord r : ACTIVE) {
                out.add(r.configuration());
            }
        }
        return out;
    }

    /** Adds or removes this recorder from the active ones and tells the callbacks. */
    private void setActive(boolean active) {
        synchronized (ACTIVE) {
            if (active == ACTIVE.contains(this)) {
                return;
            }
            if (active) {
                ACTIVE.add(this);
            } else {
                ACTIVE.remove(this);
            }
        }
        java.util.List<AudioRecordingConfiguration> mine = new java.util.ArrayList<>();
        if (active) {
            mine.add(configuration());
        }
        java.util.Map<AudioManager.AudioRecordingCallback, java.util.concurrent.Executor> callbacks;
        synchronized (mRecordingCallbacks) {
            callbacks = new java.util.LinkedHashMap<>(mRecordingCallbacks);
        }
        callbacks.forEach((cb, executor) -> executor.execute(
                () -> cb.onRecordingConfigChanged(mine)));
        AudioManager.get().recordingChanged(activeConfigurations());
    }
    public int getAudioFormat() {
        return mEncoding;
    }
    public int getAudioSessionId() {
        return mSessionId;
    }
    public int getAudioSource() {
        return mSource;
    }
    public int getBufferSizeInFrames() {
        return mBufferSizeInBytes / mFrameSize;
    }
    public int getChannelConfiguration() {
        return mFormat.getChannelMask();
    }
    public int getChannelCount() {
        return mChannelCount;
    }
    public android.media.AudioFormat getFormat() {
        return mFormat;
    }
    public android.media.metrics.LogSessionId getLogSessionId() {
        return mLogSessionId;
    }
    public android.os.PersistableBundle getMetrics() {
        return new android.os.PersistableBundle();
    }
    public static int getMinBufferSize(int p0, int p1, int p2) {
        int channels = p1 == AudioFormat.CHANNEL_INVALID ? 0 : channelCount(p1);
        if (p0 < 4000 || p0 > 192000 || channels < 1 || channels > 8 || !supportedEncoding(p2)) {
            return ERROR_BAD_VALUE;
        }
        // Two 20 ms periods: enough for PipeWire's default quantum.
        return p0 / 25 * channels * AudioFormat.bytesPerSample(p2);
    }
    public int getNotificationMarkerPosition() {
        throw new droiduin.NotImplemented("android.media.AudioRecord#getNotificationMarkerPosition()");
    }
    public int getPositionNotificationPeriod() {
        throw new droiduin.NotImplemented("android.media.AudioRecord#getPositionNotificationPeriod()");
    }
    public android.media.AudioDeviceInfo getPreferredDevice() {
        return mPreferredDevice;
    }
    public int getRecordingState() {
        synchronized (this) {
            return mRecordState;
        }
    }
    public android.media.AudioDeviceInfo getRoutedDevice() {
        return mState == STATE_INITIALIZED ? AudioDeviceInfo.BUILTIN_MIC : null;
    }
    public java.util.List<android.media.AudioDeviceInfo> getRoutedDevices() {
        AudioDeviceInfo device = getRoutedDevice();
        return device == null ? java.util.Collections.emptyList()
                : java.util.Collections.singletonList(device);
    }
    public int getSampleRate() {
        return mSampleRate;
    }
    public int getState() {
        return mState;
    }
    public int getTimestamp(android.media.AudioTimestamp p0, int p1) {
        if (p0 == null || (p1 != AudioTimestamp.TIMEBASE_MONOTONIC
                && p1 != AudioTimestamp.TIMEBASE_BOOTTIME)) {
            return ERROR_BAD_VALUE;
        }
        synchronized (this) {
            if (handle() == 0 || !NativeAudioRecord.nTimestamp(handle(), mTimestamp)) {
                return ERROR_INVALID_OPERATION;
            }
            p0.framePosition = mTimestamp[0];
            p0.nanoTime = mTimestamp[1];
        }
        if (p1 == AudioTimestamp.TIMEBASE_BOOTTIME) {
            p0.nanoTime += android.os.SystemClock.elapsedRealtimeNanos() - System.nanoTime();
        }
        return SUCCESS;
    }
    public boolean isPrivacySensitive() {
        return mPrivacySensitive;
    }

    private static boolean badMode(int readMode) {
        return readMode != READ_BLOCKING && readMode != READ_NON_BLOCKING;
    }

    /** Checks a read's state and arguments; 0 when it may go ahead. */
    private int checkRead(boolean isFloat, int arrayLength, int off, int len, int readMode) {
        if (mState != STATE_INITIALIZED || (mEncoding == AudioFormat.ENCODING_PCM_FLOAT) != isFloat) {
            return ERROR_INVALID_OPERATION;
        }
        if (badMode(readMode) || off < 0 || len < 0 || off > arrayLength - len) {
            return ERROR_BAD_VALUE;
        }
        return SUCCESS;
    }

    public int read(byte[] p0, int p1, int p2) {
        return read(p0, p1, p2, READ_BLOCKING);
    }
    public int read(byte[] p0, int p1, int p2, int p3) {
        if (p0 == null) {
            return ERROR_BAD_VALUE;
        }
        int check = checkRead(false, p0.length, p1, p2, p3);
        if (check != SUCCESS) {
            return check;
        }
        synchronized (mReadLock) {
            long h = handle();
            return h == 0 ? ERROR_INVALID_OPERATION
                    : NativeAudioRecord.nReadBytes(h, p0, p1, p2, p3 == READ_BLOCKING);
        }
    }
    public int read(short[] p0, int p1, int p2) {
        return read(p0, p1, p2, READ_BLOCKING);
    }
    public int read(short[] p0, int p1, int p2, int p3) {
        if (p0 == null) {
            return ERROR_BAD_VALUE;
        }
        int check = checkRead(false, p0.length, p1, p2, p3);
        if (check != SUCCESS) {
            return check;
        }
        synchronized (mReadLock) {
            long h = handle();
            return h == 0 ? ERROR_INVALID_OPERATION
                    : NativeAudioRecord.nReadShorts(h, p0, p1, p2, p3 == READ_BLOCKING);
        }
    }
    public int read(float[] p0, int p1, int p2, int p3) {
        if (p0 == null) {
            return ERROR_BAD_VALUE;
        }
        int check = checkRead(true, p0.length, p1, p2, p3);
        if (check != SUCCESS) {
            return check;
        }
        synchronized (mReadLock) {
            long h = handle();
            return h == 0 ? ERROR_INVALID_OPERATION
                    : NativeAudioRecord.nReadFloats(h, p0, p1, p2, p3 == READ_BLOCKING);
        }
    }
    public int read(java.nio.ByteBuffer p0, int p1) {
        return read(p0, p1, READ_BLOCKING);
    }
    public int read(java.nio.ByteBuffer p0, int p1, int p2) {
        if (mState != STATE_INITIALIZED) {
            return ERROR_INVALID_OPERATION;
        }
        if (p0 == null || badMode(p2) || p1 < 0 || p1 > p0.capacity()) {
            return ERROR_BAD_VALUE;
        }
        // As AOSP: the data lands at the buffer's start and its position is left alone.
        synchronized (mReadLock) {
            long h = handle();
            if (h == 0) {
                return ERROR_INVALID_OPERATION;
            }
            int n = NativeAudioRecord.nReadDirect(h, p0, p1, p2 == READ_BLOCKING);
            return n == -2 ? ERROR_BAD_VALUE : n;
        }
    }
    public void registerAudioRecordingCallback(java.util.concurrent.Executor p0, android.media.AudioManager.AudioRecordingCallback p1) {
        if (p0 == null) {
            throw new IllegalArgumentException("Illegal null Executor");
        }
        if (p1 == null) {
            throw new IllegalArgumentException("Illegal null AudioRecordingCallback");
        }
        synchronized (mRecordingCallbacks) {
            if (mRecordingCallbacks.containsKey(p1)) {
                throw new IllegalStateException("AudioRecordingCallback already registered");
            }
            mRecordingCallbacks.put(p1, p0);
        }
    }
    public void release() {
        setActive(false);
        long h;
        synchronized (this) {
            h = handle();
            if (h == 0) {
                mState = STATE_UNINITIALIZED;
                return;
            }
            NativeAudioRecord.nInterrupt(h);
        }
        synchronized (mReadLock) {
            synchronized (this) {
                mRef.handle = 0;
                mState = STATE_UNINITIALIZED;
                mRecordState = RECORDSTATE_STOPPED;
            }
            NativeAudioRecord.nRelease(h);
        }
    }
    public void removeOnRoutingChangedListener(android.media.AudioRouting.OnRoutingChangedListener p0) {
        // The input never changes route.
    }
    @Deprecated public void removeOnRoutingChangedListener(android.media.AudioRecord.OnRoutingChangedListener p0) {
        // The input never changes route.
    }
    public void setLogSessionId(android.media.metrics.LogSessionId p0) {
        mLogSessionId = java.util.Objects.requireNonNull(p0);
    }
    public int setNotificationMarkerPosition(int p0) {
        throw new droiduin.NotImplemented("android.media.AudioRecord#setNotificationMarkerPosition(int)");
    }
    public int setPositionNotificationPeriod(int p0) {
        throw new droiduin.NotImplemented("android.media.AudioRecord#setPositionNotificationPeriod(int)");
    }
    public boolean setPreferredDevice(android.media.AudioDeviceInfo p0) {
        if (p0 != null && !p0.isSource()) {
            return false;
        }
        // There is one input; the preference is only remembered.
        mPreferredDevice = p0;
        return true;
    }
    public boolean setPreferredMicrophoneDirection(int p0) {
        // Not supported by the default source.
        return false;
    }
    public boolean setPreferredMicrophoneFieldDimension(float p0) {
        if (p0 < -1f || p0 > 1f) {
            throw new IllegalArgumentException("Argument must fall between -1 & 1 (inclusive)");
        }
        // Not supported by the default source.
        return false;
    }
    public void setRecordPositionUpdateListener(android.media.AudioRecord.OnRecordPositionUpdateListener p0) {
        throw new droiduin.NotImplemented("android.media.AudioRecord#setRecordPositionUpdateListener(android.media.AudioRecord.OnRecordPositionUpdateListener)");
    }
    public void setRecordPositionUpdateListener(android.media.AudioRecord.OnRecordPositionUpdateListener p0, android.os.Handler p1) {
        throw new droiduin.NotImplemented("android.media.AudioRecord#setRecordPositionUpdateListener(android.media.AudioRecord.OnRecordPositionUpdateListener,android.os.Handler)");
    }
    public void startRecording() throws java.lang.IllegalStateException {
        synchronized (this) {
            if (mState != STATE_INITIALIZED) {
                throw new IllegalStateException(
                        "startRecording() called on an uninitialized AudioRecord.");
            }
            if (mRecordState == RECORDSTATE_RECORDING) {
                return;
            }
        }
        // A reader of a stopped recorder never blocks, so the read lock is free soon.
        synchronized (mReadLock) {
            synchronized (this) {
                long h = handle();
                if (h == 0 || mRecordState == RECORDSTATE_RECORDING) {
                    return;
                }
                NativeAudioRecord.nStart(h);
                mRecordState = RECORDSTATE_RECORDING;
                if (NativeAudioRecord.nLive(h)) {
                    droiduin.app.Permissions.recordAccess(droiduin.app.Permissions.MICROPHONE);
                }
            }
        }
        setActive(true);
    }
    public void startRecording(android.media.MediaSyncEvent p0) throws java.lang.IllegalStateException {
        // No sync events: recording starts at once.
        startRecording();
    }
    public void stop() throws java.lang.IllegalStateException {
        synchronized (this) {
            if (mState != STATE_INITIALIZED) {
                throw new IllegalStateException("stop() called on an uninitialized AudioRecord.");
            }
            mRecordState = RECORDSTATE_STOPPED;
            NativeAudioRecord.nStop(handle());
        }
        setActive(false);
    }
    public void unregisterAudioRecordingCallback(android.media.AudioManager.AudioRecordingCallback p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("Illegal null AudioRecordingCallback argument");
        }
        synchronized (mRecordingCallbacks) {
            if (mRecordingCallbacks.remove(p0) == null) {
                throw new IllegalArgumentException("AudioRecordingCallback was not registered");
            }
        }
    }
    public static class Builder {
        private int mSource = MediaRecorder.AudioSource.DEFAULT;
        private AudioFormat mFormat;
        private int mBufferSizeInBytes;
        private boolean mPrivacySensitive;
        private boolean mPrivacySensitiveSet;
        private android.content.Context mContext;

        public Builder() {
        }
        public android.media.AudioRecord build() throws java.lang.UnsupportedOperationException {
            AudioFormat f = mFormat != null ? mFormat : new AudioFormat.Builder().build();
            AudioFormat.Builder b = new AudioFormat.Builder(f);
            if (f.getChannelMask() == AudioFormat.CHANNEL_INVALID && f.getChannelIndexMask() == 0) {
                b.setChannelMask(AudioFormat.CHANNEL_IN_MONO);
            }
            if (f.getSampleRate() == AudioFormat.SAMPLE_RATE_UNSPECIFIED) {
                b.setSampleRate(NativeAudio.OUTPUT_RATE);
            }
            f = b.build();
            int size = mBufferSizeInBytes;
            if (size == 0) {
                int frame = channelCount(f) * Math.max(1, AudioFormat.bytesPerSample(
                        f.getEncoding()));
                size = Math.max(frame, getMinBufferSize(f.getSampleRate(), f.getChannelMask(),
                        f.getEncoding()));
            }
            // As AOSP: voice communication and camcorder default to privacy-sensitive.
            boolean sensitive = mPrivacySensitiveSet ? mPrivacySensitive
                    : mSource == MediaRecorder.AudioSource.VOICE_COMMUNICATION
                            || mSource == MediaRecorder.AudioSource.CAMCORDER;
            try {
                return new AudioRecord(mSource, f, size, sensitive, mContext);
            } catch (IllegalArgumentException e) {
                throw new UnsupportedOperationException(e.getMessage());
            }
        }
        public android.media.AudioRecord.Builder setAudioFormat(android.media.AudioFormat p0) throws java.lang.IllegalArgumentException {
            if (p0 == null) {
                throw new IllegalArgumentException("Illegal null AudioFormat argument");
            }
            mFormat = p0;
            return this;
        }
        public android.media.AudioRecord.Builder setAudioPlaybackCaptureConfig(android.media.AudioPlaybackCaptureConfiguration p0) {
            throw new droiduin.NotImplemented("android.media.AudioRecord.Builder#setAudioPlaybackCaptureConfig(android.media.AudioPlaybackCaptureConfiguration)");
        }
        public android.media.AudioRecord.Builder setAudioSource(int p0) throws java.lang.IllegalArgumentException {
            if (!validSource(p0)) {
                throw new IllegalArgumentException("Invalid audio source " + p0);
            }
            mSource = p0;
            return this;
        }
        public android.media.AudioRecord.Builder setBufferSizeInBytes(int p0) throws java.lang.IllegalArgumentException {
            if (p0 <= 0) {
                throw new IllegalArgumentException("Invalid buffer size " + p0);
            }
            mBufferSizeInBytes = p0;
            return this;
        }
        public android.media.AudioRecord.Builder setContext(android.content.Context p0) {
            mContext = java.util.Objects.requireNonNull(p0);
            return this;
        }
        public android.media.AudioRecord.Builder setPrivacySensitive(boolean p0) {
            mPrivacySensitive = p0;
            mPrivacySensitiveSet = true;
            return this;
        }
    }
    public static final class MetricsConstants {
        public static final String CHANNELS = "android.media.audiorecord.channels";
        public static final String ENCODING = "android.media.audiorecord.encoding";
        @Deprecated public static final String LATENCY = "android.media.audiorecord.latency";
        public static final String SAMPLERATE = "android.media.audiorecord.samplerate";
        public static final String SOURCE = "android.media.audiorecord.source";
        MetricsConstants() {
        }
    }
    public static interface OnRecordPositionUpdateListener {
        public void onMarkerReached(android.media.AudioRecord p0);
        public void onPeriodicNotification(android.media.AudioRecord p0);
    }
    @Deprecated public static interface OnRoutingChangedListener extends android.media.AudioRouting.OnRoutingChangedListener {
        @Deprecated public void onRoutingChanged(android.media.AudioRecord p0);
        @Deprecated public default void onRoutingChanged(android.media.AudioRouting p0) {
        }
    }
}
