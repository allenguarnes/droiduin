/*
 * Copyright (C) 2006 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Derived from AOSP frameworks/base/core/java/android/view/SurfaceView.java @ android-15.0.0_r36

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
 * created at the first pre-draw once the view is attached and laid out (never while it is
 * being attached or told its window shows, as AOSP), moved and resized with it (the buffer is
 * the view's size, or {@link SurfaceHolder#setFixedSize}, scaled to the view's bounds in the
 * window after its and its ancestors' transforms, as hwui places it: CameraX's PreviewView
 * sizes the view to the camera resolution, then scales and moves it).
 *
 * <p>Its lifecycle is AOSP's {@code updateSurface}: with the default
 * {@link #setSurfaceLifecycle lifecycle} the surface exists while the view itself is
 * {@link #VISIBLE} and its window shows ({@code surfaceDestroyed} when either goes, which on
 * an Activity stop comes before {@code onStop}); with {@link #SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT}
 * while the view is attached and its window has a surface (an Activity stop destroys it after
 * {@code onStop}, when the window's surface goes). Everything else only hides it, keeping its
 * buffers and the {@link Surface} the app holds, without callbacks, as hwui does: an ancestor
 * not {@code VISIBLE}, a size of zero, an alpha of 0 (above the window; below it the hole is
 * punched with the view's alpha), and the view's own visibility under
 * {@code FOLLOWS_ATTACHMENT}. Callbacks run on the main thread: created, changed, then
 * redraw-needed (which GLSurfaceView answers by rendering a frame) on creation and resize,
 * redraw-needed alone when the alpha changes; destroyed before the native surface goes away.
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

    private static final Rect NO_CLIP = new Rect();

    private final ArrayList<SurfaceHolder.Callback> mCallbacks = new ArrayList<>();
    private final Surface mSurface = new Surface();
    private final Rect mSurfaceFrame = new Rect();
    /** The view's bounds in the window, transforms applied. */
    private final Rect mBounds = new Rect();
    private final RectF mMapped = new RectF();
    /** The view's visible rect in the window (cut by its ancestors); empty when none. */
    private final Rect mClip = new Rect();
    private final Rect mPlacedClip = new Rect();

    /** Native surface; 0 when there is none. */
    private long mNative;
    /**
     * The surface's layer, made when the app first asks ({@link #getSurfaceControl}) and
     * released with the surface; null otherwise.
     */
    private SurfaceControl mSurfaceControl;
    private ViewRoot mRoot;
    /** AOSP {@code mAttachedToWindow}. */
    private boolean mAttached;
    /**
     * AOSP {@code mHaveFrame}: the last pre-draw saw the view laid out to a nonzero size since
     * it was attached. Until then nothing changes the surface (none is created while the view
     * attaches, inside {@code onWindowVisibilityChanged}, or before layout); at a size of zero
     * an existing one is only hidden.
     */
    private boolean mHaveFrame;
    /** AOSP {@code mViewVisibility}: the view itself is VISIBLE (its ancestors don't count). */
    private boolean mViewVisibility;
    /**
     * AOSP {@code mWindowVisibility}: what {@code onWindowVisibilityChanged} said last, as
     * the window still shows while a detached view is told it went away.
     */
    private boolean mWindowVisibility;
    /** AOSP {@code mRequestedVisible}: the view and its window are visible. */
    private boolean mRequestedVisible;
    /** AOSP {@code mVisible}: {@link #mRequestedVisible} as the last update applied it. */
    private boolean mVisible;
    /**
     * The stopped window's own surface is gone (AOSP's {@code ViewRootImpl.mSurface} invalid):
     * set a message after the stop (once {@code onStop} ran, as AOSP's next traversal finds it)
     * or when attached to a stopped window, cleared when the window shows again.
     */
    private boolean mWindowSurfaceLost;
    private boolean mIsCreating;
    /** The app drew after creation (redraw-needed returned): punch the hole. */
    private boolean mDrawFinished;
    private boolean mInDraw;
    private boolean mZOnTop;
    private boolean mMediaOverlay;
    private int mFormat = PixelFormat.RGB_565;
    private int mRequestedWidth = -1;
    private int mRequestedHeight = -1;
    private int mRequestedSurfaceLifecycle = SURFACE_LIFECYCLE_DEFAULT;
    private int mSurfaceLifecycle = SURFACE_LIFECYCLE_DEFAULT;
    /** AOSP {@code mAlpha}: the view's alpha as the last update applied it. */
    private float mAlpha = 1f;

    /** What the native surface was last placed as. */
    private int mPlacedX;
    private int mPlacedY;
    private int mPlacedWidth = -1;
    private int mPlacedHeight = -1;
    private int mBufferWidth = -1;
    private int mBufferHeight = -1;
    private boolean mPlacedAbove;
    private boolean mPlacedOpaque;
    private float mPlacedAlpha = 1f;
    /** Placed hidden (unmapped, buffers kept): see {@link #hideSurface}. */
    private boolean mPlacedHidden;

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

    /** The stopped window's surface goes: AOSP's traversal after the stop finds it invalid. */
    private final Runnable mWindowSurfaceLostRunnable = new Runnable() {
        @Override
        public void run() {
            if (mAttached && mRoot != null && mRoot.isWindowStopped() && !mWindowSurfaceLost) {
                mWindowSurfaceLost = true;
                updateSurface();
            }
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

    private void updateRequestedVisibility() {
        mRequestedVisible = mViewVisibility && mWindowVisibility;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mRoot = mAttachInfo != null ? mAttachInfo.root : null;
        mWindowSurfaceLost = mRoot != null && mRoot.isWindowStopped();
        mViewVisibility = getVisibility() == VISIBLE;
        updateRequestedVisibility();
        mAttached = true;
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
        mRequestedVisible = false;
        updateSurface();
        // AOSP releases a surface hidden at a size of zero without telling the app (updateSurface
        // returns early without a frame); here the app is told, so it never leaks it.
        destroySurface();
        mHaveFrame = false;
        removeCallbacks(mWindowSurfaceLostRunnable);
        mRoot = null;
        super.onDetachedFromWindow();
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        mViewVisibility = visibility == VISIBLE;
        boolean requestedVisible = mWindowVisibility && mViewVisibility;
        if (requestedVisible != mRequestedVisible) {
            requestLayout(); // as AOSP: the transparent region changes with it
        }
        mRequestedVisible = requestedVisible;
        updateSurface();
    }

    @Override
    protected boolean onSetAlpha(int alpha) {
        // As AOSP: the view applies its alpha itself, to the hole below the window or to the
        // surface above it, so its render node has none and an alpha change records again.
        if (Math.round(mAlpha * 255) != alpha) {
            updateSurface();
        }
        return true;
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        mWindowVisibility = visibility == VISIBLE;
        updateRequestedVisibility();
        if (mWindowVisibility) {
            // AOSP: the window's surface comes back after the visibility dispatch (it is
            // invalid during it), so the surface is created at the pre-draw of this traversal.
            mWindowSurfaceLost = false;
            return;
        }
        updateSurface(); // destroyed now (default lifecycle): before onStop, before the detach
        if (mAttached && mRoot != null && mRoot.isWindowStopped() && !mWindowSurfaceLost) {
            post(mWindowSurfaceLostRunnable);
        }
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

    /**
     * Creates, places, resizes, hides or destroys the native surface to match the view
     * (AOSP {@code updateSurface}).
     */
    private void updateSurface() {
        if (!mHaveFrame) {
            hideSurface(); // hwui: a node laid out to nothing shows nothing
            return;
        }
        if (mRoot == null) {
            return;
        }
        if (mWindowSurfaceLost && mRoot.isWindowStopped()) {
            destroySurface(); // AOSP: the window's surface is invalid, whatever the lifecycle
            return;
        }
        final int width = getWidth();
        final int height = getHeight();
        final float alpha = getAlpha();
        final boolean visibleChanged = mVisible != mRequestedVisible;
        final boolean alphaChanged = mAlpha != alpha;
        mVisible = mRequestedVisible;
        mAlpha = alpha;
        mSurfaceLifecycle = mRequestedSurfaceLifecycle;
        final boolean respectVisibility =
                mSurfaceLifecycle != SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT;
        final boolean shouldExist = respectVisibility ? mVisible : mAttached;
        if (!shouldExist) {
            destroySurface();
            return;
        }
        windowBounds(mBounds);
        // Wayland doesn't clip a subsurface to its window (the window grows instead), nor to
        // the view's ancestors: the surface shows only this part.
        if (!getGlobalVisibleRect(mClip)) {
            mClip.setEmpty();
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
        // Above the window the surface takes the view's alpha; below it the hole does.
        final float placedAlpha = mZOnTop ? alpha : 1f;
        final int placedWidth = mBounds.width();
        final int placedHeight = mBounds.height();
        // hwui hides the surface of a node not drawn: an ancestor (or the view itself, when
        // that keeps the surface) not VISIBLE, or a window not showing.
        if (!isShown() || !mWindowVisibility || placedAlpha <= 0f) {
            mBufferWidth = bufferWidth; // placed below with this size
            mBufferHeight = bufferHeight;
            hideSurface();
        } else if (created || resized || mPlacedHidden || mBounds.left != mPlacedX
                || mBounds.top != mPlacedY || placedWidth != mPlacedWidth
                || placedHeight != mPlacedHeight || mZOnTop != mPlacedAbove
                || opaque != mPlacedOpaque || placedAlpha != mPlacedAlpha
                || !mClip.equals(mPlacedClip)) {
            Subsurface.place(mNative, mRoot, mBounds.left, mBounds.top, placedWidth,
                    placedHeight, bufferWidth, bufferHeight, mZOnTop, opaque, mClip,
                    placedAlpha);
            mPlacedHidden = false;
            mPlacedClip.set(mClip);
            mPlacedOpaque = opaque;
            mPlacedAlpha = placedAlpha;
            mPlacedX = mBounds.left;
            mPlacedY = mBounds.top;
            mPlacedWidth = placedWidth;
            mPlacedHeight = placedHeight;
            mPlacedAbove = mZOnTop;
            updateLayer();
        }
        final boolean changed = created || resized || (respectVisibility && visibleChanged);
        if (!changed && !alphaChanged) {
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
            if (changed) {
                for (SurfaceHolder.Callback c : callbacks) {
                    c.surfaceChanged(mSurfaceHolder, mFormat, bufferWidth, bufferHeight);
                }
            }
            for (SurfaceHolder.Callback c : callbacks) {
                if (c instanceof SurfaceHolder.Callback2) {
                    ((SurfaceHolder.Callback2) c).surfaceRedrawNeeded(mSurfaceHolder);
                }
            }
        } finally {
            mIsCreating = false;
        }
        if (mNative != 0) {
            // AOSP performDrawFinished, after every redraw-needed: the hole is punched again,
            // with the alpha the view has now.
            mDrawFinished = true;
            invalidate();
        }
    }

    /**
     * Unmaps the surface while it stays alive (its buffers, frame and the app's
     * {@link Surface} kept): placed fully clipped and transparent, which the compositor
     * unmaps and a headless snapshot skips. The next placement maps it again with its frame.
     */
    private void hideSurface() {
        if (mNative == 0 || mPlacedHidden || mRoot == null) {
            return;
        }
        Subsurface.place(mNative, mRoot, mPlacedX, mPlacedY, Math.max(mPlacedWidth, 1),
                Math.max(mPlacedHeight, 1), Math.max(mBufferWidth, 1),
                Math.max(mBufferHeight, 1), mZOnTop, mPlacedOpaque, NO_CLIP, 0f);
        mPlacedHidden = true;
        mPlacedClip.setEmpty();
        updateLayer();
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
        mAlpha = 1f; // AOSP releaseSurfaces
        mBufferWidth = mBufferHeight = -1;
        mPlacedWidth = mPlacedHeight = -1;
        mPlacedHidden = false;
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
            l.viewClip.set(mPlacedClip);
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
    /**
     * When the surface exists ({@link #SURFACE_LIFECYCLE_DEFAULT} and
     * {@link #SURFACE_LIFECYCLE_FOLLOWS_VISIBILITY}: while the view and its window are
     * visible; {@link #SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT}: while it is attached), applied at
     * once as AOSP does: a surface the new lifecycle wants is created, one it doesn't destroyed.
     */
    public void setSurfaceLifecycle(int lifecycleStrategy) {
        mRequestedSurfaceLifecycle = lifecycleStrategy;
        updateSurface();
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
