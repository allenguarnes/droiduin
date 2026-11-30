package android.hardware.camera2.impl;

/**
 * Natives behind the cameras (Rust {@code natives/camera.rs} over {@code crate::camera}).
 *
 * <p>A handle is an open camera. {@link CaptureEngine}'s capture thread makes every call on
 * it but {@link #nInterrupt}, and frees it with {@link #nClose} after that thread ended.
 */
final class CameraNative {
    static {
        droiduin.Native.bind(CameraNative.class);
    }

    private CameraNative() {
    }

    /**
     * The cameras: the real ones with {@code real} (throws IOException when they can't be
     * reached), else, or when the PC has none, the stand-in. Each is its name, a tab and
     * {@code af} (it autofocuses) or {@code fixed}, then a tab and
     * {@code <w>x<h>:<fps>,<fps>...} per size, largest first.
     */
    static native String[] nCameras(boolean real) throws java.io.IOException;

    /** Opens camera {@code index} of {@link #nCameras}; throws IOException. */
    static native long nOpen(boolean real, int index) throws java.io.IOException;

    /** Streams near {@code w} x {@code h} at {@code fps}: the size streamed, {@code w << 32 | h}. */
    static native long nStart(long handle, int w, int h, int fps) throws java.io.IOException;

    static native void nStop(long handle);

    /** The next frame's timestamp (ns), 0 when none came in time (or woken), -1 once gone. */
    static native long nNext(long handle, int timeoutMs);

    /** The current frame's size, {@code w << 32 | h}. */
    static native long nFrameSize(long handle);

    /**
     * Draws the frame into a native surface at its buffer size: the upright picture of a
     * {@code sensorW} x {@code sensorH} frame (the buffer's size when 0) of a camera turned
     * {@code orientation} degrees, mirrored with {@code mirror}, turned {@code rotation}
     * degrees clockwise.
     */
    static native boolean nToSurface(long handle, long surface, int sensorW, int sensorH,
            int orientation, int rotation, boolean mirror);

    /**
     * The frame as NV21 of {@code w} x {@code h} into a direct buffer, in the sensor layout of
     * a camera turned {@code orientation} degrees.
     */
    static native boolean nToNv21(long handle, java.nio.ByteBuffer dst, int w, int h,
            int orientation);

    static native boolean nToNv21Array(long handle, byte[] dst, int w, int h, int orientation);

    /**
     * The frame as a still picture for {@link #nEncodeJpeg} (0 when there is none): a
     * {@code w} x {@code h} sensor-layout picture turned {@code rotation} degrees clockwise.
     */
    static native long nStill(long handle, int w, int h, int orientation, int rotation);

    /** Encodes and frees a still of {@link #nStill}: its JPEG, or null. Any thread. */
    static native byte[] nEncodeJpeg(long still, int quality);

    /** Wakes the capture thread from {@link #nNext}; any thread. */
    static native void nInterrupt(long handle);

    static native void nClose(long handle);
}
