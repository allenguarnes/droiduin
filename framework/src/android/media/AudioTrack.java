package android.media;

public class AudioTrack implements android.media.AudioRouting, android.media.VolumeAutomation {
    public static final int DUAL_MONO_MODE_LL = 2;
    public static final int DUAL_MONO_MODE_LR = 1;
    public static final int DUAL_MONO_MODE_OFF = 0;
    public static final int DUAL_MONO_MODE_RR = 3;
    public static final int ENCAPSULATION_METADATA_TYPE_DVB_AD_DESCRIPTOR = 2;
    public static final int ENCAPSULATION_METADATA_TYPE_FRAMEWORK_TUNER = 1;
    public static final int ENCAPSULATION_METADATA_TYPE_SUPPLEMENTARY_AUDIO_PLACEMENT = 3;
    public static final int ENCAPSULATION_MODE_ELEMENTARY_STREAM = 1;
    public static final int ENCAPSULATION_MODE_NONE = 0;
    public static final int ERROR = -1;
    public static final int ERROR_BAD_VALUE = -2;
    public static final int ERROR_DEAD_OBJECT = -6;
    public static final int ERROR_INVALID_OPERATION = -3;
    public static final int MODE_STATIC = 0;
    public static final int MODE_STREAM = 1;
    public static final int PERFORMANCE_MODE_LOW_LATENCY = 1;
    public static final int PERFORMANCE_MODE_NONE = 0;
    public static final int PERFORMANCE_MODE_POWER_SAVING = 2;
    public static final int PLAYSTATE_PAUSED = 2;
    public static final int PLAYSTATE_PLAYING = 3;
    public static final int PLAYSTATE_STOPPED = 1;
    public static final int STATE_INITIALIZED = 1;
    public static final int STATE_NO_STATIC_DATA = 2;
    public static final int STATE_UNINITIALIZED = 0;
    public static final int SUCCESS = 0;
    public static final int SUPPLEMENTARY_AUDIO_PLACEMENT_LEFT = 1;
    public static final int SUPPLEMENTARY_AUDIO_PLACEMENT_NORMAL = 0;
    public static final int SUPPLEMENTARY_AUDIO_PLACEMENT_RIGHT = 2;
    public static final int WRITE_BLOCKING = 0;
    public static final int WRITE_NON_BLOCKING = 1;
    // Droiduin: each track owns a native output stream (PCM ring, or a static buffer with loop
    // points) that the process's audio thread pulls from (PipeWire, or a real-time null sink).
    // PCM_8 is widened to 16-bit on write; 24/32-bit integer PCM and compressed encodings are
    // rejected. Marker and periodic notifications poll the head position on the listener's
    // handler while playing.
    private final Object mWriteLock = new Object();
    private final NativeAudio.StreamRef mRef;
    private final AudioAttributes mAttributes;
    private final AudioFormat mFormat;
    private final int mMode;
    private final int mSessionId;
    private final int mStreamType;
    private final int mSampleRate;
    private final int mChannelCount;
    private final int mEncoding;
    private final int mFrameSize;
    private final int mBufferSizeInBytes;
    private final int mPerformanceMode;
    private int mState = STATE_UNINITIALIZED;
    private int mPlayState = PLAYSTATE_STOPPED;
    private float mVolumeLeft = 1f;
    private float mVolumeRight = 1f;
    private int mLoopStart;
    private int mLoopEnd;
    private int mLoopCount;
    private int mStartThreshold;
    private OnPlaybackPositionUpdateListener mPositionListener;
    private android.os.Handler mPositionHandler;
    private int mMarker;
    private boolean mMarkerFired;
    private int mPeriod;
    private long mNextPeriod;
    private boolean mPolling;
    private final Runnable mPoll = this::pollPosition;
    private final long[] mTimestamp = new long[2];

    private static AudioAttributes legacyAttributes(int streamType) {
        return new AudioAttributes.Builder().setLegacyStreamType(streamType).build();
    }

    private static AudioFormat legacyFormat(int sampleRate, int channelConfig, int encoding) {
        AudioFormat.Builder b = new AudioFormat.Builder().setEncoding(encoding);
        if (sampleRate != 0) {
            b.setSampleRate(sampleRate);
        }
        int mask = channelConfig;
        if (mask == AudioFormat.CHANNEL_CONFIGURATION_MONO) {
            mask = AudioFormat.CHANNEL_OUT_MONO;
        } else if (mask == AudioFormat.CHANNEL_CONFIGURATION_STEREO
                || mask == AudioFormat.CHANNEL_OUT_DEFAULT) {
            mask = AudioFormat.CHANNEL_OUT_STEREO;
        }
        if (mask == AudioFormat.CHANNEL_INVALID) {
            throw new IllegalArgumentException("Unsupported channel mask configuration.");
        }
        return b.setChannelMask(mask).build();
    }

