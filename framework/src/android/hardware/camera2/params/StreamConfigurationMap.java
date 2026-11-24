package android.hardware.camera2.params;

/**
 * The sizes a camera streams, for every output it supports: Surfaces ({@code PRIVATE}),
 * {@code YUV_420_888} and {@code JPEG} ImageReaders. Each size has the camera's own top
 * frame rate; no high-speed or input streams.
 */
public final class StreamConfigurationMap {
    private static final int[] FORMATS = {android.graphics.ImageFormat.PRIVATE,
            android.graphics.ImageFormat.YUV_420_888, android.graphics.ImageFormat.JPEG};
    private final android.util.Size[] mSizes;
    private final long[] mMinFrameDurations;

    /** Sizes (largest first) and each one's shortest frame duration in ns. */
    @droiduin.Internal
    public StreamConfigurationMap(android.util.Size[] sizes, long[] minFrameDurations) {
        mSizes = sizes.clone();
        mMinFrameDurations = minFrameDurations.clone();
    }

    private static boolean known(int format) {
        for (int f : FORMATS) {
            if (f == format) {
                return true;
            }
        }
        return false;
    }

    private long duration(android.util.Size size) {
        for (int i = 0; i < mSizes.length; i++) {
            if (mSizes[i].equals(size)) {
                return mMinFrameDurations[i];
            }
        }
        throw new IllegalArgumentException("size was not supported: " + size);
    }
    public android.util.Size[] getHighResolutionOutputSizes(int p0) {
        return known(p0) ? new android.util.Size[0] : null;
    }
    public android.util.Range<java.lang.Integer>[] getHighSpeedVideoFpsRanges() {
        @SuppressWarnings("unchecked")
        android.util.Range<Integer>[] none = new android.util.Range[0];
        return none;
    }
    public android.util.Range<java.lang.Integer>[] getHighSpeedVideoFpsRangesFor(android.util.Size p0) {
        throw new IllegalArgumentException("not a high-speed size: " + p0);
    }
    public android.util.Size[] getHighSpeedVideoSizes() {
        return new android.util.Size[0];
    }
    public android.util.Size[] getHighSpeedVideoSizesFor(android.util.Range<java.lang.Integer> p0) {
        throw new IllegalArgumentException("not a high-speed range: " + p0);
    }
    public int[] getInputFormats() {
        return new int[0];
    }
    public android.util.Size[] getInputSizes(int p0) {
        return null;
    }
    public int[] getOutputFormats() {
        return FORMATS.clone();
    }
    public long getOutputMinFrameDuration(int p0, android.util.Size p1) {
        if (!known(p0)) {
            throw new IllegalArgumentException("format not supported: " + p0);
        }
        return duration(p1);
    }
    public <T> long getOutputMinFrameDuration(Class<T> p0, android.util.Size p1) {
        if (!isOutputSupportedFor(p0)) {
            throw new IllegalArgumentException("class not supported: " + p0);
        }
        return duration(p1);
    }
    public <T> android.util.Size[] getOutputSizes(Class<T> p0) {
        return isOutputSupportedFor(p0) ? mSizes.clone() : null;
    }
    public android.util.Size[] getOutputSizes(int p0) {
        return known(p0) ? mSizes.clone() : null;
    }
    public long getOutputStallDuration(int p0, android.util.Size p1) {
        if (!known(p0)) {
            throw new IllegalArgumentException("format not supported: " + p0);
        }
        return p0 == android.graphics.ImageFormat.JPEG ? duration(p1) : 0;
    }
    public <T> long getOutputStallDuration(Class<T> p0, android.util.Size p1) {
        duration(p1);
        return 0;
    }
    public int[] getValidOutputFormatsForInput(int p0) {
        throw new IllegalArgumentException("no input formats");
    }
    public boolean isOutputSupportedFor(int p0) {
        return known(p0);
    }
    public static <T> boolean isOutputSupportedFor(Class<T> p0) {
        java.util.Objects.requireNonNull(p0, "klass must not be null");
        return p0 == android.graphics.SurfaceTexture.class || p0 == android.view.SurfaceHolder.class
                || p0 == android.media.ImageReader.class || p0 == android.media.MediaCodec.class
                || p0 == android.media.MediaRecorder.class;
    }
    public boolean isOutputSupportedFor(android.view.Surface p0) {
        java.util.Objects.requireNonNull(p0, "surface must not be null");
        return p0.isValid();
    }
}
