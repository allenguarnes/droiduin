package android.view;

import droiduin.display.Subsurface;

/**
 * Copies pixels of a Surface, SurfaceView or Window into a Bitmap, scaled to it.
 *
 * <p>A Surface (or a SurfaceView's) gives its last posted frame: software frames, and frames
 * GL rendered into a SurfaceTexture's surface; a surface without such a frame answers
 * {@link #ERROR_SOURCE_NO_DATA}. A Window is drawn again from its view hierarchy (the frame on
 * screen is not read back): views and TextureViews show as they do now, SurfaceView content is
 * left out. The copy runs on the window's UI thread (a Surface copy on the caller's), and the
 * listener hears the result through its Handler (the main thread when none).
 */
public final class PixelCopy {
    public static final int ERROR_DESTINATION_INVALID = 5;
    public static final int ERROR_SOURCE_INVALID = 4;
    public static final int ERROR_SOURCE_NO_DATA = 3;
    public static final int ERROR_TIMEOUT = 2;
    public static final int ERROR_UNKNOWN = 1;
    public static final int SUCCESS = 0;
    PixelCopy() {
    }
    public static void request(android.view.SurfaceView p0, android.graphics.Bitmap p1, android.view.PixelCopy.OnPixelCopyFinishedListener p2, android.os.Handler p3) {
        request(p0.getHolder().getSurface(), null, p1, p2, p3);
    }
    public static void request(android.view.SurfaceView p0, android.graphics.Rect p1, android.graphics.Bitmap p2, android.view.PixelCopy.OnPixelCopyFinishedListener p3, android.os.Handler p4) {
        request(p0.getHolder().getSurface(), p1, p2, p3, p4);
    }
    public static void request(android.view.Surface p0, android.graphics.Bitmap p1, android.view.PixelCopy.OnPixelCopyFinishedListener p2, android.os.Handler p3) {
        request(p0, null, p1, p2, p3);
    }
    public static void request(android.view.Surface p0, android.graphics.Rect p1, android.graphics.Bitmap p2, android.view.PixelCopy.OnPixelCopyFinishedListener p3, android.os.Handler p4) {
        validate(p2, p3);
        if (p0 == null || !p0.isValid()) {
            throw new IllegalArgumentException("Surface isn't valid, source.isValid() == false");
        }
        int status = copySurface(p0, p1, p2);
        deliver(p4, () -> p3.onPixelCopyFinished(status));
    }
    public static void request(android.view.Window p0, android.graphics.Bitmap p1, android.view.PixelCopy.OnPixelCopyFinishedListener p2, android.os.Handler p3) {
        request(p0, null, p1, p2, p3);
    }
    public static void request(android.view.Window p0, android.graphics.Rect p1, android.graphics.Bitmap p2, android.view.PixelCopy.OnPixelCopyFinishedListener p3, android.os.Handler p4) {
        validate(p2, p3);
        View decor = decorOf(p0);
        onUiThread(decor, () -> {
            int status = copyView(decor, p1, p2);
            deliver(p4, () -> p3.onPixelCopyFinished(status));
        });
    }
    public static void request(android.view.PixelCopy.Request p0, java.util.concurrent.Executor p1, java.util.function.Consumer<android.view.PixelCopy.Result> p2) {
        java.util.Objects.requireNonNull(p0, "request must not be null");
        java.util.Objects.requireNonNull(p1, "callbackExecutor must not be null");
        java.util.Objects.requireNonNull(p2, "listener must not be null");
        android.graphics.Bitmap dest = p0.mDest;
        if (dest == null) {
            android.graphics.Rect size = p0.sourceSize();
            dest = android.graphics.Bitmap.createBitmap(Math.max(1, size.width()),
                    Math.max(1, size.height()), android.graphics.Bitmap.Config.ARGB_8888);
        }
        final android.graphics.Bitmap bitmap = dest;
        if (p0.mView != null) {
            onUiThread(p0.mView, () -> {
                int status = copyView(p0.mView, p0.mSrc, bitmap);
                p1.execute(() -> p2.accept(new Result(status, bitmap)));
            });
        } else {
            int status = copySurface(p0.mSurface, p0.mSrc, bitmap);
            p1.execute(() -> p2.accept(new Result(status, bitmap)));
        }
    }

