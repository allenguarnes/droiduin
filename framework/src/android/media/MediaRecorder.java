package android.media;

/**
 * Records from AudioRecord and from an input Surface into a file, over the system FFmpeg:
 * MediaCodec encoders and the native muxer (MP4, 3GP, WebM, Ogg, and ADTS and AMR files).
 * One "MediaRecorder" thread reads audio straight into the audio encoder's input buffers and
 * drains both encoders into the muxer, which starts once every track's format is known.
 * Video comes from {@link #getSurface} (VideoSource.SURFACE: GL, Canvas or camera frames, at
 * their eglPresentationTimeANDROID time). VideoSource.CAMERA, MPEG-2 TS and AMR-WB output,
 * and encoders the system FFmpeg lacks (H.263 and MPEG-4 video, AMR-WB, Vorbis, HE-AAC without
 * libfdk-aac) make {@link #prepare} fail as AOSP's does when its recorder can't be set up.
 */
public class MediaRecorder implements android.media.AudioRecordingMonitor, android.media.AudioRouting, android.media.MicrophoneDirection {
    // AOSP's MediaRecorder states (mediarecorder.h).
    private static final int INITIAL = 0;
    private static final int INITIALIZED = 1;
    private static final int CONFIGURED = 2;
    private static final int PREPARED = 3;
    private static final int RECORDING = 4;
    private static final String TAG = "MediaRecorder";
    /** NativeMuxer containers beyond MediaMuxer's (Rust mux.rs). */
    private static final int MUX_ADTS = 5;
    private static final int MUX_AMR = 6;

    private int mState = INITIAL;
    private boolean mOutputSet;
    private boolean mPrivacySensitive;
    private AudioDeviceInfo mPreferredDevice;
    private android.media.metrics.LogSessionId mLogSessionId =
            android.media.metrics.LogSessionId.LOG_SESSION_ID_NONE;

    // Settings (AOSP StagefrightRecorder's defaults).
    private int mAudioSource = -1;
    private int mVideoSource = -1;
    private int mOutputFormat = OutputFormat.DEFAULT;
    private int mAudioEncoder = AudioEncoder.DEFAULT;
    private int mVideoEncoder = VideoEncoder.DEFAULT;
    private int mSampleRate = 8000;
    private int mChannels = 1;
    private int mAudioBitRate = 12200;
    private int mVideoWidth = 176;
    private int mVideoHeight = 144;
    private int mFrameRate = 30;
    private int mVideoBitRate = 192000;
    private int mVideoProfile;
    private int mVideoLevel;
    private int mOrientation;
    private boolean mLocationSet;
    private int mLatitude;
    private int mLongitude;
    private long mMaxDurationUs;
    private long mMaxFileSize;
    private String mPath;
    private java.io.File mFile;
    private java.io.FileDescriptor mFd;
    private android.view.Surface mPersistentSurface;
    private OnInfoListener mInfoListener;
    private OnErrorListener mErrorListener;
    private final android.os.Handler mEvents = new android.os.Handler(
            android.os.Looper.myLooper() != null ? android.os.Looper.myLooper()
                    : android.os.Looper.getMainLooper());

    /** The pipeline of one recording, from prepare() to stop()/reset(). */
    private Session mSession;

    private void requireState(int state, String call) {
        if (mState != state) {
            throw new IllegalStateException(call + " called in an invalid state: " + mState);
        }
    }

    private static void positive(int value, String what) {
        if (value <= 0) {
            throw new IllegalArgumentException(what + " is not positive");
        }
    }

    /** One encoder feeding one muxer track. */
    private static final class Track {
        final MediaCodec codec;
        final boolean video;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int index = -1;
        boolean eos;

        Track(MediaCodec codec, boolean video) {
            this.codec = codec;
            this.video = video;
        }
    }

    /** Encoders, AudioRecord, muxer and the recording thread. */
    private final class Session implements Runnable {
        final long muxer;
        final java.util.List<Track> tracks = new java.util.ArrayList<>();
        final Track audio;
        final Track video;
        final AudioRecord record;
        final android.view.Surface surface;
        final boolean persistent;
        /** Samples that came before every track's format, as copies. */
        final java.util.ArrayList<Object[]> pending = new java.util.ArrayList<>();
        final java.util.concurrent.atomic.AtomicInteger amplitude =
                new java.util.concurrent.atomic.AtomicInteger();
        Thread thread;
        volatile boolean stopping;
        volatile boolean paused;
        boolean started;
        boolean limitReached;
        long startUs;
        long pausedAtUs;
        long pausedUs;
        /** Subtracted from video times (see write). */
        long videoBase = Long.MIN_VALUE;
        long audioFrames;
        long written;
        int failure;

