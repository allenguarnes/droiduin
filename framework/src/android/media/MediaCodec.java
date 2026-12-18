package android.media;

public final class MediaCodec {
    public static final int BUFFER_FLAG_CODEC_CONFIG = 2;
    public static final int BUFFER_FLAG_DECODE_ONLY = 32;
    public static final int BUFFER_FLAG_END_OF_STREAM = 4;
    public static final int BUFFER_FLAG_KEY_FRAME = 1;
    public static final int BUFFER_FLAG_PARTIAL_FRAME = 8;
    @Deprecated public static final int BUFFER_FLAG_SYNC_FRAME = 1;
    public static final int CONFIGURE_FLAG_DETACHED_SURFACE = 8;
    public static final int CONFIGURE_FLAG_ENCODE = 1;
    public static final int CONFIGURE_FLAG_USE_BLOCK_MODEL = 2;
    public static final int CONFIGURE_FLAG_USE_CRYPTO_ASYNC = 4;
    public static final int CRYPTO_MODE_AES_CBC = 2;
    public static final int CRYPTO_MODE_AES_CTR = 1;
    public static final int CRYPTO_MODE_UNENCRYPTED = 0;
    @Deprecated public static final int INFO_OUTPUT_BUFFERS_CHANGED = -3;
    public static final int INFO_OUTPUT_FORMAT_CHANGED = -2;
    public static final int INFO_TRY_AGAIN_LATER = -1;
    public static final String PARAMETER_KEY_HDR10_PLUS_INFO = "hdr10-plus-info";
    public static final String PARAMETER_KEY_LOW_LATENCY = "low-latency";
    public static final String PARAMETER_KEY_OFFSET_TIME = "time-offset-us";
    public static final String PARAMETER_KEY_QP_OFFSET_MAP = "qp-offset-map";
    public static final String PARAMETER_KEY_QP_OFFSET_RECTS = "qp-offset-rects";
    public static final String PARAMETER_KEY_REQUEST_SYNC_FRAME = "request-sync";
    public static final String PARAMETER_KEY_SUSPEND = "drop-input-frames";
    public static final String PARAMETER_KEY_SUSPEND_TIME = "drop-start-time-us";
    public static final String PARAMETER_KEY_TUNNEL_PEEK = "tunnel-peek";
    public static final String PARAMETER_KEY_VIDEO_BITRATE = "video-bitrate";
    public static final int VIDEO_SCALING_MODE_SCALE_TO_FIT = 1;
    public static final int VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING = 2;
    // Droiduin: decoders and encoders over the system FFmpeg (NativeCodec / natives/codec.rs,
    // NativeEncoder / natives/encoder.rs); no DRM. One lock guards all state. Coding runs in
    // pump(): on the calling thread in synchronous mode, on a per-codec "MediaCodec" thread in
    // asynchronous mode, whose events go to the callback's Handler. Input buffers are direct
    // ByteBuffers fed to FFmpeg as-is; each output (PCM or I420 for decoders, packets for
    // encoders) is written straight into a direct output buffer. Buffers (NativeCodec.buffer)
    // are made when first used, take memory only for the pages touched, and give it back when
    // the codec stops; an app that kept one reads zeros. A hardware video decoder
    // (MediaCodecList) decodes on the GPU where that pays (natives/codec.rs): configured with
    // a Surface the compositor shows its frames on as they are (dmabufs), or with no Surface
    // where the machine reads frames back faster than software decodes them (then from a key
    // frame after its first frames, which software decodes). With any other
    // output (a SurfaceTexture, an ImageReader, headless) it decodes in software, as FFmpeg's
    // software decoder does, because downloading GPU frames costs more than that.
    // With a Surface a decoder keeps each frame as decoded (mHoldFrames) and renders a GPU
    // frame by handing it to the compositor; any other frame or Surface gets it converted to
    // BGRA straight into the native surface's buffer. setOutputSurface keeps the decoder: a
    // GPU one whose new Surface can't show its frames converts them until software takes over
    // at the next key frame, a software one stays software. An
    // encoder's input Surface is a SurfaceTexture's: every frame produced into it (EGL swap,
    // Canvas post, camera frame) reaches onInputFrame synchronously on the producing thread,
    // which encodes it at its eglPresentationTimeANDROID time.
    private static final int UNINITIALIZED = 0;
    private static final int CONFIGURED = 1;
    private static final int EXECUTING = 2;
    private static final int FLUSHED = 3;
    private static final int ERROR = 4;
    private static final int RELEASED = 5;
    /** Input slots, as Codec2 gives a software codec (its smoothness factor). */
    private static final int INPUTS = 4;
    /**
     * Output slots: the decoder decodes at most this many frames ahead of the app. With 4, a
     * 1080x1920 feed with four preloading decoders beside it dropped 512 frames in 90 s
     * where 8 dropped 142; a slot takes memory only once a frame was written to it.
     */
    private static final int OUTPUTS = 8;
    /** A format change in the ready queue (sync mode). */
    private static final int FORMAT_MARK = -1;
    private static final int MSG_INPUT = 1;
    private static final int MSG_OUTPUT = 2;
    private static final int MSG_FORMAT = 3;
    private static final int MSG_ERROR = 4;

    private final Object mLock = new Object();
    private final MediaCodecInfo mInfo;
    private final String mMime;
    private final boolean mVideo;
    private final boolean mEncoder;
    private final NativeRef mRef;
    /** Input buffers in use (0 for a Surface encoder). */
    private int mInputCount;
    /** Encoder input layout: NV12 (semi-planar) rather than I420. */
    private boolean mNv12;
    /** An encoder configured with COLOR_FormatSurface. */
    private boolean mSurfaceInput;
    /** The input Surface's SurfaceTexture, and whether it is a persistent one. */
    private android.graphics.SurfaceTexture mInputTexture;
    private boolean mPersistentInput;
    private boolean mInputEos;
    /** Persistent input surfaces (createPersistentInputSurface), by Surface. */
    private static final java.util.Map<android.view.Surface, Boolean> sPersistent =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private int mState = UNINITIALIZED;
    private MediaFormat mInputFormat;
    private MediaFormat mOutputFormat;
    private android.view.Surface mSurface;

    /** Input buffers, each made when the app first asks for it (input()). */
    private final java.nio.ByteBuffer[] mInputs = new java.nio.ByteBuffer[INPUTS];
    private int mInputSize;
    /** Input buffers free to dequeue (sync) or announced (async), a FIFO ring. */
    private final IntRing mFreeInputs = new IntRing(INPUTS);
    /** Queued input waiting for the decoder, a FIFO ring, with its metadata per index. */
    private final IntRing mPendingInputs = new IntRing(INPUTS);
    private final int[] mInOffset = new int[INPUTS];
    private final int[] mInSize = new int[INPUTS];
    private final long[] mInPts = new long[INPUTS];
    private final int[] mInFlags = new int[INPUTS];
    private final boolean[] mInputOwned = new boolean[INPUTS];

    private final java.nio.ByteBuffer[] mOutputs = new java.nio.ByteBuffer[OUTPUTS];
    /** The read-only views of mOutputs that apps get, as on Android. */
    private final java.nio.ByteBuffer[] mOutputViews = new java.nio.ByteBuffer[OUTPUTS];
    private final BufferInfo[] mOutInfo = new BufferInfo[OUTPUTS];
    private final boolean[] mOutputBusy = new boolean[OUTPUTS];
    /**
     * A video decoder configured with a Surface keeps each frame as it was decoded (on the
     * GPU, for a hardware decoder) in its output slot's native frame, so rendering needs no
     * copy; the frame is written into the slot's ByteBuffer only if the app reads it.
     */
    private boolean mHoldFrames;
    /** The slot's frame is held natively; and already written into its ByteBuffer. */
    private final boolean[] mHeld = new boolean[OUTPUTS];
    private final boolean[] mCopied = new boolean[OUTPUTS];
    /** Decoded outputs not yet dequeued (sync), with FORMAT_MARK for format changes. */
    private final IntRing mReady = new IntRing(2 * OUTPUTS + 2);
    private final java.util.ArrayDeque<MediaFormat> mPendingFormats = new java.util.ArrayDeque<>();
    /** The decoder's latest output format, whether or not the app has been told yet. */
    private MediaFormat mDecodedFormat;
    /**
     * A flush dropped mDecodedFormat's announcement: it goes out again before the next output
     * buffer (the decoder won't repeat it), as Android announces a format with the first
     * buffer whose format the app hasn't seen.
     */
    private boolean mReannounce;
    /** nReceive's output event; a video format's carries its colour description. */
    private final long[] mEvent = new long[9];
    private boolean mEosOut;
    private boolean mLegacyOutputs;
    private boolean mBuffersChanged;
    private int mWidth;
    private int mHeight;
    /** The decoded video's color-standard and color-range (0: unspecified), for rendering. */
    private int mColorStandard;
    private int mColorRange;

