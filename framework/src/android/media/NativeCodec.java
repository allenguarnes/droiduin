package android.media;

/**
 * Natives behind MediaCodec, MediaCodecList and MediaExtractor (Rust {@code natives/codec.rs}
 * over the system FFmpeg). Callers serialize calls per handle and free each handle once.
 */
final class NativeCodec {
    static {
        droiduin.Native.bind(NativeCodec.class);
    }

    private NativeCodec() {
    }

    /** {@link #nReceive} results. */
    static final int FRAME = 0;
    static final int FORMAT = 1;
    static final int AGAIN = 2;
    static final int END = 3;

    /** {@code [short, mime, ...]} of the installed FFmpeg's decoders; empty without FFmpeg. */
    static native String[] nCodecs();

    /**
     * {@code [short, mime, api, sizes, ...]} of the hardware video decoders proven on this
     * machine: {@code api} is "vaapi" or "nvdec"; {@code sizes} lists the picture
     * sizes the probe decoded, ascending, as {@code WxH=measured/claimed} frames per second
     * ({@code claimed} 0: none). Empty with none, or with DROIDUIN_VIDEO_DECODE=software.
     */
    static native String[] nHardwareDecoders();

    /** Whether the AAC decoder takes xHE-AAC (the system's FDK AAC decoder is there). */
    static native boolean nXheAac();

    /**
     * Video is coming (a video decoder is asked about or made before it is configured, a
     * MediaPlayer gets a surface): the GPU's video decoder starts opening in the background,
     * so that it is ready when the decoder is configured. Nothing without a hardware decoder
     * for the screen.
     */
    static native void nVideoComing();

    /**
     * A decoder. With {@code hardware} it decodes on the GPU where the machine has a proven
     * decoder for the type and that pays for its output: {@code surface} (a native surface's
     * handle) shows its pictures as they are, which the format's {@code width}, {@code height}
     * and colour {@code standard} and {@code range} (0: unset) decide with the compositor, or
     * there is none (0) and the machine reads frames back faster than software decodes. Else,
     * and if the GPU fails for the stream, in software. Throws IllegalArgumentException.
     */
    static native long nCreate(String mime, boolean hardware, int rate, int channels,
            boolean floatPcm, byte[][] csd, long surface, int width, int height, int standard,
            int range);

    /** A software decoder (single frames: thumbnails, MediaMetadataRetriever). */
    static long nCreate(String mime, int rate, int channels, boolean floatPcm, byte[][] csd) {
        return nCreate(mime, false, rate, channels, floatPcm, csd, 0, 0, 0, 0, 0);
    }
    /** Sends input from a direct buffer; false when the decoder is full. */
    static native boolean nQueue(long codec, java.nio.ByteBuffer buf, int offset, int size,
            long ptsUs, int flags);
    /**
     * The next output event: FRAME {pts, size}; FORMAT {rate, channels, 0} or {width,
     * height, 1, color-standard, color-range, color-transfer of the stream (0: unspecified),
     * the same as a Surface's defaults for its size}, its frame following; AGAIN; END. Fills
     * as much of {@code out} as it holds.
     */
    static native int nReceive(long codec, long[] out);
    /** Writes the held frame into a direct buffer; returns its size. */
    static native int nCopy(long codec, java.nio.ByteBuffer dst);
    /**
     * Keeps the held video frame as output {@code slot}'s (0 to 7), as decoded; false when
     * no frame is held. The frame stays until {@link #nRenderSlot}, {@link #nReleaseSlot},
     * the next nHold of the slot or nFlush.
     */
    static native boolean nHold(long codec, int slot);
    /** Writes the frame of output {@code slot} into a direct buffer as I420; its size. */
    static native int nCopySlot(long codec, int slot, java.nio.ByteBuffer dst);
    static native void nReleaseSlot(long codec, int slot);
    /**
     * Shows the frame of output {@code slot} on native surface {@code surface} (a reference
     * the caller holds) and drops it from the slot: a GPU frame as dmabufs where the surface
     * is a compositor's that takes them, else converted as {@link #nRender} does. Whether it
     * was stored or shown.
     */
    static native boolean nRenderSlot(long codec, int slot, long surface, int standard,
            int range);
    static native void nFlush(long codec);
    static native void nFree(long codec);

    /**
     * A zeroed direct buffer (native byte order) for a codec, over a mapping of its own: only
     * the pages touched take memory, {@link #discard} returns them, and the mapping goes
     * once the buffer and its views are unreachable.
     */
    static java.nio.ByteBuffer buffer(int size) {
        long addr = nMapBuffer(size);
        java.nio.ByteBuffer b = addr != 0 ? nWrapBuffer(addr, size) : null;
        if (b == null) {
            if (addr != 0) {
                nUnmapBuffer(addr, size);
            }
            throw new OutOfMemoryError("codec buffer of " + size + " bytes");
        }
        NativeAudio.CLEANER.register(b, () -> nUnmapBuffer(addr, size));
        return b.order(java.nio.ByteOrder.nativeOrder());
    }

    /**
     * Frees the memory of a {@link #buffer} now. The buffer stays valid for an app that kept
     * it: it reads as zeros, and what the app writes takes memory until the buffer is
     * unreachable.
     */
    static void discard(java.nio.ByteBuffer buffer) {
        nDiscardBuffer(buffer);
    }

    private static native long nMapBuffer(int size);
    private static native java.nio.ByteBuffer nWrapBuffer(long addr, int size);
    private static native void nDiscardBuffer(java.nio.ByteBuffer buffer);
    private static native void nUnmapBuffer(long addr, int size);
    /** An I420 frame to ARGB pixels. */
    static native void nToArgb(java.nio.ByteBuffer i420, int width, int height, int[] argb);
    /**
     * Draws an I420 frame into native surface {@code surface} (a reference the caller holds):
     * a SurfaceTexture's at the frame's size, others stretched to their buffer size, converted
     * with the matrix of MediaFormat {@code standard} and {@code range} (0: unspecified, BT.601
     * limited range). Whether it was stored or shown.
     */
    static native boolean nRender(java.nio.ByteBuffer i420, int width, int height, long surface,
            int standard, int range);

    /** Opens a {@code NativeAudio.nMedia} handle (consumed); throws IOException. */
    static native long nExtractorOpen(long media) throws java.io.IOException;
    static native int nTrackCount(long extractor);
    /**
     * Track MIME type; out = {video, durationUs or -1, rate, channels, width, height, bitrate,
     * fps x 1000}.
     */
    static native String nTrackFormat(long extractor, int track, long[] out);
    static native byte[][] nTrackCsd(long extractor, int track);
    static native String nTrackLanguage(long extractor, int track);
    /** A container or first-stream metadata value (FFmpeg key: "title", "artist", ...). */
    static native String nMetadata(long extractor, String key);
    static native void nSelect(long extractor, int track, boolean selected);
    /** The current sample: out = {track, timeUs, flags, size}; false at the end. */
    static native boolean nSample(long extractor, long[] out);
    static native int nReadSample(long extractor, java.nio.ByteBuffer direct, int offset);
    static native int nReadSampleArray(long extractor, byte[] array, int offset);
    static native boolean nAdvance(long extractor);
    static native void nSeek(long extractor, long timeUs, int mode);
    static native void nExtractorFree(long extractor);
}