        Session(long muxer, Track audio, AudioRecord record, Track video,
                android.view.Surface surface, boolean persistent) {
            this.muxer = muxer;
            this.audio = audio;
            this.record = record;
            this.video = video;
            this.surface = surface;
            this.persistent = persistent;
            if (audio != null) {
                tracks.add(audio);
            }
            if (video != null) {
                tracks.add(video);
            }
        }

        void start() {
            startUs = System.nanoTime() / 1000;
            for (Track t : tracks) {
                t.codec.start();
            }
            if (record != null) {
                record.startRecording();
            }
            thread = new Thread(this, "MediaRecorder");
            thread.start();
        }

        @Override
        public void run() {
            try {
                while (!stopping) {
                    if (audio != null) {
                        readAudio();
                    }
                    for (Track t : tracks) {
                        drain(t, audio == null ? 10_000 : 0);
                    }
                }
                finish();
            } catch (RuntimeException e) {
                android.util.Log.e(TAG, "recording failed", e);
                failure = MEDIA_RECORDER_ERROR_UNKNOWN;
                mEvents.post(() -> {
                    OnErrorListener l = mErrorListener;
                    if (l != null) {
                        l.onError(MediaRecorder.this, MEDIA_RECORDER_ERROR_UNKNOWN, 0);
                    }
                });
            }
        }

        /** Reads one chunk (about 20 ms) straight into an audio input buffer. */
        private void readAudio() {
            MediaCodec c = audio.codec;
            int i = c.dequeueInputBuffer(20_000);
            if (i < 0) {
                return;
            }
            java.nio.ByteBuffer b = c.getInputBuffer(i);
            int bytesPerFrame = 2 * mChannels;
            int chunk = Math.max(bytesPerFrame, mSampleRate / 50 * bytesPerFrame);
            int n = record.read(b, Math.min(b.capacity(), chunk));
            if (n <= 0 || paused) {
                c.queueInputBuffer(i, 0, 0, 0, 0);
                return;
            }
            int peak = 0;
            b.order(java.nio.ByteOrder.LITTLE_ENDIAN);
            for (int k = 0; k + 1 < n; k += 2) {
                peak = Math.max(peak, Math.abs((int) b.getShort(k)));
            }
            int p = peak;
            amplitude.accumulateAndGet(p, Math::max);
            long pts = audioFrames * 1_000_000L / mSampleRate;
            audioFrames += n / bytesPerFrame;
            c.queueInputBuffer(i, 0, n, pts, 0);
        }

        /** Moves an encoder's ready output to the muxer. */
        private void drain(Track t, long timeoutUs) {
            while (!t.eos) {
                int o = t.codec.dequeueOutputBuffer(t.info, timeoutUs);
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    addTrack(t, t.codec.getOutputFormat());
                    continue;
                }
                if (o < 0) {
                    return;
                }
                t.eos = (t.info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                if (t.info.size > 0
                        && (t.info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    write(t, t.codec.getOutputBuffer(o), t.info);
                }
                t.codec.releaseOutputBuffer(o, false);
            }
        }

        private void addTrack(Track t, MediaFormat f) {
            String mime = f.getString(MediaFormat.KEY_MIME);
            java.util.List<byte[]> csd = new java.util.ArrayList<>();
            for (int i = 0; f.containsKey("csd-" + i); i++) {
                java.nio.ByteBuffer b = f.getByteBuffer("csd-" + i);
                byte[] bytes = new byte[b.remaining()];
                b.duplicate().get(bytes);
                csd.add(bytes);
            }
            int[] ints = {f.getInteger(MediaFormat.KEY_WIDTH, 0),
                f.getInteger(MediaFormat.KEY_HEIGHT, 0),
                f.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0),
                f.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 0),
                f.getInteger(MediaFormat.KEY_BIT_RATE, 0)};
            t.index = NativeMuxer.nAddTrack(muxer, mime, csd.toArray(new byte[0][]), ints, null);
            for (Track other : tracks) {
                if (other.index < 0) {
                    return;
                }
            }
            NativeMuxer.nStart(muxer);
            started = true;
            for (Object[] p : pending) {
                Track pt = (Track) p[0];
                byte[] data = (byte[]) p[1];
                NativeMuxer.nWriteArray(muxer, pt.index, data, 0, data.length, (Long) p[2],
                        (Integer) p[3]);
            }
            pending.clear();
        }

