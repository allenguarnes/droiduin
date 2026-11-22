package droiduin.graphics;

import java.nio.ByteBuffer;

/** Debug and test entry points: raster replay of a {@link DisplayList} without a window. */
public final class Debug {
    private Debug() {}

    /**
     * Replays {@code list} into a {@code width x height} raster surface cleared to transparent
     * and writes it as a PNG to {@code path}.
     *
     * @throws IllegalArgumentException if the buffer is malformed
     * @throws java.io.UncheckedIOException if the file cannot be written
     */
    public static void renderPng(DisplayList list, int width, int height, String path) {
        list.syncObjects();
        synchronized (DisplayList.HANDLE_LOCK) {
            int n = list.fillHandles();
            nRenderPng(list.buffer(), list.size(), list.handles(), n, width, height, path);
        }
    }

    /** Mean nanoseconds of {@code iterations} raster replays of {@code list} (after one warm-up). */
    public static long rasterReplayNanos(DisplayList list, int width, int height, int iterations) {
        list.syncObjects();
        synchronized (DisplayList.HANDLE_LOCK) {
            int n = list.fillHandles();
            return nRasterReplayNanos(list.buffer(), list.size(), list.handles(), n, width,
                    height, iterations);
        }
    }

    private static native void nRenderPng(ByteBuffer ops, int size, long[] objects,
            int objectCount, int width, int height, String path);

    private static native long nRasterReplayNanos(ByteBuffer ops, int size, long[] objects,
            int objectCount, int width, int height, int iterations);
}
