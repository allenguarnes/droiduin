package android.view;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;

import droiduin.display.Subsurface;

/**
 * Shows a {@link SurfaceTexture}'s frames as part of the view tree, so the view's transform,
 * alpha and clips apply (unlike SurfaceView's separate surface). As on Android, the
 * SurfaceTexture is made on the first draw once the view has a size, and the listener's
 * {@code onSurfaceTextureAvailable} runs then.
 *
 * <p>Frames come back to the CPU: each new frame is copied from the SurfaceTexture's native
 * surface (an EGL frame was read back there at swap) into a Bitmap on the next draw, which
 * the window then draws (uploads, on a GPU renderer) like any bitmap, scaled to the view's
 * size and transformed by {@link #setTransform}. Opaque views (the default) draw the frame
 * without its alpha.
 */
public class TextureView extends View {
    private SurfaceTexture mSurface;
    /** The app supplied {@link #mSurface} with {@link #setSurfaceTexture}. */
    private boolean mUpdateSurface;
    private SurfaceTextureListener mListener;
    private boolean mOpaque = true;
    private final Matrix mMatrix = new Matrix();
    /** A frame came since the last draw latched one. */
    private volatile boolean mUpdateLayer;
    /** The latest frame, sized like it; null until the first. */
    private Bitmap mFrame;
    private Surface mCanvasSurface;
    private final Rect mDst = new Rect();
    private final Paint mPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    private final SurfaceTexture.OnFrameAvailableListener mUpdateListener =
            new SurfaceTexture.OnFrameAvailableListener() {
                @Override
                public void onFrameAvailable(SurfaceTexture surfaceTexture) {
                    mUpdateLayer = true;
                    invalidate();
                }
            };

    public TextureView(android.content.Context context) {
        super(context);
    }

    public TextureView(android.content.Context context, android.util.AttributeSet attrs) {
        super(context, attrs);
    }

