package android.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;

import droiduin.display.Subsurface;
import droiduin.view.ViewRoot;

import java.util.ArrayList;

/**
 * A view whose content is a separate surface (AOSP {@code SurfaceView}): a Wayland
 * subsurface of the window, placed at the view's rect, which an app thread fills through
 * {@link SurfaceHolder#lockCanvas} or EGL without going through the view tree.
 *
 * <p>The surface follows the view on every traversal (a pre-draw listener, as AOSP's): it is
 * created at the first pre-draw once the view is attached, shown and laid out (never while it
 * is being attached or told its window shows, as AOSP), moved and resized with it (the
 * buffer is the view's size, or {@link SurfaceHolder#setFixedSize}, scaled to the view's
 * bounds in the window after its and its ancestors' transforms, as hwui places it: CameraX's
 * PreviewView sizes the view to the camera resolution, then scales and moves it), and
 * destroyed when the view is hidden or detached, or its window's Activity stops (its window
 * covered or hidden: {@code surfaceDestroyed} before {@code onStop}; created again after it
 * restarts). Callbacks run on the main thread: created,
 * changed, then redraw-needed (which GLSurfaceView answers by rendering a frame) on creation
 * and resize; destroyed before the native surface goes away.
 *
 * <p>Stacking: by default the surface is below the window, which punches a transparent hole
 * at the view once the app has drawn (after redraw-needed); {@link #setZOrderOnTop} puts it
 * above the window. {@link #setZOrderMediaOverlay} keeps it below the window, as on Android
 * (it is above other SurfaceViews there; here the last-placed below-window surface is on top).
 *
 * <p>Without a display (headless) the surface is in memory: callbacks run and drawing works,
 * nothing is shown.
 */
public class SurfaceView extends View {
    public static final int SURFACE_LIFECYCLE_DEFAULT = 0;
    public static final int SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT = 2;
    public static final int SURFACE_LIFECYCLE_FOLLOWS_VISIBILITY = 1;

    private final ArrayList<SurfaceHolder.Callback> mCallbacks = new ArrayList<>();
    private final Surface mSurface = new Surface();
    private final Rect mSurfaceFrame = new Rect();
    /** The view's bounds in the window, transforms applied. */
    private final Rect mBounds = new Rect();
    private final RectF mMapped = new RectF();
    /** The view's visible rect in the window (cut by its ancestors); empty when none. */
    private final Rect mVisible = new Rect();
    private final Rect mPlacedVisible = new Rect();

    /** Native surface; 0 when there is none. */
    private long mNative;
    /**
     * The surface's layer, made when the app first asks ({@link #getSurfaceControl}) and
     * released with the surface; null otherwise.
     */
    private SurfaceControl mSurfaceControl;
    private ViewRoot mRoot;
    private boolean mAttached;
    /**
     * AOSP {@code mHaveFrame}: a pre-draw saw the view laid out since it was attached. No
     * surface before that, so none is created while the view attaches (inside
     * {@code onWindowVisibilityChanged}, before the app's own override runs) or before layout.
     */
    private boolean mHaveFrame;
    /**
     * AOSP {@code mWindowVisibility}: what {@code onWindowVisibilityChanged} said last, as
     * the window still shows while a detached view is told it went away.
     */
    private boolean mWindowVisible;
    private boolean mIsCreating;
    /** The app drew after creation (redraw-needed returned): punch the hole. */
    private boolean mDrawFinished;
    private boolean mInDraw;
    private boolean mZOnTop;
    private boolean mMediaOverlay;
    private int mFormat = PixelFormat.RGB_565;
    private int mRequestedWidth = -1;
    private int mRequestedHeight = -1;
    private int mSurfaceLifecycle = SURFACE_LIFECYCLE_DEFAULT;

    /** What the native surface was last placed as. */
    private int mPlacedX;
    private int mPlacedY;
    private int mPlacedWidth = -1;
    private int mPlacedHeight = -1;
    private int mBufferWidth = -1;
    private int mBufferHeight = -1;
    private boolean mPlacedAbove;
    private boolean mPlacedOpaque;