        private void write(Track t, java.nio.ByteBuffer buf, MediaCodec.BufferInfo info) {
            long pts = info.presentationTimeUs;
            if (t.video) {
                // Surface frames carry the producer's times, in any base: the first one is
                // placed at its arrival on the recording's clock, as MPEG4Writer starts each
                // track at its first sample. Paused frames are dropped.
                if (paused) {
                    return;
                }
                if (videoBase == Long.MIN_VALUE) {
                    videoBase = pts - (System.nanoTime() / 1000 - startUs);
                }
                pts -= videoBase + pausedUs;
                if (pts < 0) {
                    return;
                }
            }
            if (limitReached) {
                return;
            }
            if (mMaxDurationUs > 0 && pts >= mMaxDurationUs) {
                limit(MEDIA_RECORDER_INFO_MAX_DURATION_REACHED);
                return;
            }
            written += info.size;
            if (mMaxFileSize > 0 && written >= mMaxFileSize) {
                limit(MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED);
                return;
            }
            if (!started) {
                byte[] copy = new byte[info.size];
                buf.position(info.offset);
                buf.get(copy, 0, info.size);
                pending.add(new Object[] {t, copy, pts, info.flags});
                return;
            }
            NativeMuxer.nWrite(muxer, t.index, buf, info.offset, info.size, pts, info.flags);
        }

        /** A size or duration limit: no more samples; the app is told (and stops). */
        private void limit(int what) {
            limitReached = true;
            mEvents.post(() -> {
                OnInfoListener l = mInfoListener;
                if (l != null) {
                    l.onInfo(MediaRecorder.this, what, 0);
                }
            });
        }

