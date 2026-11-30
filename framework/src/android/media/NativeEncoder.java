package android.media;

/**
 * Natives behind MediaCodec encoders and their MediaCodecList entries (Rust
 * {@code natives/encoder.rs} over the system FFmpeg). Callers serialize calls per handle and
 * free each handle once. Results of {@link #nReceive} are {@link NativeCodec}'s.
 */
final class NativeEncoder {
    static {
        droiduin.Native.bind(NativeEncoder.class);
    }

    private NativeEncoder() {
    }

    /** {@link #nCreate} parameter indices. */
    static final int P_WIDTH = 0;
    static final int P_HEIGHT = 1;
    /** -1: input Surface only; 0: I420 buffers; 1: NV12 buffers. */
    static final int P_LAYOUT = 2;
    static final int P_BITRATE = 3;
    static final int P_MODE = 4;
    static final int P_QUALITY = 5;
    static final int P_PROFILE = 6;
    static final int P_LEVEL = 7;
    static final int P_RATE = 8;
    static final int P_CHANNELS = 9;
    static final int P_FLOAT = 10;
    /** {@code KEY_PRIORITY} (-1 unset), {@code KEY_LOW_LATENCY} (0 or 1). */
    static final int P_PRIORITY = 11;
    static final int P_LOW_LATENCY = 12;
    static final int PARAMS = 13;

    /** Strings per encoder in {@link #nEncoders}. */
    static final int ENCODER_FIELDS = 8;

    /**
     * {@code [short, mime, ffmpeg name, accel ("nvenc", "vulkan", "vaapi", "qsv") or "sw",
     * bitrate modes bitmask, min width, min height, max side, ...]} of the encoders that work
     * on this machine (probed once); empty without FFmpeg.
     */
    static native String[] nEncoders();

    /** An open encoder; throws IllegalArgumentException with the setting it rejects. */
    static native long nCreate(String ffmpegName, int[] params, float frameRate,
            float keyFrameInterval);
    /** The output format's csd-0, csd-1, ... */
    static native byte[][] nCsd(long encoder);
    /** Sends a raw frame or PCM from a direct buffer; false when the encoder is full. */
    static native boolean nQueue(long encoder, java.nio.ByteBuffer buf, int offset, int size,
            long ptsUs, int flags);
    /** Encodes the last frame of native surface {@code surface} (an input Surface's). */
    static native void nQueueSurface(long encoder, long surface, long ptsUs);
    static native void nEndOfStream(long encoder);
    static native void nRequestKeyFrame(long encoder);
    static native void nSetBitrate(long encoder, int bitrate);
    /**
     * The next output event: FRAME {pts, size, buffer flags}; FORMAT (the csd is ready);
     * AGAIN; END.
     */
    static native int nReceive(long encoder, long[] out);
    /** Writes the held output buffer into a direct buffer; returns its size. */
    static native int nCopy(long encoder, java.nio.ByteBuffer dst);
    static native void nFlush(long encoder);
    static native void nFree(long encoder);
}