    private static void validate(android.graphics.Bitmap dest, OnPixelCopyFinishedListener l) {
        java.util.Objects.requireNonNull(l, "listener must not be null");
        if (dest == null) {
            throw new NullPointerException("dest must not be null");
        }
        if (dest.isRecycled()) {
            throw new IllegalArgumentException("Bitmap is recycled");
        }
        if (!dest.isMutable()) {
            throw new IllegalArgumentException("Bitmap must be mutable");
        }
    }

    private static View decorOf(Window window) {
        if (window == null) {
            throw new NullPointerException("source must not be null");
        }
        View decor = window.peekDecorView();
        if (decor == null) {
            throw new IllegalArgumentException("Window doesn't have a backing surface!");
        }
        return decor;
    }

    private static void onUiThread(View view, Runnable r) {
        android.os.Handler h = view.getHandler();
        if (h == null || h.getLooper() == android.os.Looper.myLooper()) {
            r.run();
        } else {
            h.post(r);
        }
    }

    private static void deliver(android.os.Handler handler, Runnable r) {
        (handler != null ? handler
                : new android.os.Handler(android.os.Looper.getMainLooper())).post(r);
    }

    /** Draws {@code view} (its {@code src} part, all of it when null) scaled into {@code dest}. */
    private static int copyView(View view, android.graphics.Rect src, android.graphics.Bitmap dest) {
        if (dest.isRecycled()) {
            return ERROR_DESTINATION_INVALID;
        }
        int w = view.getWidth();
        int h = view.getHeight();
        android.graphics.Rect from = src != null ? new android.graphics.Rect(src)
                : new android.graphics.Rect(0, 0, w, h);
        if (!from.intersect(0, 0, w, h) || from.isEmpty()) {
            return w <= 0 || h <= 0 ? ERROR_SOURCE_NO_DATA : ERROR_SOURCE_INVALID;
        }
        dest.eraseColor(0);
        android.graphics.Canvas canvas = new android.graphics.Canvas(dest);
        canvas.scale(dest.getWidth() / (float) from.width(), dest.getHeight() / (float) from.height());
        canvas.translate(-from.left, -from.top);
        view.draw(canvas);
        canvas.setBitmap(null);
        return SUCCESS;
    }

    /** Copies the surface's last frame (its {@code src} part) scaled into {@code dest}. */
    private static int copySurface(Surface surface, android.graphics.Rect src,
            android.graphics.Bitmap dest) {
        if (dest.isRecycled()) {
            return ERROR_DESTINATION_INVALID;
        }
        long source = surface.nativeHandle();
        long handle = source != 0 ? Subsurface.retain(source) : 0;
        if (handle == 0) {
            return ERROR_SOURCE_NO_DATA;
        }
        try {
            long size = Subsurface.frameSize(handle);
            int fw = (int) (size >>> 32);
            int fh = (int) size;
            if (size == 0 || fw <= 0 || fh <= 0) {
                return ERROR_SOURCE_NO_DATA;
            }
            android.graphics.Rect from = src != null ? new android.graphics.Rect(src)
                    : new android.graphics.Rect(0, 0, fw, fh);
            if (!from.intersect(0, 0, fw, fh) || from.isEmpty()) {
                return ERROR_SOURCE_INVALID;
            }
            boolean direct = from.width() == fw && from.height() == fh
                    && dest.getWidth() == fw && dest.getHeight() == fh
                    && dest.getConfig() == android.graphics.Bitmap.Config.ARGB_8888;
            android.graphics.Bitmap frame = direct ? dest
                    : android.graphics.Bitmap.createBitmap(fw, fh,
                            android.graphics.Bitmap.Config.ARGB_8888);
            frame.syncPending();
            long copied;
            synchronized (droiduin.graphics.DisplayList.HANDLE_LOCK) {
                copied = Subsurface.copyFrame(handle, frame.nativeHandle(), false);
            }
            if (copied < 0) {
                return ERROR_SOURCE_NO_DATA;
            }
            if (!direct) {
                dest.eraseColor(0);
                android.graphics.Canvas canvas = new android.graphics.Canvas(dest);
                android.graphics.Paint paint =
                        new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
                paint.setXfermode(new android.graphics.PorterDuffXfermode(
                        android.graphics.PorterDuff.Mode.SRC));
                canvas.drawBitmap(frame, from,
                        new android.graphics.Rect(0, 0, dest.getWidth(), dest.getHeight()), paint);
                canvas.setBitmap(null);
                frame.recycle();
            }
            return SUCCESS;
        } finally {
            Subsurface.release(handle);
        }
    }