        /** Ends the input, drains both encoders and writes the trailer. */
        private void finish() {
            if (record != null) {
                record.stop();
            }
            if (audio != null) {
                int i = audio.codec.dequeueInputBuffer(1_000_000);
                if (i >= 0) {
                    audio.codec.queueInputBuffer(i, 0, 0, audioFrames * 1_000_000L / mSampleRate,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                }
            }
            if (video != null) {
                video.codec.signalEndOfInputStream();
            }
            long deadline = System.nanoTime() + 3_000_000_000L;
            for (Track t : tracks) {
                while (!t.eos && System.nanoTime() < deadline) {
                    drain(t, 10_000);
                }
            }
        }

        void pause() {
            pausedAtUs = System.nanoTime() / 1000;
            paused = true;
        }

        void resume() {
            pausedUs += System.nanoTime() / 1000 - pausedAtUs;
            paused = false;
            if (video != null) {
                android.os.Bundle sync = new android.os.Bundle();
                sync.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                video.codec.setParameters(sync);
            }
        }

        /** Stops the thread; true when something was recorded and the file is complete. */
        boolean stop() {
            stopping = true;
            if (thread != null) {
                try {
                    thread.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            boolean ok = started && failure == 0;
            if (started) {
                try {
                    NativeMuxer.nStop(muxer);
                } catch (IllegalStateException e) {
                    ok = false;
                }
            }
            return ok;
        }

        void release() {
            for (Track t : tracks) {
                t.codec.release();
            }
            if (record != null) {
                record.release();
            }
            if (surface != null && !persistent) {
                surface.release();
            }
            NativeMuxer.nFree(muxer);
        }
    }

    public static final int MEDIA_ERROR_SERVER_DIED = 100;
    public static final int MEDIA_RECORDER_ERROR_UNKNOWN = 1;
    public static final int MEDIA_RECORDER_INFO_MAX_DURATION_REACHED = 800;
    public static final int MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING = 802;
    public static final int MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED = 801;
    public static final int MEDIA_RECORDER_INFO_NEXT_OUTPUT_FILE_STARTED = 803;
    public static final int MEDIA_RECORDER_INFO_UNKNOWN = 1;
    @Deprecated public MediaRecorder() {
    }
    public MediaRecorder(android.content.Context p0) {
        java.util.Objects.requireNonNull(p0, "context must not be null");
    }
    public void addOnRoutingChangedListener(android.media.AudioRouting.OnRoutingChangedListener p0, android.os.Handler p1) {
        // Routing never changes: the default input only.
    }
    protected void finalize() {
        // The session's codecs and AudioRecord free themselves; release() is the app's.
    }
    public java.util.List<android.media.MicrophoneInfo> getActiveMicrophones() throws java.io.IOException {
        return new java.util.ArrayList<>();
    }
    public android.media.AudioRecordingConfiguration getActiveRecordingConfiguration() {
        Session s = mSession;
        return s != null && s.record != null && mState == RECORDING
                ? s.record.getActiveRecordingConfiguration() : null;
    }
    public static final int getAudioSourceMax() {
        return AudioSource.VOICE_PERFORMANCE;
    }
    public android.media.metrics.LogSessionId getLogSessionId() {
        return mLogSessionId;
    }
    /** The largest absolute sample since the last call (0 for video-only recordings). */
    public int getMaxAmplitude() throws java.lang.IllegalStateException {
        if (mState != RECORDING) {
            throw new IllegalStateException("getMaxAmplitude called in an invalid state: "
                    + mState);
        }
        return mSession.amplitude.getAndSet(0);
    }
    public android.os.PersistableBundle getMetrics() {
        return new android.os.PersistableBundle();
    }
    public android.media.AudioDeviceInfo getPreferredDevice() {
        return mPreferredDevice;
    }
    public android.media.AudioDeviceInfo getRoutedDevice() {
        Session s = mSession;
        return s != null && s.record != null ? s.record.getRoutedDevice() : null;
    }
    public java.util.List<android.media.AudioDeviceInfo> getRoutedDevices() {
        java.util.List<AudioDeviceInfo> out = new java.util.ArrayList<>();
        AudioDeviceInfo d = getRoutedDevice();
        if (d != null) {
            out.add(d);
        }
        return out;
    }
    /** The video input Surface (VideoSource.SURFACE), after prepare(). */
    public android.view.Surface getSurface() {
        Session s = mSession;
        if ((mState != PREPARED && mState != RECORDING) || s == null || s.surface == null) {
            throw new IllegalStateException("getSurface called in an invalid state: " + mState);
        }
        return s.surface;
    }
    public boolean isPrivacySensitive() {
        return mPrivacySensitive;
    }
    public void pause() throws java.lang.IllegalStateException {
        if (mState != RECORDING) {
            throw new IllegalStateException("pause called in an invalid state: " + mState);
        }
        if (!mSession.paused) {
            mSession.pause();
        }
    }

    /** NativeMuxer's container for the output format, or -1. */
    private static int container(int outputFormat) {
        switch (outputFormat) {
            case OutputFormat.DEFAULT:
            case OutputFormat.THREE_GPP:
                return MediaMuxer.OutputFormat.MUXER_OUTPUT_3GPP;
            case OutputFormat.MPEG_4:
                return MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4;
            case OutputFormat.WEBM:
                return MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM;
            case OutputFormat.OGG:
                return MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG;
            case OutputFormat.AAC_ADTS:
                return MUX_ADTS;
            case OutputFormat.AMR_NB:
                return MUX_AMR;
            default:
                return -1;
        }
    }

    /** The audio encoder's type and AAC profile ({mime, profile}), or null. */
    private static Object[] audioType(int encoder) {
        switch (encoder) {
            case AudioEncoder.DEFAULT:
            case AudioEncoder.AMR_NB:
                return new Object[] {MediaFormat.MIMETYPE_AUDIO_AMR_NB, 0};
            case AudioEncoder.AAC:
                return new Object[] {MediaFormat.MIMETYPE_AUDIO_AAC,
                        MediaCodecInfo.CodecProfileLevel.AACObjectLC};
            case AudioEncoder.HE_AAC:
                return new Object[] {MediaFormat.MIMETYPE_AUDIO_AAC,
                        MediaCodecInfo.CodecProfileLevel.AACObjectHE};
            case AudioEncoder.AAC_ELD:
                return new Object[] {MediaFormat.MIMETYPE_AUDIO_AAC,
                        MediaCodecInfo.CodecProfileLevel.AACObjectELD};
            case AudioEncoder.OPUS:
                return new Object[] {MediaFormat.MIMETYPE_AUDIO_OPUS, 0};
            case AudioEncoder.VORBIS:
                return new Object[] {MediaFormat.MIMETYPE_AUDIO_VORBIS, 0};
            case AudioEncoder.AMR_WB:
                return new Object[] {MediaFormat.MIMETYPE_AUDIO_AMR_WB, 0};
            default:
                return null;
        }
    }

    /** The video encoder's type, or null (H.263 and MPEG-4 have no encoder here). */
    private static String videoType(int encoder) {
        switch (encoder) {
            case VideoEncoder.H264:
                return MediaFormat.MIMETYPE_VIDEO_AVC;
            case VideoEncoder.HEVC:
                return MediaFormat.MIMETYPE_VIDEO_HEVC;
            case VideoEncoder.VP8:
                return MediaFormat.MIMETYPE_VIDEO_VP8;
            case VideoEncoder.VP9:
                return MediaFormat.MIMETYPE_VIDEO_VP9;
            case VideoEncoder.AV1:
                return MediaFormat.MIMETYPE_VIDEO_AV1;
            default:
                return null;
        }
    }

    private static java.io.IOException prepareFailed(String why) {
        android.util.Log.w(TAG, "prepare failed: " + why);
        return new java.io.IOException("prepare failed.");
    }

    public void prepare() throws java.io.IOException, java.lang.IllegalStateException {
        requireState(CONFIGURED, "prepare");
        if (!mOutputSet) {
            throw new IllegalStateException("prepare called before an output file was set");
        }
        int container = container(mOutputFormat);
        if (container < 0) {
            throw prepareFailed("output format " + mOutputFormat + " is not supported");
        }
        if (mVideoSource == VideoSource.CAMERA || mVideoSource == VideoSource.DEFAULT) {
            throw prepareFailed("the camera video source is not supported; use SURFACE");
        }
        Track audio = null;
        AudioRecord record = null;
        Track video = null;
        android.view.Surface surface = null;
        long muxer = 0;
        try {
            if (mAudioSource >= 0) {
                Object[] type = audioType(mAudioEncoder);
                if (type == null) {
                    throw prepareFailed("audio encoder " + mAudioEncoder);
                }
                MediaFormat f = MediaFormat.createAudioFormat((String) type[0], mSampleRate,
                        mChannels);
                f.setInteger(MediaFormat.KEY_BIT_RATE, mAudioBitRate);
                if ((Integer) type[1] != 0) {
                    f.setInteger(MediaFormat.KEY_AAC_PROFILE, (Integer) type[1]);
                }
                audio = new Track(encoder((String) type[0], f), false);
                int mask = mChannels == 1 ? AudioFormat.CHANNEL_IN_MONO
                        : AudioFormat.CHANNEL_IN_STEREO;
                int size = Math.max(AudioRecord.getMinBufferSize(mSampleRate, mask,
                        AudioFormat.ENCODING_PCM_16BIT), mSampleRate * mChannels * 2 / 5);
                record = new AudioRecord(mAudioSource, mSampleRate, mask,
                        AudioFormat.ENCODING_PCM_16BIT, size);
                if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                    throw prepareFailed("no audio input");
                }
            }
            if (mVideoSource == VideoSource.SURFACE) {
                String mime = videoType(mVideoEncoder);
                if (mime == null) {
                    throw prepareFailed("video encoder " + mVideoEncoder);
                }
                MediaFormat f = MediaFormat.createVideoFormat(mime, mVideoWidth, mVideoHeight);
                f.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                f.setInteger(MediaFormat.KEY_BIT_RATE, mVideoBitRate);
                f.setInteger(MediaFormat.KEY_FRAME_RATE, mFrameRate);
                f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
                if (mVideoProfile > 0) {
                    f.setInteger(MediaFormat.KEY_PROFILE, mVideoProfile);
                    f.setInteger(MediaFormat.KEY_LEVEL, mVideoLevel);
                }
                video = new Track(encoder(mime, f), true);
                if (mPersistentSurface != null) {
                    video.codec.setInputSurface(mPersistentSurface);
                    surface = mPersistentSurface;
                } else {
                    surface = video.codec.createInputSurface();
                }
            }
            if (audio == null && video == null) {
                throw new IllegalStateException("prepare called without an audio or video source");
            }
            muxer = openMuxer(container);
            if (mOrientation != 0) {
                NativeMuxer.nSetOrientation(muxer, mOrientation);
            }
            if (mLocationSet && (container == MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
                    || container == MediaMuxer.OutputFormat.MUXER_OUTPUT_3GPP)) {
                NativeMuxer.nSetLocation(muxer, mLatitude, mLongitude);
            }
        } catch (java.io.IOException | RuntimeException e) {
            if (audio != null) {
                audio.codec.release();
            }
            if (record != null) {
                record.release();
            }
            if (video != null) {
                video.codec.release();
            }
            if (muxer != 0) {
                NativeMuxer.nFree(muxer);
            }
            if (e instanceof java.io.IOException || e instanceof IllegalStateException) {
                throw e;
            }
            throw prepareFailed(e.toString());
        }
        mSession = new Session(muxer, audio, record, video, surface,
                surface != null && surface == mPersistentSurface);
        mState = PREPARED;
    }

    private static MediaCodec encoder(String mime, MediaFormat f) throws java.io.IOException {
        MediaCodec c;
        try {
            c = MediaCodec.createEncoderByType(mime);
        } catch (IllegalArgumentException e) {
            throw prepareFailed("no " + mime + " encoder");
        }
        try {
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        } catch (IllegalArgumentException | IllegalStateException e) {
            c.release();
            throw prepareFailed(mime + ": " + e.getMessage());
        }
        return c;
    }

    private long openMuxer(int container) throws java.io.IOException {
        if (mFd != null) {
            return NativeMuxer.nOpen(mFd, container);
        }
        java.io.File file = mFile != null ? mFile : new java.io.File(mPath);
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(file, "rw")) {
            raf.setLength(0);
            return NativeMuxer.nOpen(raf.getFD(), container);
        }
    }

