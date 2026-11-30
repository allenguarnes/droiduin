package android.media;

/**
 * Natives behind MediaMuxer (Rust {@code natives/muxer.rs} over the system FFmpeg's
 * libavformat), throwing as AOSP's {@code android_media_MediaMuxer.cpp}. MediaMuxer serializes
 * calls per handle and frees each handle once.
 */
final class NativeMuxer {
    static {
        droiduin.Native.bind(NativeMuxer.class);
    }

    private NativeMuxer() {
    }

    /** A muxer writing {@code format} to a duplicate of {@code fd}. */
    static native long nOpen(java.io.FileDescriptor fd, int format) throws java.io.IOException;
    /** A track; {@code ints} = {width, height, sample rate, channels, bitrate}. */
    static native int nAddTrack(long muxer, String mime, byte[][] csd, int[] ints,
            String language);
    static native void nSetOrientation(long muxer, int degrees);
    /** Latitude and longitude in 1/10000 degrees. */
    static native void nSetLocation(long muxer, int latitude, int longitude);
    static native void nStart(long muxer);
    static native void nWrite(long muxer, int track, java.nio.ByteBuffer direct, int offset,
            int size, long ptsUs, int flags);
    static native void nWriteArray(long muxer, int track, byte[] array, int offset, int size,
            long ptsUs, int flags);
    static native void nStop(long muxer);
    static native void nFree(long muxer);
}
