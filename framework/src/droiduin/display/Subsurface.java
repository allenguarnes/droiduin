package droiduin.display;

import droiduin.view.ViewRoot;

/**
 * Natives of a SurfaceView's surface (Rust {@code natives/surface.rs}): a Wayland subsurface
 * of the view's window, or, without a window or display, a headless one. A handle is a
 * reference: {@link #create} and {@link #retain} make one, {@link #release} drops it; the
 * native surface lives until the last one (and any EGL surface on it) is gone.
 *
 * <p>{@link #create}, {@link #place} and {@link #destroy} run on the main thread (they use its
 * display connection); {@link #post} and {@link #probe} run on any thread.
 */
public final class Subsurface {
    private Subsurface() {}

    /** A surface in the window {@code root} draws into, sized {@code width} x {@code height} px. */
    public static long create(ViewRoot root, int width, int height) {
        return nCreate(Bridge.windowIdOf(root), width, height);
    }

    /**
     * Places the surface at the view's rect in its window ({@code x}, {@code y},
     * {@code width} x {@code height} px), with buffers of {@code bufferWidth} x
     * {@code bufferHeight} px scaled to it, above the window or below it.
     */
    public static void place(long handle, ViewRoot root, int x, int y, int width, int height,
            int bufferWidth, int bufferHeight, boolean above) {
        nPlace(handle, Bridge.windowIdOf(root), x, y, width, height, bufferWidth, bufferHeight,
                above);
    }

    /** Unmaps the surface for good; draws still in flight land nowhere. */
    public static void destroy(long handle) {
        nDestroy(handle);
    }

    /** Another reference to the surface ({@code handle} itself). */
    public static long retain(long handle) {
        return nRetain(handle);
    }

    public static void release(long handle) {
        nRelease(handle);
    }

    /**
     * Replays a picture handle (ownership moves) into the next buffer and commits it, clipped
     * to the dirty rect {@code left..bottom} unless it is empty. Waits for the previous
     * frame's callback first (at most ~100 ms).
     */
    public static boolean post(long handle, long picture, int left, int top, int right,
            int bottom) {
        return nPost(handle, picture, left, top, right, bottom);
    }

    /** The center pixel (ARGB) of the last software frame, for self-tests. */
    public static int probe(long handle) {
        return nProbe(handle);
    }

    private static native long nCreate(int window, int width, int height);
    private static native void nPlace(long handle, int window, int x, int y, int width,
            int height, int bufferWidth, int bufferHeight, boolean above);
    private static native void nDestroy(long handle);
    private static native long nRetain(long handle);
    private static native void nRelease(long handle);
    private static native boolean nPost(long handle, long picture, int left, int top,
            int right, int bottom);
    private static native int nProbe(long handle);
}
