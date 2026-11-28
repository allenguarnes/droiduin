package droiduin.graphics;

import java.nio.ByteBuffer;

/**
 * Debug and test entry points: raster replay of a {@link DisplayList} (and the render nodes it
 * draws) without a window, and the layer cache's switch and counters.
 */
public final class Debug {
    /**
     * Whether layers (a view's {@code setLayerType}, a render node's compositing layer) are
     * kept between frames; {@code -Ddroiduin.no_layer_cache=1} turns that off, to rule the
     * layer cache in or out of a drawing bug: view layers record every frame and replay draws
     * every layer in place.
     */
    public static final boolean KEEP_LAYERS =
            !"1".equals(System.getProperty("droiduin.no_layer_cache"));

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
            Frame f = list.frame(false);
            try {
                nRenderPng(f.buffers, f.lists, f.listCount, f.refs, f.handles, f.handleCount,
                        f.propsBuffer(), f.propsSize(), f.sync, width, height, path);
            } finally {
                f.release();
            }
        }
    }

    /** Mean nanoseconds of {@code iterations} raster replays of {@code list} (after one warm-up). */
    public static long rasterReplayNanos(DisplayList list, int width, int height, int iterations) {
        list.syncObjects();
        synchronized (DisplayList.HANDLE_LOCK) {
            Frame f = list.frame(false);
            try {
                return nRasterReplayNanos(f.buffers, f.lists, f.listCount, f.refs, f.handles,
                        f.handleCount, f.propsBuffer(), f.propsSize(), f.sync, width, height,
                        iterations);
            } finally {
                f.release();
            }
        }
    }

    /**
     * The process's layer counters ({@code natives/graphics/replay/layers.rs}): render node
     * layers rendered (drawn in place, or into the image kept between frames) and kept images
     * composited again, in that order.
     */
    public static long[] layerStats() {
        return nLayerStats();
    }

    // Frame arguments: see Frame.

    private static native long[] nLayerStats();

    private static native void nRenderPng(Object[] buffers, int[] lists, int listCount,
            int[] refs, long[] handles, int handleCount, ByteBuffer props, int propsSize,
            int[] sync, int width, int height, String path);

    private static native long nRasterReplayNanos(Object[] buffers, int[] lists, int listCount,
            int[] refs, long[] handles, int handleCount, ByteBuffer props, int propsSize,
            int[] sync, int width, int height, int iterations);
}