    public static interface OnPixelCopyFinishedListener {
        public void onPixelCopyFinished(int p0);
    }
    public static final class Request {
        private final Surface mSurface;
        private final View mView;
        private final android.graphics.Rect mSrc;
        private final android.graphics.Bitmap mDest;

        Request(Surface surface, View view, android.graphics.Rect src,
                android.graphics.Bitmap dest) {
            mSurface = surface;
            mView = view;
            mSrc = src;
            mDest = dest;
        }

        /** The source's size, for a destination made to fit it. */
        android.graphics.Rect sourceSize() {
            if (mSrc != null) {
                return mSrc;
            }
            if (mView != null) {
                return new android.graphics.Rect(0, 0, mView.getWidth(), mView.getHeight());
            }
            long handle = mSurface.nativeHandle();
            long size = handle != 0 ? Subsurface.frameSize(handle) : 0;
            return new android.graphics.Rect(0, 0, (int) (size >>> 32), (int) size);
        }
        public android.graphics.Bitmap getDestinationBitmap() {
            return mDest;
        }
        public android.graphics.Rect getSourceRect() {
            return mSrc;
        }
        public static final class Builder {
            private Surface mSurface;
            private View mView;
            private android.graphics.Rect mSrc;
            private android.graphics.Bitmap mDest;

            Builder() {
            }
            public android.view.PixelCopy.Request build() {
                return new Request(mSurface, mView, mSrc, mDest);
            }
            public static android.view.PixelCopy.Request.Builder ofSurface(android.view.Surface p0) {
                if (p0 == null || !p0.isValid()) {
                    throw new IllegalArgumentException("Source must not be null & must be valid");
                }
                Builder b = new Builder();
                b.mSurface = p0;
                return b;
            }
            public static android.view.PixelCopy.Request.Builder ofSurface(android.view.SurfaceView p0) {
                return ofSurface(p0.getHolder().getSurface());
            }
            public static android.view.PixelCopy.Request.Builder ofWindow(android.view.Window p0) {
                Builder b = new Builder();
                b.mView = decorOf(p0);
                return b;
            }
            public static android.view.PixelCopy.Request.Builder ofWindow(android.view.View p0) {
                if (p0 == null || !p0.isAttachedToWindow()) {
                    throw new IllegalArgumentException("View must not be null & must be attached to window");
                }
                Builder b = new Builder();
                b.mView = p0.getRootView();
                return b;
            }
            public android.view.PixelCopy.Request.Builder setDestinationBitmap(android.graphics.Bitmap p0) {
                if (p0 != null) {
                    if (p0.getConfig() == android.graphics.Bitmap.Config.HARDWARE) {
                        throw new IllegalArgumentException("Bitmap must be mutable");
                    }
                    if (!p0.isMutable()) {
                        throw new IllegalArgumentException("Bitmap must be mutable");
                    }
                }
                mDest = p0;
                return this;
            }
            public android.view.PixelCopy.Request.Builder setSourceRect(android.graphics.Rect p0) {
                mSrc = p0 == null ? null : new android.graphics.Rect(p0);
                return this;
            }
        }
    }
    public static final class Result {
        private final int mStatus;
        private final android.graphics.Bitmap mBitmap;

        Result(int status, android.graphics.Bitmap bitmap) {
            mStatus = status;
            mBitmap = bitmap;
        }
        public android.graphics.Bitmap getBitmap() {
            if (mStatus != SUCCESS) {
                throw new IllegalStateException("Copy request didn't succeed, status = " + mStatus);
            }
            return mBitmap;
        }
        public int getStatus() {
            return mStatus;
        }
    }
}