    public void registerAudioRecordingCallback(java.util.concurrent.Executor p0, android.media.AudioManager.AudioRecordingCallback p1) {
        if (p0 == null || p1 == null) {
            throw new IllegalArgumentException("Illegal null argument");
        }
        // The recording's configuration never changes while it runs.
    }
    public void release() {
        endSession();
        mState = INITIAL;
    }

    /** Stops and frees a session, if any. */
    private void endSession() {
        Session s = mSession;
        mSession = null;
        if (s != null) {
            if (mState == RECORDING) {
                s.stop();
            }
            s.release();
        }
    }
    public void removeOnRoutingChangedListener(android.media.AudioRouting.OnRoutingChangedListener p0) {
    }
    public void reset() {
        endSession();
        mState = INITIAL;
        mOutputSet = false;
        mAudioSource = -1;
        mVideoSource = -1;
        mOutputFormat = OutputFormat.DEFAULT;
        mAudioEncoder = AudioEncoder.DEFAULT;
        mVideoEncoder = VideoEncoder.DEFAULT;
        mSampleRate = 8000;
        mChannels = 1;
        mAudioBitRate = 12200;
        mVideoWidth = 176;
        mVideoHeight = 144;
        mFrameRate = 30;
        mVideoBitRate = 192000;
        mVideoProfile = 0;
        mVideoLevel = 0;
        mOrientation = 0;
        mLocationSet = false;
        mMaxDurationUs = 0;
        mMaxFileSize = 0;
        mPath = null;
        mFile = null;
        mFd = null;
    }
    public void resume() throws java.lang.IllegalStateException {
        if (mState != RECORDING) {
            throw new IllegalStateException("resume called in an invalid state: " + mState);
        }
        if (mSession.paused) {
            mSession.resume();
        }
    }
    public void setAudioChannels(int p0) {
        positive(p0, "Number of channels");
        mChannels = p0;
    }
    public void setAudioEncoder(int p0) throws java.lang.IllegalStateException {
        requireState(CONFIGURED, "setAudioEncoder");
        mAudioEncoder = p0;
    }
    public void setAudioEncodingBitRate(int p0) {
        positive(p0, "Audio encoding bit rate");
        mAudioBitRate = p0;
    }
    public void setAudioProfile(android.media.EncoderProfiles.AudioProfile p0) {
        setAudioEncodingBitRate(p0.getBitrate());
        setAudioChannels(p0.getChannels());
        setAudioSamplingRate(p0.getSampleRate());
        setAudioEncoder(p0.getCodec());
    }
    public void setAudioSamplingRate(int p0) {
        positive(p0, "Audio sampling rate");
        mSampleRate = p0;
    }
    public void setAudioSource(int p0) throws java.lang.IllegalStateException {
        if (mState > INITIALIZED) {
            throw new IllegalStateException("setAudioSource called in an invalid state: " + mState);
        }
        if (p0 < AudioSource.DEFAULT || p0 > AudioSource.VOICE_PERFORMANCE) {
            throw new RuntimeException("setAudioSource failed.");
        }
        if (p0 == AudioSource.VOICE_COMMUNICATION || p0 == AudioSource.CAMCORDER) {
            mPrivacySensitive = true;
        }
        mAudioSource = p0;
        mState = INITIALIZED;
    }
    @Deprecated public void setCamera(android.hardware.Camera p0) {
    }
    public void setCaptureRate(double p0) {
    }
    public void setInputSurface(android.view.Surface p0) {
        java.util.Objects.requireNonNull(p0);
        mPersistentSurface = p0;
    }
    public void setLocation(float p0, float p1) {
        int lat = Math.round(p0 * 10000);
        int lon = Math.round(p1 * 10000);
        if (lat > 900000 || lat < -900000) {
            throw new IllegalArgumentException("Latitude: " + p0 + " out of range.");
        }
        if (lon > 1800000 || lon < -1800000) {
            throw new IllegalArgumentException("Longitude: " + p1 + " out of range");
        }
        mLatitude = lat;
        mLongitude = lon;
        mLocationSet = true;
    }
    public void setLogSessionId(android.media.metrics.LogSessionId p0) {
        mLogSessionId = java.util.Objects.requireNonNull(p0);
    }
    public void setMaxDuration(int p0) throws java.lang.IllegalArgumentException {
        mMaxDurationUs = p0 > 0 ? p0 * 1000L : 0;
    }
    public void setMaxFileSize(long p0) throws java.lang.IllegalArgumentException {
        mMaxFileSize = Math.max(0, p0);
    }
    public void setNextOutputFile(java.io.FileDescriptor p0) throws java.io.IOException {
        throw new IllegalStateException("setNextOutputFile called in an invalid state: not prepared");
    }
    public void setNextOutputFile(java.io.File p0) throws java.io.IOException {
        throw new IllegalStateException("setNextOutputFile called in an invalid state: not prepared");
    }
    public void setOnErrorListener(android.media.MediaRecorder.OnErrorListener p0) {
        mErrorListener = p0;
    }
    public void setOnInfoListener(android.media.MediaRecorder.OnInfoListener p0) {
        mInfoListener = p0;
    }
    public void setOrientationHint(int p0) {
        if (p0 != 0 && p0 != 90 && p0 != 180 && p0 != 270) {
            throw new IllegalArgumentException("Unsupported angle: " + p0);
        }
        mOrientation = p0;
    }
    public void setOutputFile(java.io.FileDescriptor p0) throws java.lang.IllegalStateException {
        requireState(CONFIGURED, "setOutputFile");
        mFd = p0;
        mFile = null;
        mPath = null;
        mOutputSet = true;
    }
    public void setOutputFile(java.io.File p0) {
        requireState(CONFIGURED, "setOutputFile");
        mFile = p0;
        mFd = null;
        mPath = null;
        mOutputSet = true;
    }
    public void setOutputFile(String p0) throws java.lang.IllegalStateException {
        requireState(CONFIGURED, "setOutputFile");
        mPath = p0;
        mFd = null;
        mFile = null;
        mOutputSet = true;
    }
    public void setOutputFormat(int p0) throws java.lang.IllegalStateException {
        requireState(INITIALIZED, "setOutputFormat");
        mOutputFormat = p0;
        mState = CONFIGURED;
    }
    public boolean setPreferredDevice(android.media.AudioDeviceInfo p0) {
        if (p0 != null && !p0.isSource()) {
            return false;
        }
        mPreferredDevice = p0;
        return true;
    }
    public boolean setPreferredMicrophoneDirection(int p0) {
        return false;
    }
    public boolean setPreferredMicrophoneFieldDimension(float p0) {
        if (p0 < -1f || p0 > 1f) {
            throw new IllegalArgumentException("Argument must fall between -1 & 1 (inclusive)");
        }
        return false;
    }
    public void setPreviewDisplay(android.view.Surface p0) {
    }
    public void setPrivacySensitive(boolean p0) {
        mPrivacySensitive = p0;
    }
    public void setProfile(android.media.CamcorderProfile p0) {
        setOutputFormat(p0.fileFormat);
        setVideoFrameRate(p0.videoFrameRate);
        setVideoSize(p0.videoFrameWidth, p0.videoFrameHeight);
        setVideoEncodingBitRate(p0.videoBitRate);
        setVideoEncoder(p0.videoCodec);
        if (p0.quality < CamcorderProfile.QUALITY_TIME_LAPSE_LOW
                || p0.quality > CamcorderProfile.QUALITY_TIME_LAPSE_8KUHD) {
            setAudioEncodingBitRate(p0.audioBitRate);
            setAudioChannels(p0.audioChannels);
            setAudioSamplingRate(p0.audioSampleRate);
            setAudioEncoder(p0.audioCodec);
        }
    }
    public void setVideoEncoder(int p0) throws java.lang.IllegalStateException {
        requireState(CONFIGURED, "setVideoEncoder");
        mVideoEncoder = p0;
    }
    public void setVideoEncodingBitRate(int p0) {
        positive(p0, "Video encoding bit rate");
        mVideoBitRate = p0;
    }
    public void setVideoEncodingProfileLevel(int p0, int p1) {
        positive(p0, "Video encoding profile");
        positive(p1, "Video encoding level");
        mVideoProfile = p0;
        mVideoLevel = p1;
    }
    public void setVideoFrameRate(int p0) throws java.lang.IllegalStateException {
        requireState(CONFIGURED, "setVideoFrameRate");
        positive(p0, "Video frame rate");
        mFrameRate = p0;
    }
    public void setVideoProfile(android.media.EncoderProfiles.VideoProfile p0) {
        setVideoFrameRate(p0.getFrameRate());
        setVideoSize(p0.getWidth(), p0.getHeight());
        setVideoEncodingBitRate(p0.getBitrate());
        setVideoEncoder(p0.getCodec());
    }
    public void setVideoSize(int p0, int p1) throws java.lang.IllegalStateException {
        requireState(CONFIGURED, "setVideoSize");
        positive(p0, "Video size width");
        positive(p1, "Video size height");
        mVideoWidth = p0;
        mVideoHeight = p1;
    }
    public void setVideoSource(int p0) throws java.lang.IllegalStateException {
        if (mState > INITIALIZED) {
            throw new IllegalStateException("setVideoSource called in an invalid state: " + mState);
        }
        if (p0 < VideoSource.DEFAULT || p0 > VideoSource.SURFACE) {
            throw new RuntimeException("setVideoSource failed.");
        }
        mVideoSource = p0;
        mState = INITIALIZED;
    }
    public void start() throws java.lang.IllegalStateException {
        requireState(PREPARED, "start");
        try {
            mSession.start();
        } catch (RuntimeException e) {
            android.util.Log.w(TAG, "start failed", e);
            throw new RuntimeException("start failed.");
        }
        mState = RECORDING;
    }
    /** Ends the recording; AOSP's RuntimeException when nothing was recorded. */
    public void stop() throws java.lang.IllegalStateException {
        requireState(RECORDING, "stop");
        Session s = mSession;
        mSession = null;
        boolean ok = s.stop();
        s.release();
        mState = INITIAL;
        if (!ok) {
            throw new RuntimeException("stop failed.");
        }
    }
    public void unregisterAudioRecordingCallback(android.media.AudioManager.AudioRecordingCallback p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("Illegal null AudioRecordingCallback argument");
        }
    }
    public final class AudioEncoder {
        public static final int AAC = 3;
        public static final int AAC_ELD = 5;
        public static final int AMR_NB = 1;
        public static final int AMR_WB = 2;
        public static final int DEFAULT = 0;
        public static final int HE_AAC = 4;
        public static final int OPUS = 7;
        public static final int VORBIS = 6;
        AudioEncoder() {
        }
    }
    public final class AudioSource {
        public static final int CAMCORDER = 5;
        public static final int DEFAULT = 0;
        public static final int MIC = 1;
        public static final int REMOTE_SUBMIX = 8;
        public static final int UNPROCESSED = 9;
        public static final int VOICE_CALL = 4;
        public static final int VOICE_COMMUNICATION = 7;
        public static final int VOICE_DOWNLINK = 3;
        public static final int VOICE_PERFORMANCE = 10;
        public static final int VOICE_RECOGNITION = 6;
        public static final int VOICE_UPLINK = 2;
        AudioSource() {
        }
    }
    public static final class MetricsConstants {
        public static final String AUDIO_BITRATE = "android.media.mediarecorder.audio-bitrate";
        public static final String AUDIO_CHANNELS = "android.media.mediarecorder.audio-channels";
        public static final String AUDIO_SAMPLERATE = "android.media.mediarecorder.audio-samplerate";
        public static final String AUDIO_TIMESCALE = "android.media.mediarecorder.audio-timescale";
        public static final String CAPTURE_FPS = "android.media.mediarecorder.capture-fps";
        public static final String CAPTURE_FPS_ENABLE = "android.media.mediarecorder.capture-fpsenable";
        public static final String FRAMERATE = "android.media.mediarecorder.frame-rate";
        public static final String HEIGHT = "android.media.mediarecorder.height";
        public static final String MOVIE_TIMESCALE = "android.media.mediarecorder.movie-timescale";
        public static final String ROTATION = "android.media.mediarecorder.rotation";
        public static final String VIDEO_BITRATE = "android.media.mediarecorder.video-bitrate";
        public static final String VIDEO_IFRAME_INTERVAL = "android.media.mediarecorder.video-iframe-interval";
        public static final String VIDEO_LEVEL = "android.media.mediarecorder.video-encoder-level";
        public static final String VIDEO_PROFILE = "android.media.mediarecorder.video-encoder-profile";
        public static final String VIDEO_TIMESCALE = "android.media.mediarecorder.video-timescale";
        public static final String WIDTH = "android.media.mediarecorder.width";
        MetricsConstants() {
        }
    }
    public static interface OnErrorListener {
        public void onError(android.media.MediaRecorder p0, int p1, int p2);
    }
    public static interface OnInfoListener {
        public void onInfo(android.media.MediaRecorder p0, int p1, int p2);
    }
    public final class OutputFormat {
        public static final int AAC_ADTS = 6;
        public static final int AMR_NB = 3;
        public static final int AMR_WB = 4;
        public static final int DEFAULT = 0;
        public static final int MPEG_2_TS = 8;
        public static final int MPEG_4 = 2;
        public static final int OGG = 11;
        @Deprecated public static final int RAW_AMR = 3;
        public static final int THREE_GPP = 1;
        public static final int WEBM = 9;
        OutputFormat() {
        }
    }
    public final class VideoEncoder {
        public static final int AV1 = 8;
        public static final int DEFAULT = 0;
        public static final int DOLBY_VISION = 7;
        public static final int H263 = 1;
        public static final int H264 = 2;
        public static final int HEVC = 5;
        public static final int MPEG_4_SP = 3;
        public static final int VP8 = 4;
        public static final int VP9 = 6;
        VideoEncoder() {
        }
    }
    public final class VideoSource {
        public static final int CAMERA = 1;
        public static final int DEFAULT = 0;
        public static final int SURFACE = 2;
        VideoSource() {
        }
    }
}
