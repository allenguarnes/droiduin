package android.graphics;

/**
 * Draws a {@link RenderNode} tree into a {@link android.view.Surface}, as hwui's renderer
 * does for an app that drives one itself (Jetpack's front-buffered and low-latency renderers,
 * offscreen snapshots into an ImageReader). There is no render thread: {@link
 * FrameRenderRequest#syncAndDraw} replays the content root into the surface's next buffer on
 * the calling thread ({@link android.view.Surface#lockHardwareCanvas}) and returns once it is
 * committed. Light source settings have no effect beyond what node shadows already draw.
 */
public class HardwareRenderer {
    public static final int SYNC_CONTEXT_IS_STOPPED = 4;
    public static final int SYNC_FRAME_DROPPED = 8;
    public static final int SYNC_LOST_SURFACE_REWARD_IF_FOUND = 2;
    public static final int SYNC_OK = 0;
    public static final int SYNC_REDRAW_REQUESTED = 1;

    private static volatile boolean sDrawingEnabled = true;

    private final Object mLock = new Object();
    private RenderNode mRoot;
    private android.view.Surface mSurface;
    private boolean mOpaque = true;
    private boolean mStopped;
    private boolean mDestroyed;

    public HardwareRenderer() {
    }

    /** Drops the content root: the next frame draws nothing (cleared unless opaque). */
    public void clearContent() {
        synchronized (mLock) {
            mRoot = null;
        }
    }

    public android.graphics.HardwareRenderer.FrameRenderRequest createRenderRequest() {
        return new FrameRenderRequest();
    }

    /** Releases the surface and content; the renderer draws nothing more. */
    public void destroy() {
        synchronized (mLock) {
            mDestroyed = true;
            mRoot = null;
            mSurface = null;
        }
    }

    public static boolean isDrawingEnabled() {
        return sDrawingEnabled;
    }

    public static void setDrawingEnabled(boolean p0) {
        sDrawingEnabled = p0;
    }

    public boolean isOpaque() {
        synchronized (mLock) {
            return mOpaque;
        }
    }

    public void setOpaque(boolean p0) {
        synchronized (mLock) {
            mOpaque = p0;
        }
    }

    public void notifyFramePending() {
    }

    public void setContentRoot(android.graphics.RenderNode p0) {
        synchronized (mLock) {
            mRoot = p0;
        }
    }

    public void setLightSourceAlpha(float p0, float p1) {
    }

    public void setLightSourceGeometry(float p0, float p1, float p2, float p3) {
    }

    public void setName(String p0) {
    }

    /** The surface frames go to; null stops drawing until another is set. */
    public void setSurface(android.view.Surface p0) {
        synchronized (mLock) {
            if (p0 != null && !p0.isValid()) {
                throw new IllegalArgumentException("Surface is invalid. surface.isValid() == false.");
            }
            mSurface = p0;
        }
    }

    public void start() {
        synchronized (mLock) {
            mStopped = false;
        }
    }

    public void stop() {
        synchronized (mLock) {
            mStopped = true;
        }
    }

    /** One frame, as {@link FrameRenderRequest#syncAndDraw} asks for it. */
    private int draw(java.util.concurrent.Executor commitExecutor, Runnable commitCallback) {
        RenderNode root;
        android.view.Surface surface;
        boolean opaque;
        synchronized (mLock) {
            if (mStopped || mDestroyed) {
                return SYNC_CONTEXT_IS_STOPPED;
            }
            root = mRoot;
            surface = mSurface;
            opaque = mOpaque;
        }
        if (surface == null || !surface.isValid()) {
            return SYNC_LOST_SURFACE_REWARD_IF_FOUND;
        }
        if (!sDrawingEnabled) {
            return SYNC_FRAME_DROPPED;
        }
        try {
            Canvas canvas = surface.lockHardwareCanvas();
            try {
                if (!opaque) {
                    canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
                }
                if (root != null && root.hasDisplayList()) {
                    canvas.drawRenderNode(root);
                }
            } finally {
                surface.unlockCanvasAndPost(canvas);
            }
        } catch (IllegalStateException | IllegalArgumentException e) {
            // Released, or locked by another producer, since the check above.
            return SYNC_LOST_SURFACE_REWARD_IF_FOUND;
        }
        if (commitCallback != null) {
            if (commitExecutor != null) {
                commitExecutor.execute(commitCallback);
            } else {
                commitCallback.run();
            }
        }
        return SYNC_OK;
    }

    public final class FrameRenderRequest {
        private java.util.concurrent.Executor mCommitExecutor;
        private Runnable mCommitCallback;

        FrameRenderRequest() {
        }

        public android.graphics.HardwareRenderer.FrameRenderRequest setFrameCommitCallback(java.util.concurrent.Executor p0, Runnable p1) {
            mCommitExecutor = p0;
            mCommitCallback = p1;
            return this;
        }

        /** Ignored: frames are drawn when asked, not paced to a vsync. */
        public android.graphics.HardwareRenderer.FrameRenderRequest setVsyncTime(long p0) {
            return this;
        }

        /** Every frame is committed before {@link #syncAndDraw} returns. */
        public android.graphics.HardwareRenderer.FrameRenderRequest setWaitForPresent(boolean p0) {
            return this;
        }

        public int syncAndDraw() {
            Runnable callback = mCommitCallback;
            java.util.concurrent.Executor executor = mCommitExecutor;
            mCommitCallback = null;
            mCommitExecutor = null;
            return draw(executor, callback);
        }
    }
}