    private MediaCodec.Callback mCallback;
    private android.os.Handler mCallbackHandler;
    private android.os.HandlerThread mThread;
    private android.os.Handler mCodecHandler;
    private boolean mPumpScheduled;
    /** Bumped by flush/stop: queued callback events from before are dropped. */
    private int mGeneration;
    private final Runnable mPump = () -> {
        synchronized (mLock) {
            mPumpScheduled = false;
            if (mState == EXECUTING) {
                pumpOrFail();
            }
        }
    };

    /** Frees the native codec once its MediaCodec is unreachable or released. */
    private static final class NativeRef implements Runnable {
        final boolean encoder;
        volatile long handle;

        NativeRef(boolean encoder) {
            this.encoder = encoder;
        }

        @Override
        public void run() {
            long h = handle;
            handle = 0;
            if (h != 0) {
                if (encoder) {
                    NativeEncoder.nFree(h);
                } else {
                    NativeCodec.nFree(h);
                }
            }
        }
    }

    /** A fixed-capacity FIFO of ints. */
    private static final class IntRing {
        private final int[] mItems;
        private int mHead;
        private int mSize;

        IntRing(int capacity) {
            mItems = new int[capacity];
        }

        boolean isEmpty() {
            return mSize == 0;
        }

        void add(int v) {
            mItems[(mHead + mSize++) % mItems.length] = v;
        }

        int peek() {
            return mItems[mHead];
        }

        int poll() {
            int v = mItems[mHead];
            mHead = (mHead + 1) % mItems.length;
            mSize--;
            return v;
        }

        void clear() {
            mHead = 0;
            mSize = 0;
        }
    }

    private MediaCodec(MediaCodecInfo info) {
        mInfo = info;
        mMime = info.getSupportedTypes()[0];
        mVideo = mMime.startsWith("video/");
        mEncoder = info.isEncoder();
        mRef = new NativeRef(mEncoder);
        if (mVideo && !mEncoder) {
            NativeCodec.nVideoComing();
        }
        for (int i = 0; i < OUTPUTS; i++) {
            mOutInfo[i] = new BufferInfo();
        }
        NativeAudio.CLEANER.register(this, mRef);
    }