    private AudioTrack(AudioAttributes attributes, AudioFormat format, int bufferSizeInBytes,
            int mode, int sessionId, int performanceMode) {
        if (attributes == null) {
            throw new IllegalArgumentException("Illegal null AudioAttributes");
        }
        if (format == null) {
            throw new IllegalArgumentException("Illegal null AudioFormat");
        }
        if (mode != MODE_STREAM && mode != MODE_STATIC) {
            throw new IllegalArgumentException("Invalid mode " + mode);
        }
        int encoding = format.getEncoding() == AudioFormat.ENCODING_DEFAULT
                ? AudioFormat.ENCODING_PCM_16BIT : format.getEncoding();
        if (encoding != AudioFormat.ENCODING_PCM_16BIT && encoding != AudioFormat.ENCODING_PCM_8BIT
                && encoding != AudioFormat.ENCODING_PCM_FLOAT) {
            throw new IllegalArgumentException("Unsupported audio encoding " + encoding);
        }
        int channels = format.getChannelCount();
        if (channels == 0 && format.getChannelMask() == AudioFormat.CHANNEL_INVALID) {
            channels = 2;
        }
        if (channels < 1 || channels > 8) {
            throw new IllegalArgumentException("Unsupported channel count " + channels);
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
        mAttributes = attributes;
        mFormat = new AudioFormat.Builder(format).setEncoding(encoding).setSampleRate(rate).build();
        mMode = mode;
        mSessionId = sessionId > 0 ? sessionId : NativeAudio.newSessionId();
        mStreamType = AudioAttributes.toLegacyStreamType(attributes);
        mSampleRate = rate;
        mChannelCount = channels;
        mEncoding = encoding;
        mFrameSize = frameSize;
        mBufferSizeInBytes = bufferSizeInBytes;
        mPerformanceMode = performanceMode;
        int frames = bufferSizeInBytes / frameSize;
        int nativeFrame = (encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : 2) * channels;
        int latency = performanceMode == PERFORMANCE_MODE_LOW_LATENCY ? rate / 200
                : performanceMode == PERFORMANCE_MODE_POWER_SAVING ? rate / 25
                : Math.max(rate / 200, Math.min(frames / 2, rate / 50));
        long handle = NativeAudio.nCreateTrack(
                encoding == AudioFormat.ENCODING_PCM_FLOAT ? NativeAudio.F32 : NativeAudio.S16,
                channels, rate, mStreamType, mode == MODE_STATIC, frames * nativeFrame, latency,
                mSessionId);
        mRef = new NativeAudio.StreamRef(handle);
        NativeAudio.CLEANER.register(this, mRef);
        mState = mode == MODE_STATIC ? STATE_NO_STATIC_DATA : STATE_INITIALIZED;
        mStartThreshold = frames;
        android.os.Looper looper = android.os.Looper.myLooper();
        mPositionHandler = new android.os.Handler(
                looper != null ? looper : android.os.Looper.getMainLooper());
    }

    /** The native handle, or 0 once released. Callers hold {@code this}. */
    private long handle() {
        return mRef.handle;
    }

    private static int nativeOutputRate() {
        return NativeAudio.OUTPUT_RATE;
    }

    private boolean isPcm8() {
        return mEncoding == AudioFormat.ENCODING_PCM_8BIT;
    }

    private static boolean badMode(int writeMode) {
        return writeMode != WRITE_BLOCKING && writeMode != WRITE_NON_BLOCKING;
    }

    /**
     * Whether a write waits for room: only while playing. AOSP's blocking write to a stopped or
     * paused track fills the buffer and returns the short count, as nothing would make room.
     */
    private boolean waitsForRoom(int writeMode) {
        return writeMode == WRITE_BLOCKING && getPlayState() == PLAYSTATE_PLAYING;
    }

    private void wroteStatic(int written) {
        if (mMode == MODE_STATIC && written > 0 && mState == STATE_NO_STATIC_DATA) {
            mState = STATE_INITIALIZED;
        }
    }

    private int writeShortsLocked(long h, short[] data, int off, int len, int writeMode) {
        int n = NativeAudio.nWriteShorts(h, data, off, len, waitsForRoom(writeMode));
        wroteStatic(n);
        return n;
    }

    // ---- position notifications ----

    private void schedulePoll() {
        synchronized (this) {
            if (mPolling || mPositionListener == null || (mMarker <= 0 && mPeriod <= 0)
                    || mPlayState != PLAYSTATE_PLAYING || handle() == 0) {
                return;
            }
            mPolling = true;
        }
        mPositionHandler.postDelayed(mPoll, 5);
    }

    private void pollPosition() {
        OnPlaybackPositionUpdateListener listener;
        boolean marker = false;
        int periods = 0;
        long next;
        synchronized (this) {
            mPolling = false;
            listener = mPositionListener;
            if (listener == null || handle() == 0) {
                return;
            }
            long pos = NativeAudio.nPosition(handle()) & 0xffffffffL;
            if (mMarker > 0 && !mMarkerFired && pos >= mMarker) {
                mMarkerFired = true;
                marker = true;
            }
            while (mPeriod > 0 && pos >= mNextPeriod) {
                mNextPeriod += mPeriod;
                periods++;
            }
            long target = Long.MAX_VALUE;
            if (mMarker > 0 && !mMarkerFired) {
                target = mMarker;
            }
            if (mPeriod > 0) {
                target = Math.min(target, mNextPeriod);
            }
            next = target == Long.MAX_VALUE ? -1 : (target - pos) * 1000 / mSampleRate;
        }
        if (marker) {
            listener.onMarkerReached(this);
        }
        for (int i = 0; i < periods; i++) {
            listener.onPeriodicNotification(this);
        }
        synchronized (this) {
            if (next < 0 || mPlayState != PLAYSTATE_PLAYING || mPolling) {
                return;
            }
            mPolling = true;
        }
        mPositionHandler.postDelayed(mPoll, Math.max(2, Math.min(next, 100)));
    }
    @Deprecated public AudioTrack(int p0, int p1, int p2, int p3, int p4, int p5) throws java.lang.IllegalArgumentException {
        this(p0, p1, p2, p3, p4, p5, AudioManager.AUDIO_SESSION_ID_GENERATE);
    }
    @Deprecated public AudioTrack(int p0, int p1, int p2, int p3, int p4, int p5, int p6) throws java.lang.IllegalArgumentException {
        this(legacyAttributes(p0), legacyFormat(p1, p2, p3), p4, p5, p6, PERFORMANCE_MODE_NONE);
    }
    public AudioTrack(android.media.AudioAttributes p0, android.media.AudioFormat p1, int p2, int p3, int p4) throws java.lang.IllegalArgumentException {
        this(p0, p1, p2, p3, p4, PERFORMANCE_MODE_NONE);
    }
    public void addOnCodecFormatChangedListener(java.util.concurrent.Executor p0, android.media.AudioTrack.OnCodecFormatChangedListener p1) {
        java.util.Objects.requireNonNull(p0);
        java.util.Objects.requireNonNull(p1);
        // PCM only: there is no codec format to change.
    }
    public void addOnRoutingChangedListener(android.media.AudioRouting.OnRoutingChangedListener p0, android.os.Handler p1) {
        // The output never changes route.
    }
    @Deprecated public void addOnRoutingChangedListener(android.media.AudioTrack.OnRoutingChangedListener p0, android.os.Handler p1) {
        // The output never changes route.
    }
    public int attachAuxEffect(int p0) {
        if (mState == STATE_UNINITIALIZED) {
            return ERROR_INVALID_OPERATION;
        }
        // No effects exist (AudioEffect): only detaching (id 0) is valid.
        return p0 == 0 ? SUCCESS : ERROR_BAD_VALUE;
    }
    public android.media.VolumeShaper createVolumeShaper(android.media.VolumeShaper.Configuration p0) {
        throw new droiduin.NotImplemented("android.media.AudioTrack#createVolumeShaper(android.media.VolumeShaper.Configuration)");
    }
    protected void finalize() {
        // Native resources are freed by a Cleaner.
    }
    public void flush() {
        synchronized (this) {
            if (mState == STATE_INITIALIZED && handle() != 0 && mMode == MODE_STREAM) {
                NativeAudio.nFlush(handle());
                mNextPeriod = mPeriod;
                mMarkerFired = false;
            }
        }
    }
    public android.media.AudioAttributes getAudioAttributes() {
        return mAttributes;
    }
    public float getAudioDescriptionMixLeveldB() {
        return Float.NEGATIVE_INFINITY;
    }
    public int getAudioFormat() {
        return mEncoding;
    }
    public int getAudioSessionId() {
        return mSessionId;
    }
    public int getBufferCapacityInFrames() {
        return mBufferSizeInBytes / mFrameSize;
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
    public int getDualMonoMode() {
        return DUAL_MONO_MODE_OFF;
    }
    public android.media.AudioFormat getFormat() {
        return mFormat;
    }
    private android.media.metrics.LogSessionId mLogSessionId = android.media.metrics.LogSessionId.LOG_SESSION_ID_NONE;

    public android.media.metrics.LogSessionId getLogSessionId() {
        return mLogSessionId;
    }
    public static float getMaxVolume() {
        return 1.0f;
    }
    public android.os.PersistableBundle getMetrics() {
        return new android.os.PersistableBundle();
    }
    public static int getMinBufferSize(int p0, int p1, int p2) {
        int channels = AudioFormat.channelCountFromOutMask(p1);
        int bytes = AudioFormat.bytesPerSample(p2);
        if (p0 < 4000 || p0 > 192000 || channels < 1 || channels > 8 || bytes == 0
                || p2 == AudioFormat.ENCODING_PCM_24BIT_PACKED
                || p2 == AudioFormat.ENCODING_PCM_32BIT) {
            return ERROR_BAD_VALUE;
        }
        // Four 20 ms periods (AOSP's normal mixer period, for an output latency of 80 ms): what
        // phones report. Apps size their buffer from it and expect a decoded chunk to fit.
        return p0 * 2 / 25 * channels * bytes;
    }
    public static float getMinVolume() {
        return 0.0f;
    }
    @Deprecated protected int getNativeFrameCount() {
        return mBufferSizeInBytes / mFrameSize;
    }
    public static int getNativeOutputSampleRate(int p0) {
        return nativeOutputRate();
    }
    public int getNotificationMarkerPosition() {
        return mMarker;
    }
    public int getOffloadDelay() {
        // Tracks are never offloaded (offload is unsupported), so AOSP's non-offloaded answer.
        throw new IllegalStateException("Illegal query of delay on non-offloaded track");
    }
    public int getOffloadPadding() {
        // Tracks are never offloaded (offload is unsupported), so AOSP's non-offloaded answer.
        throw new IllegalStateException("Illegal query of padding on non-offloaded track");
    }
    public int getPerformanceMode() {
        return mPerformanceMode;
    }
    public int getPlayState() {
        synchronized (this) {
            return mPlayState;
        }
    }
    public int getPlaybackHeadPosition() {
        synchronized (this) {
            return handle() == 0 ? 0 : (int) NativeAudio.nPosition(handle());
        }
    }
    public android.media.PlaybackParams getPlaybackParams() {
        // The output plays at the track's own rate: speed and pitch stay 1.
        return new PlaybackParams().setSpeed(1f).setPitch(1f)
                .setAudioFallbackMode(PlaybackParams.AUDIO_FALLBACK_MODE_DEFAULT);
    }
    public int getPlaybackRate() {
        return mSampleRate;
    }
    public int getPositionNotificationPeriod() {
        return mPeriod;
    }
    public android.media.AudioDeviceInfo getPreferredDevice() {
        return null;
    }
    public android.media.AudioDeviceInfo getRoutedDevice() {
        return null;
    }
    public java.util.List<android.media.AudioDeviceInfo> getRoutedDevices() {
        return java.util.Collections.emptyList();
    }
    public int getSampleRate() {
        return mSampleRate;
    }
    public int getStartThresholdInFrames() {
        return mStartThreshold;
    }
    public int getState() {
        return mState;
    }
    public int getStreamType() {
        return mStreamType;
    }
    public boolean getTimestamp(android.media.AudioTimestamp p0) {
        if (p0 == null) {
            throw new IllegalArgumentException();
        }
        synchronized (this) {
            if (handle() == 0 || !NativeAudio.nTimestamp(handle(), mTimestamp)) {
                return false;
            }
            p0.framePosition = mTimestamp[0];
            p0.nanoTime = mTimestamp[1];
            return true;
        }
    }
    public int getUnderrunCount() {
        synchronized (this) {
            return handle() == 0 ? 0 : NativeAudio.nUnderruns(handle());
        }
    }
    @Deprecated public static boolean isDirectPlaybackSupported(android.media.AudioFormat p0, android.media.AudioAttributes p1) {
        return false;
    }
    public boolean isOffloadedPlayback() {
        return false;
    }
    public void pause() throws java.lang.IllegalStateException {
        synchronized (this) {
            if (mState != STATE_INITIALIZED) {
                throw new IllegalStateException("pause() called on uninitialized AudioTrack.");
            }
            mPlayState = PLAYSTATE_PAUSED;
            NativeAudio.nPause(handle());
        }
    }
    public void play() throws java.lang.IllegalStateException {
        synchronized (this) {
            if (mState != STATE_INITIALIZED) {
                throw new IllegalStateException("play() called on uninitialized AudioTrack.");
            }
            if (mPlayState == PLAYSTATE_STOPPED) {
                mNextPeriod = mPeriod;
                mMarkerFired = false;
            }
            mPlayState = PLAYSTATE_PLAYING;
            NativeAudio.nPlay(handle());
        }
        schedulePoll();
    }
    public void registerStreamEventCallback(java.util.concurrent.Executor p0, android.media.AudioTrack.StreamEventCallback p1) {
        if (p1 == null) {
            throw new IllegalArgumentException("Illegal null StreamEventCallback");
        }
        // Tracks are never offloaded (offload is unsupported), so AOSP's non-offloaded answer.
        throw new IllegalStateException("Cannot register StreamEventCallback on non-offloaded AudioTrack");
    }
    public void release() {
        long h;
        synchronized (this) {
            h = handle();
            if (h == 0) {
                return;
            }
            NativeAudio.nInterrupt(h);
        }
        synchronized (mWriteLock) {
            synchronized (this) {
                mRef.handle = 0;
                mState = STATE_UNINITIALIZED;
                mPlayState = PLAYSTATE_STOPPED;
            }
            NativeAudio.nRelease(h);
        }
        mPositionHandler.removeCallbacks(mPoll);
    }
    public int reloadStaticData() {
        synchronized (this) {
            if (mMode == MODE_STREAM || handle() == 0) {
                return ERROR_INVALID_OPERATION;
            }
            if (mPlayState == PLAYSTATE_PLAYING) {
                return ERROR_INVALID_OPERATION;
            }
            NativeAudio.nStop(handle());
            NativeAudio.nSetLoop(handle(), mLoopStart, mLoopEnd, mLoopCount);
            mPlayState = PLAYSTATE_STOPPED;
            return SUCCESS;
        }
    }
    public void removeOnCodecFormatChangedListener(android.media.AudioTrack.OnCodecFormatChangedListener p0) {
        java.util.Objects.requireNonNull(p0);
    }
    public void removeOnRoutingChangedListener(android.media.AudioRouting.OnRoutingChangedListener p0) {
        // The output never changes route.
    }
    @Deprecated public void removeOnRoutingChangedListener(android.media.AudioTrack.OnRoutingChangedListener p0) {
        // The output never changes route.
    }
    public boolean setAudioDescriptionMixLeveldB(float p0) {
        if (Float.isNaN(p0) || p0 > 48.0f) {
            throw new IllegalArgumentException("level is out of range" + p0);
        }
        return false; // No audio description mixing.
    }
    public int setAuxEffectSendLevel(float p0) {
        if (mState == STATE_UNINITIALIZED) {
            return ERROR_INVALID_OPERATION;
        }
        return p0 < 0 ? ERROR : SUCCESS;
    }
    public int setBufferSizeInFrames(int p0) {
        if (mMode == MODE_STATIC || mState == STATE_UNINITIALIZED) {
            return ERROR_INVALID_OPERATION;
        }
        if (p0 < 0) {
            return ERROR_BAD_VALUE;
        }
        // The ring keeps its capacity; report the size in effect.
        return getBufferSizeInFrames();
    }
    public boolean setDualMonoMode(int p0) {
        if (p0 < DUAL_MONO_MODE_OFF || p0 > DUAL_MONO_MODE_RR) {
            throw new IllegalArgumentException("Invalid Dual Mono mode " + p0);
        }
        return false; // The output has no dual mono handling.
    }
    public void setLogSessionId(android.media.metrics.LogSessionId p0) {
        // Playback metrics are not collected; the id is only kept.
        mLogSessionId = java.util.Objects.requireNonNull(p0);
    }
    public int setLoopPoints(int p0, int p1, int p2) {
        synchronized (this) {
            if (mMode == MODE_STREAM || mState == STATE_UNINITIALIZED
                    || mPlayState == PLAYSTATE_PLAYING) {
                return ERROR_INVALID_OPERATION;
            }
            if (p2 != 0 && (p0 < 0 || p0 >= p1)) {
                return ERROR_BAD_VALUE;
            }
            if (!NativeAudio.nSetLoop(handle(), p0, p1, p2)) {
                return ERROR_BAD_VALUE;
            }
            mLoopStart = p0;
            mLoopEnd = p1;
            mLoopCount = p2;
            return SUCCESS;
        }
    }
    public int setNotificationMarkerPosition(int p0) {
        if (mState == STATE_UNINITIALIZED) {
            return ERROR_INVALID_OPERATION;
        }
        synchronized (this) {
            mMarker = p0;
            mMarkerFired = false;
        }
        schedulePoll();
        return SUCCESS;
    }
    public void setOffloadDelayPadding(int p0, int p1) {
        if (p1 < 0) {
            throw new IllegalArgumentException("Illegal negative padding");
        }
        if (p0 < 0) {
            throw new IllegalArgumentException("Illegal negative delay");
        }
        // Tracks are never offloaded (offload is unsupported), so AOSP's non-offloaded answer.
        throw new IllegalStateException("Illegal use of delay/padding on non-offloaded track");
    }
    public void setOffloadEndOfStream() {
        // Tracks are never offloaded (offload is unsupported), so AOSP's non-offloaded answer.
        throw new IllegalStateException("EOS not supported on non-offloaded track");
    }
    public int setPlaybackHeadPosition(int p0) {
        synchronized (this) {
            if (mMode == MODE_STREAM || mState == STATE_UNINITIALIZED
                    || mPlayState == PLAYSTATE_PLAYING) {
                return ERROR_INVALID_OPERATION;
            }
            return NativeAudio.nSetHead(handle(), p0) ? SUCCESS : ERROR_BAD_VALUE;
        }
    }
    public void setPlaybackParams(android.media.PlaybackParams p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("params is null");
        }
        // ponytail: no resampler or time stretch in the stream; only speed and pitch 1 are
        // accepted (AOSP's answer for a rate the track can't play). Add with a native one.
        if ((p0.hasSpeed() && p0.getSpeed() != 1f) || (p0.hasPitch() && p0.getPitch() != 1f)) {
            throw new IllegalArgumentException("arguments out of range");
        }
    }
    public void setPlaybackPositionUpdateListener(android.media.AudioTrack.OnPlaybackPositionUpdateListener p0) {
        setPlaybackPositionUpdateListener(p0, null);
    }
    public void setPlaybackPositionUpdateListener(android.media.AudioTrack.OnPlaybackPositionUpdateListener p0, android.os.Handler p1) {
        synchronized (this) {
            mPositionListener = p0;
            if (p1 != null) {
                mPositionHandler.removeCallbacks(mPoll);
                mPolling = false;
                mPositionHandler = p1;
            }
        }
        schedulePoll();
    }
    public int setPlaybackRate(int p0) {
        if (mState != STATE_INITIALIZED) {
            return ERROR_INVALID_OPERATION;
        }
        if (p0 <= 0) {
            return ERROR_BAD_VALUE;
        }
        // See setPlaybackParams: only the track's own rate plays.
        return p0 == mSampleRate ? SUCCESS : ERROR_BAD_VALUE;
    }
    public int setPositionNotificationPeriod(int p0) {
        if (mState == STATE_UNINITIALIZED) {
            return ERROR_INVALID_OPERATION;
        }
        synchronized (this) {
            mPeriod = Math.max(0, p0);
            long pos = handle() == 0 ? 0 : NativeAudio.nPosition(handle());
            mNextPeriod = pos + mPeriod;
        }
        schedulePoll();
        return SUCCESS;
    }
    public boolean setPreferredDevice(android.media.AudioDeviceInfo p0) {
        return p0 == null;
    }
    public int setPresentation(android.media.AudioPresentation p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("audio presentation is null");
        }
        return ERROR_INVALID_OPERATION; // PCM only: no presentations to select.
    }
    public int setStartThresholdInFrames(int p0) {
        if (p0 < 1) {
            throw new IllegalArgumentException("startThresholdInFrames must be positive");
        }
        // Playback starts with whatever is queued; remember the value for the getter.
        mStartThreshold = Math.min(p0, getBufferSizeInFrames());
        return mStartThreshold;
    }
    @Deprecated protected void setState(int p0) {
        mState = p0;
    }
    @Deprecated public int setStereoVolume(float p0, float p1) {
        if (mState == STATE_UNINITIALIZED) {
            return ERROR_INVALID_OPERATION;
        }
        synchronized (this) {
            mVolumeLeft = Math.max(0f, Math.min(p0, 1f));
            mVolumeRight = Math.max(0f, Math.min(p1, 1f));
            NativeAudio.nSetVolume(handle(), mVolumeLeft, mVolumeRight);
        }
        return SUCCESS;
    }
    public int setVolume(float p0) {
        return setStereoVolume(p0, p0);
    }
    public void stop() throws java.lang.IllegalStateException {
        synchronized (this) {
            if (mState != STATE_INITIALIZED) {
                throw new IllegalStateException("stop() called on uninitialized AudioTrack.");
            }
            mPlayState = PLAYSTATE_STOPPED;
            NativeAudio.nStop(handle());
        }
    }
    public void unregisterStreamEventCallback(android.media.AudioTrack.StreamEventCallback p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("Illegal null StreamEventCallback");
        }
        throw new IllegalStateException("No StreamEventCallback on non-offloaded AudioTrack");
    }
    public int write(byte[] p0, int p1, int p2) {
        return write(p0, p1, p2, WRITE_BLOCKING);
    }
    public int write(byte[] p0, int p1, int p2, int p3) {
        if (mState == STATE_UNINITIALIZED) {
            return ERROR_INVALID_OPERATION;
        }
        if (p0 == null || p1 < 0 || p2 < 0 || p1 + p2 < 0 || p1 + p2 > p0.length || badMode(p3)) {
            return ERROR_BAD_VALUE;
        }
        if (isPcm8()) {
            short[] wide = new short[p2];
            for (int i = 0; i < p2; i++) {
                wide[i] = (short) (((p0[p1 + i] & 0xff) - 128) << 8);
            }
            synchronized (mWriteLock) {
                long h = handle();
                return h == 0 ? ERROR_DEAD_OBJECT : writeShortsLocked(h, wide, 0, p2, p3);
            }
        }
        synchronized (mWriteLock) {
            long h = handle();
            if (h == 0) {
                return ERROR_DEAD_OBJECT;
            }
            int n = NativeAudio.nWriteBytes(h, p0, p1, p2, waitsForRoom(p3));
            wroteStatic(n);
            return n;
        }
    }
    public int write(short[] p0, int p1, int p2) {
        return write(p0, p1, p2, WRITE_BLOCKING);
    }
    public int write(short[] p0, int p1, int p2, int p3) {
        if (mState == STATE_UNINITIALIZED || mEncoding != AudioFormat.ENCODING_PCM_16BIT) {
            return ERROR_INVALID_OPERATION;
        }
        if (p0 == null || p1 < 0 || p2 < 0 || p1 + p2 < 0 || p1 + p2 > p0.length || badMode(p3)) {
            return ERROR_BAD_VALUE;
        }
        synchronized (mWriteLock) {
            long h = handle();
            return h == 0 ? ERROR_DEAD_OBJECT : writeShortsLocked(h, p0, p1, p2, p3);
        }
    }
    public int write(float[] p0, int p1, int p2, int p3) {
        if (mState == STATE_UNINITIALIZED || mEncoding != AudioFormat.ENCODING_PCM_FLOAT) {
            return ERROR_INVALID_OPERATION;
        }
        if (p0 == null || p1 < 0 || p2 < 0 || p1 + p2 < 0 || p1 + p2 > p0.length || badMode(p3)) {
            return ERROR_BAD_VALUE;
        }
        synchronized (mWriteLock) {
            long h = handle();
            if (h == 0) {
                return ERROR_DEAD_OBJECT;
            }
            int n = NativeAudio.nWriteFloats(h, p0, p1, p2, waitsForRoom(p3));
            wroteStatic(n);
            return n;
        }
    }
    public int write(java.nio.ByteBuffer p0, int p1, int p2) {
        if (mState == STATE_UNINITIALIZED) {
            return ERROR_INVALID_OPERATION;
        }
        if (p0 == null || p1 < 0 || p1 > p0.remaining() || badMode(p2)) {
            return ERROR_BAD_VALUE;
        }
        int pos = p0.position();
        int n;
        if (isPcm8() || (!p0.isDirect() && !p0.hasArray())) {
            byte[] copy = new byte[p1];
            p0.duplicate().get(copy);
            n = write(copy, 0, p1, p2);
        } else if (p0.isDirect()) {
            synchronized (mWriteLock) {
                long h = handle();
                if (h == 0) {
                    return ERROR_DEAD_OBJECT;
                }
                n = NativeAudio.nWriteDirect(h, p0, pos, p1, waitsForRoom(p2));
                wroteStatic(n);
            }
        } else {
            n = write(p0.array(), p0.arrayOffset() + pos, p1, p2);
        }
        if (n > 0) {
            p0.position(pos + n);
        }
        return n;
    }
    public int write(java.nio.ByteBuffer p0, int p1, int p2, long p3) {
        return write(p0, p1, p2);
    }
    public static class Builder {
        private AudioAttributes mAttributes;
        private AudioFormat mFormat;
        private int mBufferSize = -1;
        private int mMode = MODE_STREAM;
        private int mSessionId = AudioManager.AUDIO_SESSION_ID_GENERATE;
        private int mPerformanceMode = PERFORMANCE_MODE_NONE;
        private boolean mOffload;
        public Builder() {
        }
        public android.media.AudioTrack build() throws java.lang.UnsupportedOperationException {
            if (mOffload) {
                throw new UnsupportedOperationException("Offloaded playback is not supported");
            }
            AudioAttributes attributes = mAttributes != null ? mAttributes
                    : new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build();
            AudioFormat format = mFormat != null ? mFormat : new AudioFormat.Builder()
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
            int size = mBufferSize;
            if (size < 0) {
                int rate = format.getSampleRate() == 0 ? NativeAudio.OUTPUT_RATE
                        : format.getSampleRate();
                int mask = format.getChannelMask() == 0 ? AudioFormat.CHANNEL_OUT_STEREO
                        : format.getChannelMask();
                size = getMinBufferSize(rate, mask, format.getEncoding());
                if (size < 0) {
                    throw new UnsupportedOperationException("Cannot create AudioTrack");
                }
            }
            try {
                return new AudioTrack(attributes, format, size, mMode, mSessionId, mPerformanceMode);
            } catch (IllegalArgumentException e) {
                throw new UnsupportedOperationException(e.getMessage());
            }
        }
        public android.media.AudioTrack.Builder setAudioAttributes(android.media.AudioAttributes p0) throws java.lang.IllegalArgumentException {
            if (p0 == null) {
                throw new IllegalArgumentException("Illegal null AudioAttributes argument");
            }
            mAttributes = p0;
            return this;
        }
        public android.media.AudioTrack.Builder setAudioFormat(android.media.AudioFormat p0) throws java.lang.IllegalArgumentException {
            if (p0 == null) {
                throw new IllegalArgumentException("Illegal null AudioFormat argument");
            }
            mFormat = p0;
            return this;
        }
        public android.media.AudioTrack.Builder setBufferSizeInBytes(int p0) throws java.lang.IllegalArgumentException {
            if (p0 <= 0) {
                throw new IllegalArgumentException("Invalid buffer size " + p0);
            }
            mBufferSize = p0;
            return this;
        }
        public android.media.AudioTrack.Builder setContext(android.content.Context p0) {
            return this;
        }
        public android.media.AudioTrack.Builder setEncapsulationMode(int p0) {
            if (p0 < ENCAPSULATION_MODE_NONE || p0 > ENCAPSULATION_MODE_ELEMENTARY_STREAM) {
                throw new IllegalArgumentException("Invalid encapsulation mode " + p0);
            }
            // Encapsulation applies to offloaded or tunneled outputs, which don't exist here.
            return this;
        }
        public android.media.AudioTrack.Builder setOffloadedPlayback(boolean p0) {
            mOffload = p0;
            return this;
        }
        public android.media.AudioTrack.Builder setPerformanceMode(int p0) {
            if (p0 < PERFORMANCE_MODE_NONE || p0 > PERFORMANCE_MODE_POWER_SAVING) {
                throw new IllegalArgumentException("Invalid performance mode " + p0);
            }
            mPerformanceMode = p0;
            return this;
        }
        public android.media.AudioTrack.Builder setSessionId(int p0) throws java.lang.IllegalArgumentException {
            if (p0 != AudioManager.AUDIO_SESSION_ID_GENERATE && p0 < 1) {
                throw new IllegalArgumentException("Invalid audio session ID " + p0);
            }
            mSessionId = p0;
            return this;
        }
        public android.media.AudioTrack.Builder setTransferMode(int p0) throws java.lang.IllegalArgumentException {
            if (p0 != MODE_STREAM && p0 != MODE_STATIC) {
                throw new IllegalArgumentException("Invalid transfer mode " + p0);
            }
            mMode = p0;
            return this;
        }
    }
    public static final class MetricsConstants {
        @Deprecated public static final String CHANNELMASK = "android.media.audiorecord.channelmask";
        public static final String CONTENTTYPE = "android.media.audiotrack.type";
        @Deprecated public static final String SAMPLERATE = "android.media.audiorecord.samplerate";
        public static final String STREAMTYPE = "android.media.audiotrack.streamtype";
        public static final String USAGE = "android.media.audiotrack.usage";
        MetricsConstants() {
        }
    }
    public static interface OnCodecFormatChangedListener {
        public void onCodecFormatChanged(android.media.AudioTrack p0, android.media.AudioMetadataReadMap p1);
    }
    public static interface OnPlaybackPositionUpdateListener {
        public void onMarkerReached(android.media.AudioTrack p0);
        public void onPeriodicNotification(android.media.AudioTrack p0);
    }
    @Deprecated public static interface OnRoutingChangedListener extends android.media.AudioRouting.OnRoutingChangedListener {
        @Deprecated public void onRoutingChanged(android.media.AudioTrack p0);
        @Deprecated public default void onRoutingChanged(android.media.AudioRouting p0) {
        }
    }
    public abstract static class StreamEventCallback {
        public StreamEventCallback() {
        }
        public void onDataRequest(android.media.AudioTrack p0, int p1) {
        }
        public void onPresentationEnded(android.media.AudioTrack p0) {
        }
        public void onTearDown(android.media.AudioTrack p0) {
        }
    }
}
