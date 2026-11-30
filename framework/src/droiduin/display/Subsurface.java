package droiduin.display;

import droiduin.view.ViewRoot;

/**
 * Natives of a SurfaceView's or SurfaceControl layer's surface (Rust
 * {@code natives/surface.rs}): a Wayland subsurface of the view's window, or, without a window
 * or display, a headless one. A handle is a
 * reference: {@link #create} and {@link #retain} make one, {@link #release} drops it; the
 * native surface lives until the last one (and any EGL surface on it) is gone.
 *
 * <p>{@link #create}, {@link #place}, {@link #restack} and {@link #destroy} run on the main
 * thread (they use its display connection); {@link #createDetached} (a SurfaceControl layer's
 * surface, in no window until placed), {@link #resize}, {@link #post} and {@link #probe} run on
 * any thread.
 *
 * <p>A SurfaceTexture's surface ({@link #createTexture}) is headless with a consumer: its
 * frames (software posts, or EGL swaps read back natively) count up, each one reported to
 * {@code SurfaceTexture.onNativeFrame}, and {@link #copyFrame} copies the latest into a
 * Bitmap, or {@link #showFrame} makes a Bitmap draw it (a TextureView).
 *
 * <p>Headless SurfaceView surfaces keep their placement and last frame (GL swaps are read
 * back), so a window snapshot composites them ({@link #drawHeadless}).
 */
public final class Subsurface {
    static {
        droiduin.Native.bind(Subsurface.class);
    }

    private Subsurface() {}

    /** A surface in the window {@code root} draws into, sized {@code width} x {@code height} px. */
    public static long create(ViewRoot root, int width, int height) {
        return nCreate(Bridge.windowIdOf(root), width, height);
    }

    /**
     * Places the surface at the view's rect in its window ({@code x}, {@code y},
     * {@code width} x {@code height} px), with buffers of {@code bufferWidth} x
     * {@code bufferHeight} px scaled to it, above the window or below it. An {@code opaque}
     * surface (the SurfaceView's format has no alpha, Android's default) shows without the
     * alpha its producers leave in its pixels, as SurfaceFlinger does. Only the part inside
     * {@code clip} (window px; the view's visible rect) shows; an empty one hides the surface.
     */
    public static void place(long handle, ViewRoot root, int x, int y, int width, int height,
            int bufferWidth, int bufferHeight, boolean above, boolean opaque,
            android.graphics.Rect clip) {
        place(handle, root, x, y, width, height, bufferWidth, bufferHeight, above, opaque, clip,
                1f);
    }

    /**
     * {@link #place(long, ViewRoot, int, int, int, int, int, int, boolean, boolean,
     * android.graphics.Rect)} with an opacity (0..1) the compositor applies to the whole
     * surface (a SurfaceControl layer's alpha; opaque where the compositor can't). A surface
     * made by {@link #createDetached}, or placed in another window before, becomes a
     * subsurface of {@code root}'s window here.
     */
    public static void place(long handle, ViewRoot root, int x, int y, int width, int height,
            int bufferWidth, int bufferHeight, boolean above, boolean opaque,
            android.graphics.Rect clip, float alpha) {
        nPlace(handle, Bridge.windowIdOf(root), x, y, width, height, bufferWidth, bufferHeight,
                above, opaque, clip.left, clip.top, clip.width(), clip.height(), alpha);
    }

    /**
     * A surface in no window (a SurfaceControl layer's), sized {@code width} x {@code height}
     * px: producers draw into it at once, and it shows once {@link #place placed}. Any
     * thread; headless without a display.
     */
    public static long createDetached(int width, int height) {
        return nCreateDetached(width, height);
    }

    /**
     * Stacks the surfaces {@code handles} (placed in {@code root}'s window) bottom first, the
     * window's own surface after the first {@code windowAt}; lands with the window's next
     * frame. Main thread.
     */
    public static void restack(ViewRoot root, long[] handles, int windowAt) {
        nRestack(Bridge.windowIdOf(root), handles, windowAt);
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
        boolean shown = nPost(handle, picture, left, top, right, bottom);
        if (shown) {
            android.graphics.SurfaceTexture.onNativeFrame(handle);
        }
        return shown;
    }

    /** A SurfaceTexture's surface, sized {@code width} x {@code height} px. Any thread. */
    public static long createTexture(int width, int height) {
        return nCreateTexture(width, height);
    }

    /** Resizes a surface's buffers (what producers draw at next). Any thread. */
    public static void resize(long handle, int width, int height) {
        nResize(handle, width, height);
    }

    /** Frames produced into a texture surface so far. */
    public static long frames(long handle) {
        return nFrames(handle);
    }

    /** The last frame's size, {@code width << 32 | height}, 0 before the first frame. */
    public static long frameSize(long handle) {
        return nFrameSize(handle);
    }

    /**
     * Copies the last frame into the native bitmap {@code bitmap} (an ARGB_8888 Bitmap of the
     * frame's size), alpha forced to opaque if {@code opaque}; the frame's number, or -1.
     */
    public static long copyFrame(long handle, long bitmap, boolean opaque) {
        return nCopyFrame(handle, bitmap, opaque);
    }