    public TextureView(android.content.Context context, android.util.AttributeSet attrs,
            int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public TextureView(android.content.Context context, android.util.AttributeSet attrs,
            int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    @Override
    public boolean isOpaque() {
        return mOpaque;
    }

    public void setOpaque(boolean opaque) {
        if (opaque != mOpaque) {
            mOpaque = opaque;
            mUpdateLayer = true; // re-copy the frame with or without its alpha
            invalidate();
        }
    }

    @Override
    void dispatchDetachedFromWindow() {
        releaseSurfaceTexture();
        super.dispatchDetachedFromWindow();
    }

    /** AOSP {@code releaseSurfaceTexture}: the listener decides whether it is released. */
    private void releaseSurfaceTexture() {
        if (mSurface == null) {
            return;
        }
        boolean shouldRelease = true;
        if (mListener != null) {
            shouldRelease = mListener.onSurfaceTextureDestroyed(mSurface);
        }
        mSurface.setOnFrameAvailableListener(null);
        mSurface.setDrawnByView(false);
        if (mCanvasSurface != null) {
            mCanvasSurface.release();
            mCanvasSurface = null;
        }
        if (shouldRelease) {
            mSurface.release();
        }
        mSurface = null;
        mUpdateSurface = false;
        dropFrame();
    }

    /**
     * Lets go of the frame shown: its image may be a decoder's picture, which the decoder
     * gets back once nothing draws it.
     */
    private void dropFrame() {
        if (mFrame != null) {
            mFrame.recycle();
            mFrame = null;
        }
    }

    /** TextureView draws no background (AOSP throws for one). */
    @Override
    @Deprecated
    public void setBackgroundDrawable(android.graphics.drawable.Drawable background) {
        if (background != null) {
            throw new UnsupportedOperationException(
                    "TextureView doesn't support displaying a background drawable");
        }
    }

    /** Draws the latest frame, scaled to the view and transformed (no background). */
    @Override
    public final void draw(Canvas canvas) {
        mPrivateFlags |= PFLAG_DRAWN;
        if (ensureSurface()) {
            applyUpdate();
        }
        final Bitmap frame = mFrame;
        if (frame == null) {
            return;
        }
        final int save = canvas.save();
        if (!mMatrix.isIdentity()) {
            canvas.concat(mMatrix);
        }
        mDst.set(0, 0, getWidth(), getHeight());
        canvas.drawBitmap(frame, null, mDst, mPaint);
        canvas.restoreToCount(save);
    }

    @Override
    protected final void onDraw(Canvas canvas) {
    }

    /**
     * Makes the SurfaceTexture once attached with a size (AOSP {@code getTextureLayer});
     * false if there is none.
     */
    private boolean ensureSurface() {
        final int w = getWidth();
        final int h = getHeight();
        if (mAttachInfo == null || w <= 0 || h <= 0) {
            return mSurface != null;
        }
        if (mSurface == null) {
            mSurface = new SurfaceTexture(false);
            mSurface.setDefaultBufferSize(w, h);
            mSurface.setOnFrameAvailableListener(mUpdateListener, mAttachInfo.handler);
            mSurface.setDrawnByView(true);
            if (mListener != null) {
                mListener.onSurfaceTextureAvailable(mSurface, w, h);
            }
        } else if (mUpdateSurface) {
            mUpdateSurface = false;
            mSurface.setOnFrameAvailableListener(mUpdateListener, mAttachInfo.handler);
            mSurface.setDrawnByView(true);
            mUpdateLayer = true;
        }
        return true;
    }

    /** Shows a new frame through {@link #mFrame} (AOSP {@code applyUpdate}). */
    private void applyUpdate() {
        if (!mUpdateLayer) {
            return;
        }
        mUpdateLayer = false;
        final long handle = mSurface.nativeHandle();
        final long size = Subsurface.frameSize(handle);
        if (size == 0) {
            return;
        }
        final int fw = (int) (size >>> 32);
        final int fh = (int) size;
        Bitmap frame = mFrame;
        if (frame == null || frame.getWidth() != fw || frame.getHeight() != fh) {
            // Drawn from the frames' images only: its own pixels are never touched.
            long bitmap = Subsurface.frameBitmap(fw, fh);
            if (bitmap == 0) {
                return;
            }
            frame = Bitmap.fromDecode(bitmap, new int[] {fw, fh, 0, 0}, false,
                    Bitmap.defaultDensity());
        }
        if (Subsurface.showFrame(handle, frame.nativeHandle(), mOpaque) < 0) {
            mUpdateLayer = true; // resized under us; try again on the next draw
            invalidate();
            return;
        }
        if (mFrame != frame) {
            dropFrame();
            mFrame = frame;
        }
        if (mListener != null) {
            mListener.onSurfaceTextureUpdated(mSurface);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (mSurface != null) {
            mSurface.setDefaultBufferSize(w, h);
            mUpdateLayer = true;
            if (mListener != null) {
                mListener.onSurfaceTextureSizeChanged(mSurface, w, h);
            }
        }
    }

    public Bitmap getBitmap() {
        return getBitmap(getWidth(), getHeight());
    }

    public Bitmap getBitmap(int width, int height) {
        if (isAvailable() && width > 0 && height > 0) {
            return getBitmap(Bitmap.createBitmap(getResources().getDisplayMetrics(), width,
                    height, Bitmap.Config.ARGB_8888));
        }
        return null;
    }

    /** The latest frame scaled into {@code bitmap} (no transform), as AOSP's layer copy. */
    public Bitmap getBitmap(Bitmap bitmap) {
        if (bitmap != null && isAvailable()) {
            mUpdateLayer = true;
            applyUpdate();
            if (mFrame != null) {
                Canvas c = new Canvas(bitmap);
                c.drawBitmap(mFrame, null, new Rect(0, 0, bitmap.getWidth(),
                        bitmap.getHeight()), mPaint);
            }
        }
        return bitmap;
    }

    public boolean isAvailable() {
        return mSurface != null;
    }

    /**
     * A canvas into the SurfaceTexture's next frame, or null if it is not available yet
     * (or already locked).
     */
    public Canvas lockCanvas() {
        return lockCanvas(null);
    }

    public Canvas lockCanvas(Rect dirty) {
        if (!isAvailable()) {
            return null;
        }
        if (mCanvasSurface == null) {
            mCanvasSurface = new Surface(mSurface);
        }
        try {
            return mCanvasSurface.lockCanvas(dirty);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return null;
        }
    }

    public void unlockCanvasAndPost(Canvas canvas) {
        if (mCanvasSurface != null) {
            mCanvasSurface.unlockCanvasAndPost(canvas);
        }
    }

    public SurfaceTexture getSurfaceTexture() {
        return mSurface;
    }

    /** Shows {@code surfaceTexture} instead (the previous one is released, as AOSP). */
    public void setSurfaceTexture(SurfaceTexture surfaceTexture) {
        if (surfaceTexture == null) {
            throw new NullPointerException("surfaceTexture must not be null");
        }
        if (surfaceTexture == mSurface) {
            throw new IllegalArgumentException("Trying to setSurfaceTexture to "
                    + "the same SurfaceTexture that's already set.");
        }
        if (surfaceTexture.isReleased()) {
            throw new IllegalArgumentException("Cannot setSurfaceTexture to a "
                    + "released SurfaceTexture");
        }
        if (mSurface != null) {
            if (mCanvasSurface != null) {
                mCanvasSurface.release();
                mCanvasSurface = null;
            }
            mSurface.release();
        }
        mSurface = surfaceTexture;
        dropFrame();
        mUpdateSurface = true;
        invalidate();
    }

    public SurfaceTextureListener getSurfaceTextureListener() {
        return mListener;
    }

    public void setSurfaceTextureListener(SurfaceTextureListener listener) {
        mListener = listener;
    }

    /** {@code transform} maps the frame (scaled to the view) within the view. */
    public void setTransform(Matrix transform) {
        mMatrix.set(transform);
        invalidate();
    }

    public Matrix getTransform(Matrix transform) {
        if (transform == null) {
            transform = new Matrix();
        }
        transform.set(mMatrix);
        return transform;
    }

    public static interface SurfaceTextureListener {
        public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height);

        public boolean onSurfaceTextureDestroyed(SurfaceTexture surface);

        public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height);

        public void onSurfaceTextureUpdated(SurfaceTexture surface);
    }
}
