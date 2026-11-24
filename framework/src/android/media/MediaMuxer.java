package android.media;

/**
 * No container writer: construction fails with its declared IOException, so a muxer never
 * initializes and the other members give AOSP's uninitialized-muxer answers. (The system
 * FFmpeg's libavformat could back it; there are no encoders to feed it either.)
 */
public final class MediaMuxer {
    private static void check(int format) {
        if (format < OutputFormat.MUXER_OUTPUT_MPEG_4 || format > OutputFormat.MUXER_OUTPUT_OGG) {
            throw new IllegalArgumentException("format: " + format + " is invalid");
        }
    }

    private static IllegalStateException uninitialized() {
        return new IllegalStateException("Muxer is not initialized.");
    }

    public MediaMuxer(String p0, int p1) throws java.io.IOException {
        if (p0 == null) {
            throw new IllegalArgumentException("path must not be null");
        }
        check(p1);
        throw new java.io.IOException("Failed to set up the media muxer: no container writer");
    }
    public MediaMuxer(java.io.FileDescriptor p0, int p1) throws java.io.IOException {
        if (p0 == null) {
            throw new IllegalArgumentException("fd must not be null");
        }
        check(p1);
        throw new java.io.IOException("Failed to set up the media muxer: no container writer");
    }
    public int addTrack(android.media.MediaFormat p0) {
        throw uninitialized();
    }
    public void release() {

    }
    public void setLocation(float p0, float p1) {
        throw uninitialized();
    }
    public void setOrientationHint(int p0) {
        throw uninitialized();
    }
    public void start() {
        throw uninitialized();
    }
    public void stop() {
        throw uninitialized();
    }
    public void writeSampleData(int p0, java.nio.ByteBuffer p1, android.media.MediaCodec.BufferInfo p2) {
        throw uninitialized();
    }
    public static final class OutputFormat {
        public static final int MUXER_OUTPUT_3GPP = 2;
        public static final int MUXER_OUTPUT_HEIF = 3;
        public static final int MUXER_OUTPUT_MPEG_4 = 0;
        public static final int MUXER_OUTPUT_OGG = 4;
        public static final int MUXER_OUTPUT_WEBM = 1;
        OutputFormat() {
        }
    }
}