    /**
     * Shows the last frame through the native bitmap {@code bitmap} (one of the frame's size
     * from {@link #frameBitmap}): what it draws becomes an image of the frame, alpha forced to
     * opaque if {@code opaque}, with no copy into its own pixels, which stay as they were (a
     * consumer that only draws the frame). The frame's number, or -1.
     */
    public static long showFrame(long handle, long bitmap, boolean opaque) {
        return nShowFrame(handle, bitmap, opaque);
    }

    /**
     * A new native bitmap handle of {@code width} x {@code height} for {@link #showFrame}, its
     * own pixels never written (no memory touched); 0 for an invalid size.
     */
    public static long frameBitmap(int width, int height) {
        return nFrameBitmap(width, height);
    }

    /**
     * The presentation time (ns) the producer set for the frame just produced
     * ({@code eglPresentationTimeANDROID}), {@code Long.MIN_VALUE} if none; cleared.
     */
    public static long takeTimestamp(long handle) {
        return nTakeTimestamp(handle);
    }
    /**
     * Whether headless EGL swaps wait out a display frame (the default); a consumer that takes
     * every frame (a MediaCodec input Surface) turns it off.
     */
    public static void setPaced(long handle, boolean paced) {
        nSetPaced(handle, paced);
    }
    /** The center pixel (ARGB) of the last software frame, for self-tests. */
    public static int probe(long handle) {
        return nProbe(handle);
    }

    /**
     * Draws the last frame of each placed headless SurfaceView surface at its place: those
     * below the window ({@code above} false), or those above it ({@code SurfaceView}'s
     * {@code setZOrderOnTop}). Main thread.
     */
    public static void drawHeadless(android.graphics.Canvas canvas, boolean above) {
        long[] handles = nHeadless();
        if (handles == null) {
            return;
        }
        int[] place = new int[9];
        for (long handle : handles) {
            try {
                long size = nFrameSize(handle);
                if (size == 0 || !nPlacement(handle, place) || (place[4] != 0) != above) {
                    continue;
                }
                int w = (int) (size >>> 32);
                int h = (int) size;
                long bitmap = nFrameBitmap(w, h);
                if (bitmap == 0) {
                    continue;
                }
                android.graphics.Bitmap frame = android.graphics.Bitmap.fromDecode(bitmap,
                        new int[] {w, h, 0, 0}, false,
                        android.graphics.Bitmap.defaultDensity());
                // ponytail: the surface's PixelFormat is not known here; below-window frames
                // are drawn opaque (the default), on-top ones with their alpha (overlays).
                if (nShowFrame(handle, frame.nativeHandle(), !above) >= 0) {
                    int save = canvas.save();
                    canvas.clipRect(place[5], place[6], place[5] + place[7], place[6] + place[8]);
                    canvas.drawBitmap(frame, null, new android.graphics.Rect(place[0], place[1],
                            place[0] + place[2], place[1] + place[3]), null);
                    canvas.restoreToCount(save);
                }
            } finally {
                nRelease(handle);
            }
        }
    }

    /**
     * Whether a placed headless SurfaceView surface with a visible part has no frame yet: its
     * producer (a GL or canvas thread of the app) has not drawn, so a snapshot would show its
     * hole empty. Main thread.
     */
    public static boolean headlessPending() {
        long[] handles = nHeadless();
        if (handles == null) {
            return false;
        }
        boolean pending = false;
        int[] place = new int[9];
        for (long handle : handles) {
            pending |= nFrameSize(handle) == 0 && nPlacement(handle, place) && place[7] > 0
                    && place[8] > 0;
            nRelease(handle);
        }
        return pending;
    }

    private static native long[] nHeadless();
    private static native long nTakeTimestamp(long handle);
    private static native void nSetPaced(long handle, boolean paced);
    private static native boolean nPlacement(long handle, int[] out);
    private static native long nCreate(int window, int width, int height);
    private static native void nPlace(long handle, int window, int x, int y, int width,
            int height, int bufferWidth, int bufferHeight, boolean above, boolean opaque,
            int clipX, int clipY, int clipWidth, int clipHeight, float alpha);
    private static native long nCreateDetached(int width, int height);
    private static native void nResize(long handle, int width, int height);
    private static native void nRestack(int window, long[] handles, int windowAt);
    private static native void nDestroy(long handle);
    private static native long nRetain(long handle);
    private static native void nRelease(long handle);
    private static native boolean nPost(long handle, long picture, int left, int top,
            int right, int bottom);
    private static native int nProbe(long handle);
    private static native long nCreateTexture(int width, int height);
    private static native long nFrames(long handle);
    private static native long nFrameSize(long handle);
    private static native long nCopyFrame(long handle, long bitmap, boolean opaque);
    private static native long nShowFrame(long handle, long bitmap, boolean opaque);
    private static native long nFrameBitmap(int width, int height);
}