    private final ViewTreeObserver.OnPreDrawListener mDrawListener =
            new ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    mHaveFrame = getWidth() > 0 && getHeight() > 0;
                    updateSurface();
                    return true;
                }
            };

    private final ViewTreeObserver.OnScrollChangedListener mScrollListener =
            new ViewTreeObserver.OnScrollChangedListener() {
                @Override
                public void onScrollChanged() {
                    updateSurface();
                }
            };

    public SurfaceView(Context context) {
        this(context, null);
    }

    public SurfaceView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SurfaceView(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs, defStyleAttr, 0);
    }

    public SurfaceView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        setWillNotDraw(true);
    }

    public SurfaceHolder getHolder() {
        return mSurfaceHolder;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mAttached = true;
        mWindowVisible = true;
        mRoot = mAttachInfo != null ? mAttachInfo.root : null;
        if (mParent != null) {
            mParent.requestTransparentRegion(this); // as AOSP: the window shows through
        }
        ViewTreeObserver observer = getViewTreeObserver();
        observer.addOnPreDrawListener(mDrawListener);
        observer.addOnScrollChangedListener(mScrollListener);
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        ViewTreeObserver observer = getViewTreeObserver();
        observer.removeOnPreDrawListener(mDrawListener);
        observer.removeOnScrollChangedListener(mScrollListener);
        mAttached = false;
        destroySurface();
        mHaveFrame = false;
        mRoot = null;
        super.onDetachedFromWindow();
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        updateSurface();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        mWindowVisible = visibility == VISIBLE;
        if (!mWindowVisible) {
            updateSurface(); // destroyed now: before onStop, before the detach goes on
        }
        // Shown again: created at the pre-draw of the traversal telling it, once the whole
        // tree knows (AOSP: the window's surface comes back after the visibility dispatch).
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = mRequestedWidth >= 0
                ? resolveSizeAndState(mRequestedWidth, widthMeasureSpec, 0)
                : getDefaultSize(0, widthMeasureSpec);
        int height = mRequestedHeight >= 0
                ? resolveSizeAndState(mRequestedHeight, heightMeasureSpec, 0)
                : getDefaultSize(0, heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override
    public void draw(Canvas canvas) {
        punchHole(canvas);
        mInDraw = true;
        try {
            super.draw(canvas);
        } finally {
            mInDraw = false;
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (!mInDraw) {
            punchHole(canvas); // draw() is skipped for a view that will not draw
        }
        super.dispatchDraw(canvas);
    }

    /**
     * Clears the view's rect in the window so the surface below shows through, also from
     * inside a compositing layer (AOSP {@code clearSurfaceViewPort}).
     */
    private void punchHole(Canvas canvas) {
        if (mNative != 0 && mDrawFinished && !mZOnTop) {
            canvas.punchHole(0f, 0f, getWidth(), getHeight(), 0f, 0f, getAlpha());
        }
    }

    /** Creates, places, resizes or destroys the native surface to match the view. */
    private void updateSurface() {
        if (!mAttached || mRoot == null || (!mHaveFrame && mNative == 0)) {
            return;
        }
        final int width = getWidth();
        final int height = getHeight();
        if (!isShown() || !mWindowVisible || getWindowVisibility() != VISIBLE || width <= 0
                || height <= 0) {
            if (mSurfaceLifecycle != SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT) {
                destroySurface();
            }
            return;
        }
        windowBounds(mBounds);
        // Wayland doesn't clip a subsurface to its window (the window grows instead), nor to
        // the view's ancestors: the surface shows only this part.
        if (!getGlobalVisibleRect(mVisible)) {
            mVisible.setEmpty();
        }
        final int bufferWidth = mRequestedWidth > 0 ? mRequestedWidth : width;
        final int bufferHeight = mRequestedHeight > 0 ? mRequestedHeight : height;
        final boolean created = mNative == 0;
        final boolean resized = bufferWidth != mBufferWidth || bufferHeight != mBufferHeight;
        if (created) {
            mNative = Subsurface.create(mRoot, bufferWidth, bufferHeight);
            mSurface.setNative(Subsurface.retain(mNative), bufferWidth, bufferHeight);
            mDrawFinished = false;
        }
        // Android's surfaces are opaque unless the format has alpha (TRANSLUCENT, RGBA_8888).
        final boolean opaque = !PixelFormat.formatHasAlpha(mFormat);
        final int placedWidth = mBounds.width();
        final int placedHeight = mBounds.height();
        if (created || resized || mBounds.left != mPlacedX || mBounds.top != mPlacedY
                || placedWidth != mPlacedWidth || placedHeight != mPlacedHeight
                || mZOnTop != mPlacedAbove || opaque != mPlacedOpaque
                || !mVisible.equals(mPlacedVisible)) {
            Subsurface.place(mNative, mRoot, mBounds.left, mBounds.top, placedWidth,
                    placedHeight, bufferWidth, bufferHeight, mZOnTop, opaque, mVisible);
            mPlacedVisible.set(mVisible);
            mPlacedOpaque = opaque;
            mPlacedX = mBounds.left;
            mPlacedY = mBounds.top;
            mPlacedWidth = placedWidth;
            mPlacedHeight = placedHeight;
            mPlacedAbove = mZOnTop;
            updateLayer();
        }
        if (!created && !resized) {
            return;
        }
        mBufferWidth = bufferWidth;
        mBufferHeight = bufferHeight;
        mSurface.setSize(bufferWidth, bufferHeight);
        mSurfaceFrame.set(0, 0, bufferWidth, bufferHeight);
        SurfaceHolder.Callback[] callbacks = callbacks();
        mIsCreating = created;
        try {
            if (created) {
                for (SurfaceHolder.Callback c : callbacks) {
                    c.surfaceCreated(mSurfaceHolder);
                }
            }
            for (SurfaceHolder.Callback c : callbacks) {
                c.surfaceChanged(mSurfaceHolder, mFormat, bufferWidth, bufferHeight);
            }
            for (SurfaceHolder.Callback c : callbacks) {
                if (c instanceof SurfaceHolder.Callback2) {
                    ((SurfaceHolder.Callback2) c).surfaceRedrawNeeded(mSurfaceHolder);
                }
            }
        } finally {
            mIsCreating = false;
        }
        if (!mDrawFinished && mNative != 0) {
            mDrawFinished = true;
            invalidate();
        }
    }

    /**
     * The view's bounds in window coordinates through its own and every ancestor's transform
     * (hwui's SurfaceView position update): the mapped bounding rect, rounded when the
     * transforms only translate, rounded out otherwise.
     */
    private void windowBounds(Rect out) {
        final RectF r = mMapped;
        r.set(0, 0, getWidth(), getHeight());
        boolean translateOnly = true;
        View v = this;
        while (true) {
            if (!v.isTransformIdentity()) {
                v.getMatrix().mapRect(r);
                translateOnly &= v.getScaleX() == 1f && v.getScaleY() == 1f
                        && v.getRotation() == 0 && v.getRotationX() == 0 && v.getRotationY() == 0;
            }
            r.offset(v.mLeft, v.mTop);
            if (!(v.mParent instanceof View)) {
                break;
            }
            v = (View) v.mParent;
            r.offset(-v.mScrollX, -v.mScrollY);
        }
        if (translateOnly) {
            r.round(out);
        } else {
            r.roundOut(out);
        }
    }

    /** Tells the callbacks, then unmaps and drops the native surface. */
    private void destroySurface() {
        if (mNative == 0) {
            return;
        }
        for (SurfaceHolder.Callback c : callbacks()) {
            c.surfaceDestroyed(mSurfaceHolder);
        }
        if (mSurfaceControl != null) {
            // AOSP removes the layer: layers the app put under it go offscreen.
            SurfaceControl sc = mSurfaceControl;
            mSurfaceControl = null;
            synchronized (SurfaceLayers.LOCK) {
                SurfaceLayers.attach(sc.layer(), null);
            }
            sc.release();
            SurfaceLayers.commit();
        }
        long handle = mNative;
        mNative = 0;
        mDrawFinished = false;
        mBufferWidth = mBufferHeight = -1;
        mPlacedWidth = mPlacedHeight = -1;
        Subsurface.destroy(handle);
        mSurface.setNative(0, 1, 1);
        Subsurface.release(handle);
        invalidate();
    }

    private SurfaceHolder.Callback[] callbacks() {
        synchronized (mCallbacks) {
            return mCallbacks.toArray(new SurfaceHolder.Callback[0]);
        }
    }

    /** The center pixel (ARGB) of the last software frame (droiduin self-tests). */
    @droiduin.Internal
    public int probeCenterPixel() {
        return mNative != 0 ? Subsurface.probe(mNative) : 0;
    }

    /** Applies {@code p0} with the window's next frame. */
    public void applyTransactionToFrame(android.view.SurfaceControl.Transaction p0) {
        if (mRoot != null) {
            mRoot.applyTransactionOnDraw(p0);
        } else {
            p0.apply();
        }
    }
    public void clearChildSurfacePackage() {
        throw new droiduin.NotImplemented("android.view.SurfaceView#clearChildSurfacePackage()");
    }
    public android.view.SurfaceControlViewHost.SurfacePackage getChildSurfacePackage() {
        throw new droiduin.NotImplemented("android.view.SurfaceView#getChildSurfacePackage()");
    }
    public int getCompositionOrder() {
        return mZOnTop ? 1 : mMediaOverlay ? -1 : -2;
    }
    @Deprecated public android.os.IBinder getHostToken() {
        throw new droiduin.NotImplemented("android.view.SurfaceView#getHostToken()");
    }
    /**
     * The surface's layer, to parent layers to the view (they show above its content, or
     * below it with a negative z, clipped to the view): null while there is no surface, as
     * on Android (valid from surfaceCreated to surfaceDestroyed).
     */
    public android.view.SurfaceControl getSurfaceControl() {
        if (mNative == 0 || mRoot == null) {
            return null;
        }
        if (mSurfaceControl == null) {
            mSurfaceControl = new SurfaceControl(
                    SurfaceLayers.forView(this, mRoot, mNative, getCompositionOrder()));
            updateLayer();
        }
        return mSurfaceControl;
    }

    /** Moves the surface's layer (if any) with the surface and composes the window. */
    private void updateLayer() {
        if (mSurfaceControl == null) {
            return;
        }
        SurfaceLayers.Layer l = mSurfaceControl.layer();
        synchronized (SurfaceLayers.LOCK) {
            l.viewX = mPlacedX;
            l.viewY = mPlacedY;
            l.viewClip.set(mPlacedVisible);
            l.z = getCompositionOrder();
            SurfaceLayers.dirty(l);
        }
        SurfaceLayers.composeInTraversal(mRoot);
    }
    public void setChildSurfacePackage(android.view.SurfaceControlViewHost.SurfacePackage p0) {
        throw new droiduin.NotImplemented("android.view.SurfaceView#setChildSurfacePackage(android.view.SurfaceControlViewHost.SurfacePackage)");
    }
    public void setCompositionOrder(int order) {
        mZOnTop = order > 0;
        mMediaOverlay = order == -1;
        invalidate();
    }
    public void setDesiredHdrHeadroom(float p0) {
    }
    public void setSecure(boolean p0) {
    }
    public void setSurfaceLifecycle(int lifecycleStrategy) {
        mSurfaceLifecycle = lifecycleStrategy;
    }
    public void setZOrderMediaOverlay(boolean isMediaOverlay) {
        mMediaOverlay = isMediaOverlay;
    }
    public void setZOrderOnTop(boolean onTop) {
        if (onTop != mZOnTop) {
            mZOnTop = onTop;
            invalidate();
        }
    }

    private final SurfaceHolder mSurfaceHolder = new SurfaceHolder() {
        @Override
        public boolean isCreating() {
            return mIsCreating;
        }

        @Override
        public void addCallback(Callback callback) {
            synchronized (mCallbacks) {
                if (!mCallbacks.contains(callback)) {
                    mCallbacks.add(callback);
                }
            }
        }

        @Override
        public void removeCallback(Callback callback) {
            synchronized (mCallbacks) {
                mCallbacks.remove(callback);
            }
        }

        @Override
        public void setFixedSize(int width, int height) {
            if (mRequestedWidth != width || mRequestedHeight != height) {
                mRequestedWidth = width;
                mRequestedHeight = height;
                requestLayout();
                invalidate();
            }
        }

        @Override
        public void setSizeFromLayout() {
            if (mRequestedWidth != -1 || mRequestedHeight != -1) {
                mRequestedWidth = mRequestedHeight = -1;
                requestLayout();
                invalidate();
            }
        }

        @Override
        public void setFormat(int format) {
            mFormat = format == PixelFormat.OPAQUE ? PixelFormat.RGB_565 : format;
            invalidate(); // the next draw re-places the surface with its opacity
        }

        @Deprecated
        @Override
        public void setType(int type) {
        }

        @Override
        public void setKeepScreenOn(boolean screenOn) {
            SurfaceView.this.setKeepScreenOn(screenOn);
        }

        @Override
        public Canvas lockCanvas() {
            return lockCanvas(null);
        }

        @Override
        public Canvas lockCanvas(Rect inOutDirty) {
            try {
                return mSurface.isValid() ? mSurface.lockCanvas(inOutDirty) : null;
            } catch (IllegalStateException e) {
                return null; // destroyed meanwhile
            }
        }

        @Override
        public Canvas lockHardwareCanvas() {
            return lockCanvas(null);
        }

        @Override
        public void unlockCanvasAndPost(Canvas canvas) {
            mSurface.unlockCanvasAndPost(canvas);
        }

        @Override
        public Surface getSurface() {
            return mSurface;
        }

        @Override
        public Rect getSurfaceFrame() {
            return mSurfaceFrame;
        }
    };
}