    public void configure(android.media.MediaFormat format, android.view.Surface surface, android.media.MediaCrypto crypto, int flags) {
        synchronized (mLock) {
            if (mState != UNINITIALIZED) {
                throw new IllegalStateException("configure in state " + mState);
            }
            if (((flags & CONFIGURE_FLAG_ENCODE) != 0) != mEncoder) {
                throw new IllegalArgumentException(mEncoder
                        ? "encoder configured without CONFIGURE_FLAG_ENCODE" : "not an encoder");
            }
            if (format == null) {
                throw new IllegalArgumentException("format must not be null");
            }
            if (mEncoder) {
                configureEncoder(format);
                mState = CONFIGURED;
                return;
            }
            boolean floatPcm = !mVideo && format.getInteger(MediaFormat.KEY_PCM_ENCODING,
                    AudioFormat.ENCODING_PCM_16BIT) == AudioFormat.ENCODING_PCM_FLOAT;
            java.util.List<byte[]> csd = new java.util.ArrayList<>();
            for (int i = 0; format.containsKey("csd-" + i); i++) {
                java.nio.ByteBuffer b = format.getByteBuffer("csd-" + i);
                if (b != null) {
                    byte[] bytes = new byte[b.remaining()];
                    b.duplicate().get(bytes);
                    csd.add(bytes);
                }
            }
            int rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0);
            int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 0);
            mWidth = format.getInteger(MediaFormat.KEY_WIDTH, 0);
            mHeight = format.getInteger(MediaFormat.KEY_HEIGHT, 0);
            // A hardware decoder decodes on the GPU only for a Surface that shows its frames
            // as they are (the native side decides and logs); else in software.
            long shown = mVideo && surface != null ? surface.retainNative() : 0;
            try {
                mRef.handle = NativeCodec.nCreate(mMime, mInfo.isHardwareAccelerated(), rate,
                        channels, floatPcm, csd.toArray(new byte[0][]), shown, mWidth, mHeight,
                        format.getInteger(MediaFormat.KEY_COLOR_STANDARD, 0),
                        format.getInteger(MediaFormat.KEY_COLOR_RANGE, 0));
            } finally {
                if (shown != 0) {
                    droiduin.display.Subsurface.release(shown);
                }
            }
            // As CCodec: the app's max-input-size, raised to what the decoder recommends (an
            // app's size comes from the file's largest sample, which some files understate:
            // WhatsApp's videos then never started, the larger frames not fitting).
            int size = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 0);
            if (mVideo) {
                // Codec2's software video decoders: a frame compresses at least 2:1.
                size = Math.max(size, Math.max(2 << 20, mWidth * mHeight * 3 / 4));
            } else if (size <= 0) {
                size = 256 * 1024;
            }
            mInputCount = INPUTS;
            mInputSize = size;
            mInputFormat = new MediaFormat(format);
            MediaFormat out = new MediaFormat();
            if (mVideo) {
                videoFormat(out, mWidth, mHeight);
                videoColor(out, null, false);
            } else {
                audioFormat(out, rate, channels, floatPcm);
            }
            mOutputFormat = out;
            mSurface = mVideo ? surface : null;
            mHoldFrames = mSurface != null;
            mState = CONFIGURED;
        }
    }
    public void configure(android.media.MediaFormat format, android.view.Surface surface, int flags, android.media.MediaDescrambler descrambler) {
        configure(format, surface, (MediaCrypto) null, flags);
    }

    /** Input buffer {@code i}, made on first use. */
    private java.nio.ByteBuffer input(int i) {
        java.nio.ByteBuffer b = mInputs[i];
        if (b == null) {
            b = NativeCodec.buffer(mInputSize);
            mInputs[i] = b;
        }
        return b;
    }

    /** Replaces output buffer {@code slot} by one of {@code capacity} bytes. */
    private java.nio.ByteBuffer allocateOutput(int slot, int capacity) {
        if (mOutputs[slot] != null) {
            NativeCodec.discard(mOutputs[slot]);
        }
        java.nio.ByteBuffer b = NativeCodec.buffer(capacity);
        mOutputs[slot] = b;
        mOutputViews[slot] = b.asReadOnlyBuffer().order(java.nio.ByteOrder.nativeOrder());
        mBuffersChanged = true;
        return b;
    }

    /** Opens the encoder for {@code format} (under the lock, in UNINITIALIZED). */
    private void configureEncoder(MediaFormat format) {
        int[] p = new int[NativeEncoder.PARAMS];
        float fps = 0;
        float keyInterval = 1;
        int size;
        if (mVideo) {
            mWidth = format.getInteger(MediaFormat.KEY_WIDTH, 0);
            mHeight = format.getInteger(MediaFormat.KEY_HEIGHT, 0);
            if (mWidth <= 0 || mHeight <= 0) {
                throw new IllegalArgumentException("width and height are required");
            }
            int color = format.getInteger(MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            mSurfaceInput = color == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface;
            mNv12 = color == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
                    || color == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420PackedSemiPlanar;
            p[NativeEncoder.P_WIDTH] = mWidth;
            p[NativeEncoder.P_HEIGHT] = mHeight;
            p[NativeEncoder.P_LAYOUT] = mSurfaceInput ? -1 : mNv12 ? 1 : 0;
            fps = number(format, MediaFormat.KEY_FRAME_RATE, 30);
            keyInterval = number(format, MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            p[NativeEncoder.P_QUALITY] = format.getInteger(MediaFormat.KEY_QUALITY, -1);
            p[NativeEncoder.P_LEVEL] = format.getInteger(MediaFormat.KEY_LEVEL, 0);
            int cw = (mWidth + 1) / 2;
            int ch = (mHeight + 1) / 2;
            size = mWidth * mHeight + 2 * cw * ch;
        } else {
            int rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0);
            int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 0);
            if (rate <= 0 || channels <= 0) {
                throw new IllegalArgumentException("sample-rate and channel-count are required");
            }
            p[NativeEncoder.P_RATE] = rate;
            p[NativeEncoder.P_CHANNELS] = channels;
            p[NativeEncoder.P_FLOAT] = format.getInteger(MediaFormat.KEY_PCM_ENCODING,
                    AudioFormat.ENCODING_PCM_16BIT) == AudioFormat.ENCODING_PCM_FLOAT ? 1 : 0;
            // The app's max-input-size, as Android's encoders size their input buffers: apps
            // that read a whole buffer from an AudioRecord at a time (Instagram) wait that long
            // per buffer.
            size = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 0);
            if (size <= 0) {
                size = 64 * 1024;
            }
        }
        p[NativeEncoder.P_BITRATE] = format.getInteger(MediaFormat.KEY_BIT_RATE, 0);
        p[NativeEncoder.P_MODE] = format.getInteger(MediaFormat.KEY_BITRATE_MODE, -1);
        p[NativeEncoder.P_PROFILE] = format.getInteger(MediaFormat.KEY_PROFILE,
                format.getInteger(MediaFormat.KEY_AAC_PROFILE, 0));
        p[NativeEncoder.P_PRIORITY] = format.getInteger(MediaFormat.KEY_PRIORITY, -1);
        p[NativeEncoder.P_LOW_LATENCY] = format.getInteger(MediaFormat.KEY_LOW_LATENCY, 0);
        mRef.handle = NativeEncoder.nCreate(mInfo.ffmpegName(), p, fps, keyInterval);
        mInputCount = mSurfaceInput ? 0 : INPUTS;
        mInputSize = size;
        mInputFormat = new MediaFormat(format);
        if (mVideo && !mSurfaceInput) {
            mInputFormat.setInteger(MediaFormat.KEY_STRIDE, mWidth);
            mInputFormat.setInteger(MediaFormat.KEY_SLICE_HEIGHT, mHeight);
        }
        MediaFormat out = new MediaFormat();
        out.setString(MediaFormat.KEY_MIME, mMime);
        for (String key : new String[] {MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT,
                MediaFormat.KEY_SAMPLE_RATE, MediaFormat.KEY_CHANNEL_COUNT,
                MediaFormat.KEY_BIT_RATE, MediaFormat.KEY_FRAME_RATE, MediaFormat.KEY_PROFILE,
                MediaFormat.KEY_LEVEL, MediaFormat.KEY_LANGUAGE}) {
            Object v = format.getMap().get(key);
            if (v != null) {
                out.getMap().put(key, v);
            }
        }
        mOutputFormat = out;
        mInputEos = false;
    }

    private static float number(MediaFormat f, String key, float fallback) {
        return f.containsKey(key) ? f.getNumber(key).floatValue() : fallback;
    }

    /** The encoder's output format once its csd is known. */
    private MediaFormat encoderFormat() {
        MediaFormat f = new MediaFormat(mOutputFormat);
        byte[][] csd = NativeEncoder.nCsd(mRef.handle);
        for (int i = 0; csd != null && i < csd.length; i++) {
            f.setByteBuffer("csd-" + i, java.nio.ByteBuffer.wrap(csd[i]));
        }
        return f;
    }

    private static void audioFormat(MediaFormat f, int rate, int channels, boolean floatPcm) {
        f.setString(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_AUDIO_RAW);
        f.setInteger(MediaFormat.KEY_SAMPLE_RATE, rate);
        f.setInteger(MediaFormat.KEY_CHANNEL_COUNT, channels);
        f.setInteger(MediaFormat.KEY_PCM_ENCODING,
                floatPcm ? AudioFormat.ENCODING_PCM_FLOAT : AudioFormat.ENCODING_PCM_16BIT);
    }

    private static void videoFormat(MediaFormat f, int width, int height) {
        f.setString(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_VIDEO_RAW);
        f.setInteger(MediaFormat.KEY_WIDTH, width);
        f.setInteger(MediaFormat.KEY_HEIGHT, height);
        f.setInteger(MediaFormat.KEY_STRIDE, width);
        f.setInteger(MediaFormat.KEY_SLICE_HEIGHT, height);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        f.setInteger("crop-left", 0);
        f.setInteger("crop-top", 0);
        f.setInteger("crop-right", width - 1);
        f.setInteger("crop-bottom", height - 1);
    }

    private static final String[] COLOR_KEYS = {
        MediaFormat.KEY_COLOR_STANDARD, MediaFormat.KEY_COLOR_RANGE,
        MediaFormat.KEY_COLOR_TRANSFER,
    };

    /**
     * Puts the decoded video's colour description into its output format {@code f}, as
     * Codec2 does: per key the stream's own value ({@code event[3..5]}, null before the first
     * frame), else the app's from configure, else on a Surface the defaults for the frame size
     * ({@code event[6..8]}); a key stays absent while unspecified. Frames render with the
     * resulting standard and range.
     */
    private void videoColor(MediaFormat f, long[] event, boolean surface) {
        int[] color = new int[COLOR_KEYS.length];
        for (int i = 0; i < color.length; i++) {
            int c = event != null ? (int) event[3 + i] : 0;
            if (c == 0) {
                c = mInputFormat.getInteger(COLOR_KEYS[i], 0);
            }
            if (c == 0 && surface) {
                c = (int) event[6 + i];
            }
            if (c != 0) {
                f.setInteger(COLOR_KEYS[i], c);
            }
            color[i] = c;
        }
        mColorStandard = color[0];
        mColorRange = color[1];
    }

    public static android.media.MediaCodec createByCodecName(String name) throws java.io.IOException {
        MediaCodecInfo info = MediaCodecList.byName(name);
        if (info == null) {
            throw new IllegalArgumentException("Unknown codec " + name);
        }
        return new MediaCodec(info);
    }
    public static android.media.MediaCodec createDecoderByType(String type) throws java.io.IOException {
        MediaCodecInfo info = MediaCodecList.forType(type);
        if (info == null) {
            throw new IllegalArgumentException("No decoder for " + type);
        }
        return new MediaCodec(info);
    }
    public static android.media.MediaCodec createEncoderByType(String type) throws java.io.IOException {
        if (type == null) {
            throw new NullPointerException("type must not be null");
        }
        MediaCodecInfo info = MediaCodecList.encoderForType(type);
        if (info == null) {
            throw new IllegalArgumentException("Failed to initialize " + type
                    + ", error 0xffffffe2 (NAME_NOT_FOUND)");
        }
        return new MediaCodec(info);
    }
    public android.view.Surface createInputSurface() {
        synchronized (mLock) {
            if (mState != CONFIGURED || !mSurfaceInput) {
                throw new IllegalStateException(
                        "createInputSurface needs a configured COLOR_FormatSurface encoder");
            }
            android.graphics.SurfaceTexture st = new android.graphics.SurfaceTexture(false);
            attachInput(st, false);
            return new android.view.Surface(st);
        }
    }
    public static android.view.Surface createPersistentInputSurface() {
        android.view.Surface s = new android.view.Surface(
                new android.graphics.SurfaceTexture(false));
        sPersistent.put(s, Boolean.TRUE);
        return s;
    }

    /** Frames produced into {@code st} go to this encoder from now on. */
    private void attachInput(android.graphics.SurfaceTexture st, boolean persistent) {
        mInputTexture = st;
        mPersistentInput = persistent;
        st.setDefaultBufferSize(mWidth, mHeight);
        st.setFrameSink(this::onInputFrame);
    }

    /** Stops taking input Surface frames; frees a non-persistent input's SurfaceTexture. */
    private void detachInput() {
        android.graphics.SurfaceTexture st = mInputTexture;
        mInputTexture = null;
        if (st != null) {
            st.setFrameSink(null);
            if (!mPersistentInput) {
                st.release();
            }
        }
    }

    /** A frame reached the input Surface (on the producing thread), at {@code timestampNs}. */
    private void onInputFrame(long timestampNs) {
        synchronized (mLock) {
            android.graphics.SurfaceTexture st = mInputTexture;
            if (mState != EXECUTING || mInputEos || st == null) {
                return;
            }
            try {
                NativeEncoder.nQueueSurface(mRef.handle, st.nativeHandle(), timestampNs / 1000);
                kick();
            } catch (CodecException e) {
                fail(e);
            }
        }
    }

    /** An encoder error outside the app's calls: the codec stops; async apps get onError. */
    private void fail(CodecException e) {
        mState = ERROR;
        if (mCallback != null) {
            post(MSG_ERROR, 0, e);
        } else {
            android.util.Log.e("MediaCodec", "encoder error", e);
        }
        mLock.notifyAll();
    }

    private void checkSync() {
        if (mState != EXECUTING) {
            throw new IllegalStateException("not executing");
        }
        if (mCallback != null) {
            throw new IllegalStateException("codec is in asynchronous mode");
        }
    }

    private long deadline(long timeoutUs) {
        return timeoutUs < 0 ? Long.MAX_VALUE : System.nanoTime() + timeoutUs * 1000;
    }

    /** Waits on the lock until {@code deadline}; false once it passed. */
    private boolean await(long deadline) {
        long left = deadline - System.nanoTime();
        if (left <= 0) {
            return false;
        }
        try {
            mLock.wait(Math.max(1, Math.min(left / 1_000_000, 10)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return true;
    }

    public int dequeueInputBuffer(long timeoutUs) {
        synchronized (mLock) {
            checkSync();
            if (mSurfaceInput) {
                throw new IllegalStateException("the encoder takes input from a Surface");
            }
            long deadline = deadline(timeoutUs);
            while (true) {
                if (!mFreeInputs.isEmpty()) {
                    int i = mFreeInputs.poll();
                    mInputOwned[i] = true;
                    return i;
                }
                pump();
                if (mFreeInputs.isEmpty() && !await(deadline)) {
                    return INFO_TRY_AGAIN_LATER;
                }
            }
        }
    }

    public int dequeueOutputBuffer(android.media.MediaCodec.BufferInfo info, long timeoutUs) {
        synchronized (mLock) {
            checkSync();
            long deadline = deadline(timeoutUs);
            while (true) {
                pump();
                if (mBuffersChanged && mLegacyOutputs) {
                    mBuffersChanged = false;
                    return INFO_OUTPUT_BUFFERS_CHANGED;
                }
                if (!mReady.isEmpty()) {
                    int i = mReady.poll();
                    if (i == FORMAT_MARK) {
                        mOutputFormat = mPendingFormats.poll();
                        return INFO_OUTPUT_FORMAT_CHANGED;
                    }
                    BufferInfo b = mOutInfo[i];
                    info.set(b.offset, b.size, b.presentationTimeUs, b.flags);
                    return i;
                }
                if (!await(deadline)) {
                    return INFO_TRY_AGAIN_LATER;
                }
            }
        }
    }

    /** Feeds queued input and collects decoded frames while output buffers are free. */
    private void pump() {
        long codec = mRef.handle;
        if (codec == 0 || (mState != EXECUTING)) {
            return;
        }
        while (true) {
            while (!mPendingInputs.isEmpty()) {
                int i = mPendingInputs.peek();
                // An empty input (end of stream) may come without the app taking the buffer.
                java.nio.ByteBuffer in = mInSize[i] > 0 ? input(i) : null;
                boolean taken = mEncoder
                        ? NativeEncoder.nQueue(codec, in, mInOffset[i], mInSize[i],
                                mInPts[i], mInFlags[i])
                        : NativeCodec.nQueue(codec, in, mInOffset[i], mInSize[i],
                                mInPts[i], mInFlags[i]);
                if (!taken) {
                    break;
                }
                mPendingInputs.poll();
                inputFree(i);
            }
            if (mEosOut) {
                return;
            }
            int slot = freeOutput();
            int r = mEncoder ? NativeEncoder.nReceive(codec, mEvent)
                    : NativeCodec.nReceive(codec, mEvent);
            if (r == NativeCodec.AGAIN) {
                if (mPendingInputs.isEmpty()) {
                    return;
                }
                continue;
            }
            if (r == NativeCodec.FORMAT) {
                MediaFormat f = new MediaFormat();
                if (mEncoder) {
                    f = encoderFormat();
                } else if (mEvent[2] != 0) {
                    mWidth = (int) mEvent[0];
                    mHeight = (int) mEvent[1];
                    videoFormat(f, mWidth, mHeight);
                    videoColor(f, mEvent, mSurface != null);
                } else {
                    audioFormat(f, (int) mEvent[0], (int) mEvent[1],
                            mOutputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                    == AudioFormat.ENCODING_PCM_FLOAT);
                }
                formatChanged(f);
                continue;
            }
            if (slot < 0) {
                return;
            }
            if (mReannounce && r != NativeCodec.END) {
                formatChanged(mDecodedFormat);
            }
            BufferInfo b = mOutInfo[slot];
            if (r == NativeCodec.END) {
                if (mOutputs[slot] == null) {
                    allocateOutput(slot, 4096);
                }
                b.set(0, 0, 0, BUFFER_FLAG_END_OF_STREAM);
                mEosOut = true;
            } else {
                int size = (int) mEvent[1];
                if (mHoldFrames && NativeCodec.nHold(codec, slot)) {
                    mHeld[slot] = true;
                    mCopied[slot] = false;
                    b.set(0, size, mEvent[0], 0);
                    if (mLegacyOutputs) {
                        // The app indexes getOutputBuffers(): the frame must be there.
                        heldOutput(slot);
                    }
                } else {
                    java.nio.ByteBuffer buf = output(slot, size);
                    if (mEncoder) {
                        b.set(0, NativeEncoder.nCopy(codec, buf), mEvent[0], (int) mEvent[2]);
                    } else {
                        b.set(0, NativeCodec.nCopy(codec, buf), mEvent[0], 0);
                    }
                }
            }
            mOutputBusy[slot] = true;
            outputReady(slot);
            if (mEosOut) {
                return;
            }
        }
    }

    /** pump() in async mode: a decoder error ends the codec and reaches onError. */
    private void pumpOrFail() {
        try {
            pump();
        } catch (CodecException e) {
            mState = ERROR;
            post(MSG_ERROR, 0, e);
        }
    }

    /** Output buffer {@code slot} with room for {@code size} bytes. */
    private java.nio.ByteBuffer output(int slot, int size) {
        java.nio.ByteBuffer buf = mOutputs[slot];
        if (buf == null || buf.capacity() < size) {
            // A decoded picture's size is fixed until the format changes; PCM and packets
            // vary, so their buffers get room to spare.
            buf = allocateOutput(slot, mVideo && !mEncoder ? size
                    : Integer.highestOneBit(Math.max(size, 4096) - 1) << 1);
        }
        return buf;
    }

    /** Writes the frame held for {@code slot} into its ByteBuffer, once (the app reads it). */
    private void heldOutput(int slot) {
        long codec = mRef.handle;
        if (!mHeld[slot] || mCopied[slot] || codec == 0) {
            return;
        }
        NativeCodec.nCopySlot(codec, slot, output(slot, mOutInfo[slot].size));
        mCopied[slot] = true;
    }

    private int freeOutput() {
        for (int i = 0; i < OUTPUTS; i++) {
            if (!mOutputBusy[i]) {
                return i;
            }
        }
        return -1;
    }

    private void inputFree(int i) {
        if (mCallback != null) {
            mInputOwned[i] = true;
            post(MSG_INPUT, i, null);
        } else {
            mFreeInputs.add(i);
        }
    }

    private void formatChanged(MediaFormat f) {
        mDecodedFormat = f;
        mReannounce = false;
        if (mCallback != null) {
            post(MSG_FORMAT, 0, f);
        } else {
            mReady.add(FORMAT_MARK);
            mPendingFormats.add(f);
        }
    }

    private void outputReady(int slot) {
        if (mCallback != null) {
            // The callback gets its own BufferInfo, as on Android: the slot's is rewritten once
            // the app releases the buffer, maybe before the app is done reading it.
            BufferInfo b = mOutInfo[slot];
            BufferInfo info = new BufferInfo();
            info.set(b.offset, b.size, b.presentationTimeUs, b.flags);
            post(MSG_OUTPUT, slot, info);
        } else {
            mReady.add(slot);
        }
        mLock.notifyAll();
    }

    private void post(int what, int arg, Object obj) {
        android.os.Handler h = mCallbackHandler;
        h.sendMessage(h.obtainMessage(what, arg, mGeneration, obj));
    }

    /** Delivers async events on the callback's thread. */
    private final class EventHandler extends android.os.Handler {
        EventHandler(android.os.Looper looper) {
            super(looper);
        }

        @Override
        public void handleMessage(android.os.Message msg) {
            MediaCodec.Callback cb;
            synchronized (mLock) {
                cb = mCallback;
                if (cb == null || msg.arg2 != mGeneration
                        || (mState != EXECUTING && msg.what != MSG_ERROR)) {
                    return;
                }
                if (msg.what == MSG_FORMAT) {
                    mOutputFormat = (MediaFormat) msg.obj;
                }
            }
            switch (msg.what) {
                case MSG_INPUT:
                    cb.onInputBufferAvailable(MediaCodec.this, msg.arg1);
                    break;
                case MSG_OUTPUT:
                    cb.onOutputBufferAvailable(MediaCodec.this, msg.arg1, (BufferInfo) msg.obj);
                    break;
                case MSG_FORMAT:
                    cb.onOutputFormatChanged(MediaCodec.this, (MediaFormat) msg.obj);
                    break;
                case MSG_ERROR:
                    cb.onError(MediaCodec.this, (CodecException) msg.obj);
                    break;
                default:
                    break;
            }
        }
    }

    /** Runs pump() soon: now in sync mode, on the codec thread in async mode. */
    private void kick() {
        if (mCallback == null) {
            pump();
            mLock.notifyAll();
        } else if (!mPumpScheduled && mCodecHandler != null) {
            mPumpScheduled = true;
            mCodecHandler.post(mPump);
        }
    }

    @Override
    protected void finalize() {
    }

    public void detachOutputSurface() {
        synchronized (mLock) {
            mSurface = null;
        }
    }

    /** Drops queued input and output; in async mode the codec waits for start(). */
    public void flush() {
        synchronized (mLock) {
            if (mState != EXECUTING && mState != FLUSHED) {
                throw new IllegalStateException("flush in state " + mState);
            }
            if (mEncoder) {
                NativeEncoder.nFlush(mRef.handle);
            } else {
                NativeCodec.nFlush(mRef.handle);
            }
            resetBuffers();
            mState = mCallback != null ? FLUSHED : EXECUTING;
            mLock.notifyAll();
        }
    }

    private void resetBuffers() {
        mGeneration++;
        // mOutputFormat is the last format delivered to the app (same object).
        mReannounce = mDecodedFormat != null && mDecodedFormat != mOutputFormat;
        mPendingInputs.clear();
        mFreeInputs.clear();
        mReady.clear();
        mPendingFormats.clear();
        java.util.Arrays.fill(mOutputBusy, false);
        // The decoder dropped its held frames (nFlush, or it is being freed).
        java.util.Arrays.fill(mHeld, false);
        java.util.Arrays.fill(mInputOwned, false);
        mEosOut = false;
        if (mCallback == null) {
            for (int i = 0; i < mInputCount; i++) {
                mFreeInputs.add(i);
            }
        }
    }

    public String getCanonicalName() {
        return mInfo.getCanonicalName();
    }
    public android.media.MediaCodecInfo getCodecInfo() {
        return mInfo;
    }
    public java.nio.ByteBuffer getInputBuffer(int index) {
        synchronized (mLock) {
            if (index < 0 || index >= mInputCount || !mInputOwned[index]) {
                return null;
            }
            java.nio.ByteBuffer b = input(index);
            b.clear();
            return b;
        }
    }
    @Deprecated public java.nio.ByteBuffer[] getInputBuffers() {
        synchronized (mLock) {
            checkSync();
            for (int i = 0; i < mInputCount; i++) {
                input(i);
            }
            return java.util.Arrays.copyOf(mInputs, mInputCount);
        }
    }
    public android.media.MediaFormat getInputFormat() {
        synchronized (mLock) {
            if (mInputFormat == null) {
                throw new IllegalStateException("not configured");
            }
            return new MediaFormat(mInputFormat);
        }
    }
    public android.media.Image getInputImage(int index) {
        synchronized (mLock) {
            if (!mEncoder || !mVideo) {
                return null;
            }
            java.nio.ByteBuffer buf = getInputBuffer(index);
            if (buf == null) {
                return null;
            }
            return new CodecImage(buf, mWidth, mHeight, 0, mNv12);
        }
    }
    public String getName() {
        return mInfo.getName();
    }
    public java.nio.ByteBuffer getOutputBuffer(int index) {
        synchronized (mLock) {
            if (index < 0 || index >= OUTPUTS || !mOutputBusy[index]) {
                return null;
            }
            heldOutput(index);
            if (mOutputs[index] == null) {
                return null;
            }
            BufferInfo b = mOutInfo[index];
            java.nio.ByteBuffer buf = mOutputViews[index];
            buf.clear();
            buf.position(b.offset).limit(b.offset + b.size);
            return buf;
        }
    }
    @Deprecated public java.nio.ByteBuffer[] getOutputBuffers() {
        synchronized (mLock) {
            checkSync();
            mLegacyOutputs = true;
            for (int i = 0; i < OUTPUTS; i++) {
                if (mOutputBusy[i]) {
                    heldOutput(i);
                }
            }
            mBuffersChanged = false;
            return mOutputViews.clone();
        }
    }
    public android.media.MediaFormat getOutputFormat() {
        synchronized (mLock) {
            if (mOutputFormat == null) {
                throw new IllegalStateException("not configured");
            }
            return new MediaFormat(mOutputFormat);
        }
    }
    public android.media.MediaFormat getOutputFormat(int index) {
        return getOutputFormat();
    }
    public android.media.Image getOutputImage(int index) {
        synchronized (mLock) {
            java.nio.ByteBuffer buf = getOutputBuffer(index);
            if (!mVideo || buf == null || mOutInfo[index].size == 0) {
                return null;
            }
            return new CodecImage(buf, mWidth, mHeight, mOutInfo[index].presentationTimeUs * 1000,
                    false);
        }
    }

    /**
     * A 4:2:0 frame in a codec buffer as an Image: a decoded I420 frame (output), or an
     * encoder's input frame, I420 or NV12 (semi-planar) as configured.
     */
    private static final class CodecImage extends Image {
        private final java.nio.ByteBuffer mData;
        private final int mW;
        private final int mH;
        private final long mTimestamp;
        private final boolean mNv12;
        private Plane[] mPlanes;

        CodecImage(java.nio.ByteBuffer data, int w, int h, long timestampNs, boolean nv12) {
            mData = data.duplicate();
            mW = w;
            mH = h;
            mTimestamp = timestampNs;
            mNv12 = nv12;
            setCropRect(new android.graphics.Rect(0, 0, w, h));
        }

        @Override
        public void close() {
            mPlanes = null;
        }

        @Override
        public int getFormat() {
            return android.graphics.ImageFormat.YUV_420_888;
        }

        @Override
        public int getHeight() {
            return mH;
        }

        @Override
        public int getWidth() {
            return mW;
        }

        @Override
        public long getTimestamp() {
            return mTimestamp;
        }

        @Override
        public Plane[] getPlanes() {
            if (mPlanes == null) {
                int cw = (mW + 1) / 2;
                int ch = (mH + 1) / 2;
                int base = mData.position();
                int uv = base + mW * mH;
                mPlanes = mNv12 ? new Plane[] {
                    new CodecPlane(slice(base, mW * mH), mW, 1),
                    new CodecPlane(slice(uv, 2 * cw * ch - 1), 2 * cw, 2),
                    new CodecPlane(slice(uv + 1, 2 * cw * ch - 1), 2 * cw, 2),
                } : new Plane[] {
                    new CodecPlane(slice(base, mW * mH), mW, 1),
                    new CodecPlane(slice(uv, cw * ch), cw, 1),
                    new CodecPlane(slice(uv + cw * ch, cw * ch), cw, 1),
                };
            }
            return mPlanes;
        }

        private java.nio.ByteBuffer slice(int at, int len) {
            java.nio.ByteBuffer b = mData.duplicate();
            b.clear();
            b.position(at).limit(at + len);
            return b.slice();
        }
    }

    private static final class CodecPlane extends Image.Plane {
        private final java.nio.ByteBuffer mBuffer;
        private final int mRowStride;
        private final int mPixelStride;

        CodecPlane(java.nio.ByteBuffer buffer, int rowStride, int pixelStride) {
            mBuffer = buffer;
            mRowStride = rowStride;
            mPixelStride = pixelStride;
        }

        @Override
        public java.nio.ByteBuffer getBuffer() {
            return mBuffer;
        }

        @Override
        public int getPixelStride() {
            return mPixelStride;
        }

        @Override
        public int getRowStride() {
            return mRowStride;
        }
    }

    public void queueInputBuffer(int index, int offset, int size, long presentationTimeUs, int flags) throws android.media.MediaCodec.CryptoException {
        synchronized (mLock) {
            if (mState != EXECUTING) {
                throw new IllegalStateException("not executing");
            }
            if (index < 0 || index >= mInputCount || !mInputOwned[index]) {
                throw new IllegalStateException("input buffer " + index + " is not dequeued");
            }
            if (offset < 0 || size < 0 || offset > mInputSize - size) {
                throw new IllegalArgumentException("bad offset/size " + offset + "/" + size);
            }
            mInputOwned[index] = false;
            mInOffset[index] = offset;
            mInSize[index] = size;
            mInPts[index] = presentationTimeUs;
            mInFlags[index] = flags;
            mPendingInputs.add(index);
            kick();
        }
    }
    public void queueSecureInputBuffer(int index, int offset, android.media.MediaCodec.CryptoInfo info, long presentationTimeUs, int flags) throws android.media.MediaCodec.CryptoException {
        throw new CryptoException(CryptoException.ERROR_UNSUPPORTED_OPERATION,
                "Droiduin has no DRM");
    }
    public void release() {
        synchronized (mLock) {
            if (mState == RELEASED) {
                return;
            }
            teardown();
            mState = RELEASED;
        }
    }

    /** Frees the decoder, buffers and codec thread (stop, reset, release). */
    private void teardown() {
        if (mThread != null) {
            mThread.quit();
            mThread = null;
            mCodecHandler = null;
        }
        mPumpScheduled = false;
        detachInput();
        resetBuffers();
        mRef.run();
        for (int i = 0; i < INPUTS; i++) {
            if (mInputs[i] != null) {
                NativeCodec.discard(mInputs[i]);
                mInputs[i] = null;
            }
        }
        mInputCount = 0;
        for (int i = 0; i < OUTPUTS; i++) {
            if (mOutputs[i] != null) {
                NativeCodec.discard(mOutputs[i]);
                mOutputs[i] = null;
                mOutputViews[i] = null;
            }
        }
        mBuffersChanged = false;
        mOutputFormat = null;
        mDecodedFormat = null;
        mReannounce = false;
        mInputFormat = null;
        mLock.notifyAll();
    }

    public void releaseOutputBuffer(int index, boolean render) {
        synchronized (mLock) {
            if (mState != EXECUTING && mState != FLUSHED) {
                throw new IllegalStateException("not executing");
            }
            if (index < 0 || index >= OUTPUTS || !mOutputBusy[index]) {
                throw new IllegalStateException("output buffer " + index + " is not dequeued");
            }
            boolean show = render && mSurface != null && mOutInfo[index].size > 0;
            if (mHeld[index]) {
                mHeld[index] = false;
                if (show) {
                    renderHeld(index);
                } else {
                    NativeCodec.nReleaseSlot(mRef.handle, index);
                }
            } else if (show) {
                render(mOutputs[index]);
            }
            mOutputBusy[index] = false;
            kick();
        }
    }
    public void releaseOutputBuffer(int index, long renderTimestampNs) {
        releaseOutputBuffer(index, true);
    }

    /**
     * Draws an I420 frame into the Surface's native surface in one native pass (YUV to BGRA
     * straight into its buffer), at the video's size, as Android's codecs size their buffers:
     * a SurfaceTexture's consumer scales it, and a SurfaceView's the compositor (stretched in
     * that pass instead where the compositor can't scale buffers, or headless).
     */
    private void render(java.nio.ByteBuffer frame) {
        int w = mWidth;
        int h = mHeight;
        long handle = w > 0 && h > 0 ? mSurface.retainNative() : 0;
        if (handle == 0) {
            return;
        }
        try {
            if (NativeCodec.nRender(frame, w, h, handle, mColorStandard, mColorRange)) {
                android.graphics.SurfaceTexture.onNativeFrame(handle);
            }
        } finally {
            droiduin.display.Subsurface.release(handle);
        }
    }

    /**
     * Shows the frame held for output {@code slot} on the Surface and lets go of it: a GPU
     * frame goes to the compositor as it is where the Surface is a compositor's that takes
     * it, else it is converted as {@link #render} does.
     */
    private void renderHeld(int slot) {
        long handle = mSurface.retainNative();
        if (handle == 0) {
            NativeCodec.nReleaseSlot(mRef.handle, slot);
            return;
        }
        try {
            if (NativeCodec.nRenderSlot(mRef.handle, slot, handle, mColorStandard,
                    mColorRange)) {
                android.graphics.SurfaceTexture.onNativeFrame(handle);
            }
        } finally {
            droiduin.display.Subsurface.release(handle);
        }
    }

    public void reset() {
        synchronized (mLock) {
            if (mState == RELEASED) {
                throw new IllegalStateException("released");
            }
            teardown();
            mState = UNINITIALIZED;
        }
    }
    public void setAudioPresentation(android.media.AudioPresentation presentation) {
    }
    public void setCallback(android.media.MediaCodec.Callback cb, android.os.Handler handler) {
        synchronized (mLock) {
            if (mState != UNINITIALIZED && mState != CONFIGURED) {
                throw new IllegalStateException("setCallback after start");
            }
            mCallback = cb;
            if (cb == null) {
                mCallbackHandler = null;
                return;
            }
            android.os.Looper looper = handler != null ? handler.getLooper()
                    : android.os.Looper.myLooper() != null ? android.os.Looper.myLooper()
                    : android.os.Looper.getMainLooper();
            mCallbackHandler = new EventHandler(looper);
        }
    }
    public void setCallback(android.media.MediaCodec.Callback cb) {
        setCallback(cb, null);
    }
    public void setInputSurface(android.view.Surface surface) {
        synchronized (mLock) {
            if (surface == null || !sPersistent.containsKey(surface)) {
                throw new IllegalArgumentException("not a PersistentSurface");
            }
            if (mState != CONFIGURED || !mSurfaceInput) {
                throw new IllegalStateException(
                        "setInputSurface needs a configured COLOR_FormatSurface encoder");
            }
            attachInput(surface.texture(), true);
        }
    }
    public void setOnFirstTunnelFrameReadyListener(android.os.Handler handler, android.media.MediaCodec.OnFirstTunnelFrameReadyListener listener) {
    }
    public void setOnFrameRenderedListener(android.media.MediaCodec.OnFrameRenderedListener listener, android.os.Handler handler) {
    }
    public void setOutputSurface(android.view.Surface surface) {
        synchronized (mLock) {
            if (!mVideo) {
                throw new IllegalStateException("not a video decoder");
            }
            mSurface = surface;
        }
    }
    public void setParameters(android.os.Bundle params) {
        if (params == null) {
            return;
        }
        synchronized (mLock) {
            long codec = mRef.handle;
            if (!mEncoder || codec == 0) {
                return;
            }
            if (params.containsKey(PARAMETER_KEY_REQUEST_SYNC_FRAME)) {
                NativeEncoder.nRequestKeyFrame(codec);
            }
            if (params.containsKey(PARAMETER_KEY_VIDEO_BITRATE)) {
                NativeEncoder.nSetBitrate(codec, params.getInt(PARAMETER_KEY_VIDEO_BITRATE));
            }
        }
    }
    public void setVideoScalingMode(int mode) {
    }
    public void signalEndOfInputStream() {
        synchronized (mLock) {
            if (!mSurfaceInput || mState != EXECUTING) {
                throw new IllegalStateException("signalEndOfInputStream needs an executing "
                        + "Surface encoder");
            }
            mInputEos = true;
            NativeEncoder.nEndOfStream(mRef.handle);
            kick();
        }
    }
    public void start() {
        synchronized (mLock) {
            if (mState == FLUSHED) {
                mState = EXECUTING;
                for (int i = 0; i < mInputCount; i++) {
                    inputFree(i);
                }
                return;
            }
            if (mState != CONFIGURED) {
                throw new IllegalStateException("start in state " + mState);
            }
            mState = EXECUTING;
            resetBuffers();
            if (mCallback != null) {
                mThread = new android.os.HandlerThread("MediaCodec");
                mThread.start();
                mCodecHandler = new android.os.Handler(mThread.getLooper());
                for (int i = 0; i < mInputCount; i++) {
                    inputFree(i);
                }
            }
        }
    }
    public void stop() {
        synchronized (mLock) {
            if (mState == RELEASED) {
                throw new IllegalStateException("stop in state " + mState);
            }
            if (mState == UNINITIALIZED) {
                // Already stopped (created or reset): AOSP's native codec is in its
                // "initialized" state, the target of stop, and returns OK.
                return;
            }
            teardown();
            mState = UNINITIALIZED;
        }
    }
    public android.os.PersistableBundle getMetrics() {
        return new android.os.PersistableBundle();
    }
    public android.media.MediaCodec.OutputFrame getOutputFrame(int p0) {
        throw new droiduin.NotImplemented("android.media.MediaCodec#getOutputFrame(int)");
    }
    public android.media.MediaCodec.ParameterDescriptor getParameterDescriptor(String p0) {
        java.util.Objects.requireNonNull(p0);
        return null; // No vendor parameters (getSupportedVendorParameters).
    }
    public android.media.MediaCodec.QueueRequest getQueueRequest(int p0) {
        throw new droiduin.NotImplemented("android.media.MediaCodec#getQueueRequest(int)");
    }
    public java.util.List<java.lang.String> getSupportedVendorParameters() {
        // The FFmpeg decoders expose no vendor parameters.
        return new java.util.ArrayList<>();
    }
    public static android.media.Image mapHardwareBuffer(android.hardware.HardwareBuffer p0) {
        throw new droiduin.NotImplemented("android.media.MediaCodec#mapHardwareBuffer(android.hardware.HardwareBuffer)");
    }
    public void queueInputBuffers(int p0, java.util.ArrayDeque<android.media.MediaCodec.BufferInfo> p1) {
        throw new droiduin.NotImplemented("android.media.MediaCodec#queueInputBuffers(int,java.util.ArrayDeque)");
    }
    public void queueSecureInputBuffers(int p0, java.util.ArrayDeque<android.media.MediaCodec.BufferInfo> p1, java.util.ArrayDeque<android.media.MediaCodec.CryptoInfo> p2) {
        throw new droiduin.NotImplemented("android.media.MediaCodec#queueSecureInputBuffers(int,java.util.ArrayDeque,java.util.ArrayDeque)");
    }
    public void subscribeToVendorParameters(java.util.List<java.lang.String> p0) {
        java.util.Objects.requireNonNull(p0);
        // No vendor parameters: unknown names are ignored, as Codec2 does.
    }
    public void unsubscribeFromVendorParameters(java.util.List<java.lang.String> p0) {
        java.util.Objects.requireNonNull(p0);
    }
    public static final class BufferInfo {
        public int flags;
        public int offset;
        public long presentationTimeUs;
        public int size;
        public BufferInfo() {
        }
        public void set(int newOffset, int newSize, long newTimeUs, int newFlags) {
            offset = newOffset;
            size = newSize;
            presentationTimeUs = newTimeUs;
            flags = newFlags;
        }
    }
    public abstract static class Callback {
        public Callback() {
        }
        public void onCryptoError(android.media.MediaCodec codec, android.media.MediaCodec.CryptoException e) {
        }
        public abstract void onError(android.media.MediaCodec codec, android.media.MediaCodec.CodecException e);
        public abstract void onInputBufferAvailable(android.media.MediaCodec codec, int index);
        public void onMetricsFlushed(android.media.MediaCodec codec, android.os.PersistableBundle metrics) {
        }
        public abstract void onOutputBufferAvailable(android.media.MediaCodec codec, int index, android.media.MediaCodec.BufferInfo info);
        public void onOutputBuffersAvailable(android.media.MediaCodec codec, int index, java.util.ArrayDeque<android.media.MediaCodec.BufferInfo> infos) {
        }
        public abstract void onOutputFormatChanged(android.media.MediaCodec codec, android.media.MediaFormat format);
    }
    public static final class CodecException extends java.lang.IllegalStateException {
        public static final int ERROR_INSUFFICIENT_RESOURCE = 1100;
        public static final int ERROR_RECLAIMED = 1101;
        CodecException() {
            this("codec error");
        }
        /** A decoder error (thrown by natives/codec.rs). */
        CodecException(String message) {
            super(message);
        }
        public String getDiagnosticInfo() {
            return "android.media.MediaCodec.error_neg_1";
        }
        public int getErrorCode() {
            return 0;
        }
        public boolean isRecoverable() {
            return false;
        }
        public boolean isTransient() {
            return false;
        }
    }
    public static final class CryptoException extends java.lang.RuntimeException implements android.media.MediaDrmThrowable {
        @Deprecated public static final int ERROR_FRAME_TOO_LARGE = 8;
        @Deprecated public static final int ERROR_INSUFFICIENT_OUTPUT_PROTECTION = 4;
        @Deprecated public static final int ERROR_INSUFFICIENT_SECURITY = 7;
        @Deprecated public static final int ERROR_KEY_EXPIRED = 2;
        @Deprecated public static final int ERROR_LOST_STATE = 9;
        @Deprecated public static final int ERROR_NO_KEY = 1;
        @Deprecated public static final int ERROR_RESOURCE_BUSY = 3;
        @Deprecated public static final int ERROR_SESSION_NOT_OPENED = 5;
        @Deprecated public static final int ERROR_UNSUPPORTED_OPERATION = 6;
        private final int mErrorCode;
        public CryptoException(int errorCode, String detailMessage) {
            super(detailMessage);
            mErrorCode = errorCode;
        }
        public android.media.MediaCodec.CryptoInfo getCryptoInfo() {
            return null;
        }
        public int getErrorCode() {
            return mErrorCode;
        }
        public int getErrorContext() {
            return 0;
        }
        public int getOemError() {
            return 0;
        }
        public int getVendorError() {
            return 0;
        }
    }
    /** Inert: there is no DRM, so queueSecureInputBuffer always throws. */
    public static final class CryptoInfo {
        public byte[] iv;
        public byte[] key;
        public int mode;
        public int[] numBytesOfClearData;
        public int[] numBytesOfEncryptedData;
        public int numSubSamples;
        private Pattern mPattern = new Pattern(0, 0);
        public CryptoInfo() {
        }
        public android.media.MediaCodec.CryptoInfo.Pattern getPattern() {
            return new Pattern(mPattern.getEncryptBlocks(), mPattern.getSkipBlocks());
        }
        public void set(int newNumSubSamples, int[] newNumBytesOfClearData, int[] newNumBytesOfEncryptedData, byte[] newKey, byte[] newIV, int newMode) {
            numSubSamples = newNumSubSamples;
            numBytesOfClearData = newNumBytesOfClearData;
            numBytesOfEncryptedData = newNumBytesOfEncryptedData;
            key = newKey;
            iv = newIV;
            mode = newMode;
        }
        public void setPattern(android.media.MediaCodec.CryptoInfo.Pattern newPattern) {
            mPattern = newPattern != null ? newPattern : new Pattern(0, 0);
        }
        public static final class Pattern {
            private int mEncrypt;
            private int mSkip;
            public Pattern(int blocksToEncrypt, int blocksToSkip) {
                set(blocksToEncrypt, blocksToSkip);
            }
            public int getEncryptBlocks() {
                return mEncrypt;
            }
            public int getSkipBlocks() {
                return mSkip;
            }
            public void set(int blocksToEncrypt, int blocksToSkip) {
                mEncrypt = blocksToEncrypt;
                mSkip = blocksToSkip;
            }
        }
    }
    public class IncompatibleWithBlockModelException extends java.lang.RuntimeException {
        IncompatibleWithBlockModelException() {
        }
    }
    public class InvalidBufferFlagsException extends java.lang.RuntimeException {
        InvalidBufferFlagsException() {
        }
    }
    public static final class LinearBlock {
        LinearBlock() {
        }
        protected void finalize() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.LinearBlock#finalize()");
        }
        public static boolean isCodecCopyFreeCompatible(String[] p0) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.LinearBlock#isCodecCopyFreeCompatible(java.lang.String[])");
        }
        public boolean isMappable() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.LinearBlock#isMappable()");
        }
        public java.nio.ByteBuffer map() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.LinearBlock#map()");
        }
        public static android.media.MediaCodec.LinearBlock obtain(int p0, String[] p1) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.LinearBlock#obtain(int,java.lang.String[])");
        }
        public void recycle() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.LinearBlock#recycle()");
        }
    }
    public static final class MetricsConstants {
        public static final String CODEC = "android.media.mediacodec.codec";
        public static final String ENCODER = "android.media.mediacodec.encoder";
        public static final String HEIGHT = "android.media.mediacodec.height";
        public static final String MIME_TYPE = "android.media.mediacodec.mime";
        public static final String MODE = "android.media.mediacodec.mode";
        public static final String MODE_AUDIO = "audio";
        public static final String MODE_VIDEO = "video";
        public static final String ROTATION = "android.media.mediacodec.rotation";
        public static final String SECURE = "android.media.mediacodec.secure";
        public static final String WIDTH = "android.media.mediacodec.width";
        MetricsConstants() {
        }
    }
    public static interface OnFirstTunnelFrameReadyListener {
        public void onFirstTunnelFrameReady(android.media.MediaCodec p0);
    }
    public static interface OnFrameRenderedListener {
        public void onFrameRendered(android.media.MediaCodec p0, long p1, long p2);
    }
    public static final class OutputFrame {
        OutputFrame() {
        }
        public java.util.ArrayDeque<android.media.MediaCodec.BufferInfo> getBufferInfos() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.OutputFrame#getBufferInfos()");
        }
        public java.util.Set<java.lang.String> getChangedKeys() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.OutputFrame#getChangedKeys()");
        }
        public int getFlags() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.OutputFrame#getFlags()");
        }
        public android.media.MediaFormat getFormat() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.OutputFrame#getFormat()");
        }
        public android.hardware.HardwareBuffer getHardwareBuffer() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.OutputFrame#getHardwareBuffer()");
        }
        public android.media.MediaCodec.LinearBlock getLinearBlock() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.OutputFrame#getLinearBlock()");
        }
        public long getPresentationTimeUs() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.OutputFrame#getPresentationTimeUs()");
        }
    }
    public static class ParameterDescriptor {
        ParameterDescriptor() {
        }
        public String getName() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.ParameterDescriptor#getName()");
        }
        public int getType() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.ParameterDescriptor#getType()");
        }
    }
    public final class QueueRequest {
        QueueRequest() {
        }
        public void queue() {
            throw new droiduin.NotImplemented("android.media.MediaCodec.QueueRequest#queue()");
        }
        public android.media.MediaCodec.QueueRequest setByteBufferParameter(String p0, java.nio.ByteBuffer p1) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.QueueRequest#setByteBufferParameter(java.lang.String,java.nio.ByteBuffer)");
        }
        public android.media.MediaCodec.QueueRequest setEncryptedLinearBlock(android.media.MediaCodec.LinearBlock p0, int p1, int p2, android.media.MediaCodec.CryptoInfo p3) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.QueueRequest#setEncryptedLinearBlock(android.media.MediaCodec.LinearBlock,int,int,android.media.MediaCodec.CryptoInfo)");
        }
        public android.media.MediaCodec.QueueRequest setFlags(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.QueueRequest#setFlags(int)");
        }
        public android.media.MediaCodec.QueueRequest setFloatParameter(String p0, float p1) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.QueueRequest#setFloatParameter(java.lang.String,float)");
        }
        public android.media.MediaCodec.QueueRequest setHardwareBuffer(android.hardware.HardwareBuffer p0) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.QueueRequest#setHardwareBuffer(android.hardware.HardwareBuffer)");
        }
        public android.media.MediaCodec.QueueRequest setIntegerParameter(String p0, int p1) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.QueueRequest#setIntegerParameter(java.lang.String,int)");
        }
        public android.media.MediaCodec.QueueRequest setLinearBlock(android.media.MediaCodec.LinearBlock p0, int p1, int p2) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.QueueRequest#setLinearBlock(android.media.MediaCodec.LinearBlock,int,int)");
        }
        public android.media.MediaCodec.QueueRequest setLongParameter(String p0, long p1) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.QueueRequest#setLongParameter(java.lang.String,long)");
        }
        public android.media.MediaCodec.QueueRequest setMultiFrameEncryptedLinearBlock(android.media.MediaCodec.LinearBlock p0, java.util.ArrayDeque<android.media.MediaCodec.BufferInfo> p1, java.util.ArrayDeque<android.media.MediaCodec.CryptoInfo> p2) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.QueueRequest#setMultiFrameEncryptedLinearBlock(android.media.MediaCodec.LinearBlock,java.util.ArrayDeque,java.util.ArrayDeque)");
        }
        public android.media.MediaCodec.QueueRequest setMultiFrameLinearBlock(android.media.MediaCodec.LinearBlock p0, java.util.ArrayDeque<android.media.MediaCodec.BufferInfo> p1) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.QueueRequest#setMultiFrameLinearBlock(android.media.MediaCodec.LinearBlock,java.util.ArrayDeque)");
        }
        public android.media.MediaCodec.QueueRequest setPresentationTimeUs(long p0) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.QueueRequest#setPresentationTimeUs(long)");
        }
        public android.media.MediaCodec.QueueRequest setStringParameter(String p0, String p1) {
            throw new droiduin.NotImplemented("android.media.MediaCodec.QueueRequest#setStringParameter(java.lang.String,java.lang.String)");
        }
    }
}
