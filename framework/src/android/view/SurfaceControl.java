package android.view;

import android.graphics.Rect;

import java.util.ArrayList;

/**
 * A handle to a layer of the window composition (AOSP {@code SurfaceControl}): the layer tree
 * and its composition onto Wayland subsurfaces are {@link SurfaceLayers}'. A layer built here is
 * a buffer layer: {@code new Surface(control)} gives producers (lockCanvas, EGL, MediaCodec)
 * its surface, and {@link Transaction#setBuffer} shows a HardwareBuffer's pixels. Built without
 * a parent it is offscreen and shows nothing until a transaction reparents it under a shown
 * layer (a SurfaceView's {@link SurfaceView#getSurfaceControl}, or a window's root through
 * {@link AttachedSurfaceControl#buildReparentTransaction}).
 *
 * <p>Several handles may share a layer (parceled in process); {@link #release} drops this one.
 * A released layer stays on screen while it has a parent, as on Android; it goes for good
 * once every handle is released and it has none.
 *
 * <p>Parceled to another process, it is there a handle for native code only
 * ({@code ASurfaceControl_fromJava}): layers created under it show under this process's layer
 * ({@code droiduin.display.RemoteSurface}); a {@link Transaction} can't change it there.
 */
public final class SurfaceControl implements android.os.Parcelable {
    public static final int BUFFER_TRANSFORM_IDENTITY = 0;
    public static final int BUFFER_TRANSFORM_MIRROR_HORIZONTAL = 1;
    public static final int BUFFER_TRANSFORM_MIRROR_VERTICAL = 2;
    public static final int BUFFER_TRANSFORM_ROTATE_180 = 3;
    public static final int BUFFER_TRANSFORM_ROTATE_270 = 7;
    public static final int BUFFER_TRANSFORM_ROTATE_90 = 4;
    public static final android.os.Parcelable.Creator<android.view.SurfaceControl> CREATOR =
            new android.os.Parcelable.Creator<android.view.SurfaceControl>() {
                @Override
                public SurfaceControl createFromParcel(android.os.Parcel in) {
                    SurfaceControl sc = new SurfaceControl();
                    sc.readFromParcel(in);
                    return sc;
                }

                @Override
                public SurfaceControl[] newArray(int size) {
                    return new SurfaceControl[size];
                }
            };

    /** Layers parceled in this process, by token: a parcel carries the token. */
    private static final java.util.HashMap<Integer, java.lang.ref.WeakReference<SurfaceLayers.Layer>>
            sParceled = new java.util.HashMap<>();
    private static int sNextToken = 1;

    /** The layer; null for an empty handle (never read from a parcel) or once released. */
    SurfaceLayers.Layer mLayer;
    /** A layer of another process: its binder, and the native surface that reaches it. */
    private android.os.IBinder mRemote;
    private long mRemoteNative;

    SurfaceControl() {
    }

    /** A new handle on {@code layer}. */
    SurfaceControl(SurfaceLayers.Layer layer) {
        synchronized (SurfaceLayers.LOCK) {
            layer.refs++;
            mLayer = layer;
        }
    }

    /**
     * A reference to the native surface that native layers are put under ({@code
     * Subsurface.retain}): a SurfaceView layer's while it has one, a buffer layer's own; 0 for
     * a window's root layer or a released handle.
     */
    private long retainNative() {
        long handle;
        synchronized (SurfaceLayers.LOCK) {
            if (mRemoteNative != 0) {
                return droiduin.display.Subsurface.retain(mRemoteNative);
            }
            SurfaceLayers.Layer l = mLayer;
            if (l == null) {
                return 0;
            }
            if (l.kind == SurfaceLayers.VIEW) {
                // The view takes the layer off its parent before its surface goes.
                return l.parent != null ? droiduin.display.Subsurface.retain(l.handle) : 0;
            }
            handle = SurfaceLayers.retainContent(l);
        }
        SurfaceLayers.commit();
        return handle;
    }

    /**
     * For {@code ASurfaceControl_fromJava}: {@code out[0]} is a reference to {@code sc}'s native
     * surface, 0 if it has none; the result is a handle of its own on the layer, which the
     * native object releases.
     */
    static SurfaceControl forNative(SurfaceControl sc, long[] out) {
        out[0] = sc.retainNative();
        SurfaceControl own = new SurfaceControl();
        synchronized (SurfaceLayers.LOCK) {
            own.mLayer = sc.mLayer;
            if (own.mLayer != null) {
                own.mLayer.refs++;
            }
        }
        return own;
    }

    /** The layer, else the NullPointerException AOSP throws for a released handle. */
    SurfaceLayers.Layer layer() {
        SurfaceLayers.Layer l = mLayer;
        if (l == null && mRemote != null) {
            throw new UnsupportedOperationException(this + " is a layer of another process");
        }
        if (l == null) {
            throw new NullPointerException("Invalid " + this
                    + ", mNativeObject is null. Have you called release() already?");
        }
        return l;
    }

    public int describeContents() {
        return 0;
    }

    public boolean isValid() {
        return mLayer != null || mRemoteNative != 0;
    }

    public void readFromParcel(android.os.Parcel p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("Source must not be null");
        }
        int token = p0.readInt();
        android.os.IBinder binder = p0.readStrongBinder();
        SurfaceLayers.Layer layer;
        synchronized (sParceled) {
            java.lang.ref.WeakReference<SurfaceLayers.Layer> ref = sParceled.get(token);
            layer = ref != null ? ref.get() : null;
        }
        release();
        if (binder != null && !(binder instanceof droiduin.display.RemoteSurface.Host)) {
            long handle = droiduin.display.RemoteSurface.connect(binder);
            synchronized (SurfaceLayers.LOCK) {
                mRemote = binder;
                mRemoteNative = handle;
            }
        } else if (layer != null) {
            synchronized (SurfaceLayers.LOCK) {
                if (!layer.removed) {
                    layer.refs++;
                    mLayer = layer;
                }
            }
        }
    }

    public void release() {
        SurfaceLayers.Layer l;
        long remote;
        synchronized (SurfaceLayers.LOCK) {
            l = mLayer;
            mLayer = null;
            if (l != null) {
                SurfaceLayers.release(l);
            }
            remote = mRemoteNative;
            mRemoteNative = 0;
            mRemote = null;
        }
        droiduin.display.Subsurface.release(remote); // a call to its process: outside the lock
    }

    public void writeToParcel(android.os.Parcel p0, int p1) {
        SurfaceLayers.Layer l = mLayer;
        int token = 0;
        if (l != null) {
            synchronized (sParceled) {
                token = sNextToken++;
                sParceled.put(token, new java.lang.ref.WeakReference<>(l));
            }
        }
        p0.writeInt(token);
        // A layer of another process stays that one's: its binder is passed on.
        android.os.IBinder binder = mRemote;
        if (l != null) {
            SurfaceControl sc = new SurfaceControl(l);
            binder = new droiduin.display.RemoteSurface.Host(sc::retainNative, sc::release);
        }
        p0.writeStrongBinder(binder);
        if ((p1 & android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE) != 0) {
            release();
        }
    }

    @Override
    public String toString() {
        SurfaceLayers.Layer l = mLayer;
        return "Surface(name=" + (l != null ? l.name : "null") + ")/@0x"
                + Integer.toHexString(System.identityHashCode(this));
    }

    public static class Builder {
        private String mName;
        private int mWidth;
        private int mHeight;
        private int mFormat = android.graphics.PixelFormat.OPAQUE;
        private boolean mOpaque;
        private boolean mHidden;
        private SurfaceControl mParent;

        public Builder() {
        }

        public android.view.SurfaceControl build() {
            if (mWidth < 0 || mHeight < 0) {
                throw new IllegalStateException(
                        "width and height must be positive or unset");
            }
            SurfaceLayers.Layer l = new SurfaceLayers.Layer(SurfaceLayers.BUFFER,
                    mName != null ? mName : "");
            l.bufferWidth = mWidth;
            l.bufferHeight = mHeight;
            l.opaque = mOpaque || !android.graphics.PixelFormat.formatHasAlpha(mFormat);
            l.visible = !mHidden;
            SurfaceControl sc = new SurfaceControl(l);
            if (mParent != null) {
                SurfaceLayers.Layer parent = mParent.layer();
                synchronized (SurfaceLayers.LOCK) {
                    SurfaceLayers.attach(l, parent);
                }
                SurfaceLayers.commit();
            }
            return sc;
        }

        public android.view.SurfaceControl.Builder setBufferSize(int p0, int p1) {
            if (p0 < 0 || p1 < 0) {
                throw new IllegalArgumentException("width and height must be positive");
            }
            mWidth = p0;
            mHeight = p1;
            return this;
        }

        public android.view.SurfaceControl.Builder setFormat(int p0) {
            mFormat = p0;
            return this;
        }

        public android.view.SurfaceControl.Builder setHidden(boolean p0) {
            mHidden = p0;
            return this;
        }

        public android.view.SurfaceControl.Builder setName(String p0) {
            mName = p0;
            return this;
        }

        public android.view.SurfaceControl.Builder setOpaque(boolean p0) {
            mOpaque = p0;
            return this;
        }

        public android.view.SurfaceControl.Builder setParent(android.view.SurfaceControl p0) {
            if (p0 != null && !p0.isValid()) {
                throw new IllegalArgumentException("Parent SurfaceControl is invalid");
            }
            mParent = p0;
            return this;
        }
    }
    public static class JankData {
        public static final int JANK_APPLICATION = 2;
        public static final int JANK_COMPOSER = 1;
        public static final int JANK_NONE = 0;
        public static final int JANK_OTHER = 4;
        JankData() {
        }
        public long getActualAppFrameTimeNanos() {
            throw new droiduin.NotImplemented("android.view.SurfaceControl.JankData#getActualAppFrameTimeNanos()");
        }
        public int getJankType() {
            throw new droiduin.NotImplemented("android.view.SurfaceControl.JankData#getJankType()");
        }
        public long getScheduledAppFrameTimeNanos() {
            throw new droiduin.NotImplemented("android.view.SurfaceControl.JankData#getScheduledAppFrameTimeNanos()");
        }
        public long getVsyncId() {
            throw new droiduin.NotImplemented("android.view.SurfaceControl.JankData#getVsyncId()");
        }
    }
    public static interface OnJankDataListener {
        public void onJankDataAvailable(java.util.List<android.view.SurfaceControl.JankData> p0);
    }

    /** A jank data registration; no jank data is collected here, so none is ever delivered. */
    public static class OnJankDataListenerRegistration {
        OnJankDataListenerRegistration() {
        }
        public void flush() {
        }
        public void removeAfter(long p0) {
        }
    }

    /**
     * A set of layer changes applied together ({@link #apply}) on the main thread, in the
     * order transactions are applied, then composed into one window frame. Geometry, stacking,
     * visibility and alpha land atomically with that frame; buffers producers queue to a
     * layer's surface show as they come, as BLAST queues them on Android.
     */
    public static class Transaction implements java.io.Closeable, android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.view.SurfaceControl.Transaction> CREATOR = null;

        private final ArrayList<Runnable> mOps = new ArrayList<>();
        private final ArrayList<Runnable> mCommitted = new ArrayList<>();

        public Transaction() {
        }

        /** Records a change to {@code sc}'s layer. */
        private Transaction op(SurfaceControl sc, java.util.function.Consumer<SurfaceLayers.Layer> change) {
            final SurfaceLayers.Layer l = sc.layer();
            synchronized (mOps) {
                mOps.add(() -> {
                    change.accept(l);
                    SurfaceLayers.dirty(l);
                });
            }
            return this;
        }

        public android.view.SurfaceControl.Transaction addTransactionCommittedListener(java.util.concurrent.Executor p0, android.view.SurfaceControl.TransactionCommittedListener p1) {
            synchronized (mOps) {
                mCommitted.add(() -> p0.execute(p1::onTransactionCommitted));
            }
            return this;
        }
        public android.view.SurfaceControl.Transaction addTransactionCompletedListener(java.util.concurrent.Executor p0, java.util.function.Consumer<android.view.SurfaceControl.TransactionStats> p1) {
            synchronized (mOps) {
                mCommitted.add(() -> {
                    final TransactionStats stats = new TransactionStats(System.nanoTime());
                    p0.execute(() -> p1.accept(stats));
                });
            }
            return this;
        }

        /** Applies the changes on the main thread (now when called there) and composes them. */
        public void apply() {
            final Runnable[] ops;
            final Runnable[] committed;
            synchronized (mOps) {
                ops = mOps.toArray(new Runnable[0]);
                committed = mCommitted.toArray(new Runnable[0]);
                mOps.clear();
                mCommitted.clear();
            }
            SurfaceLayers.runOnMain(() -> {
                synchronized (SurfaceLayers.LOCK) {
                    for (Runnable op : ops) {
                        op.run();
                    }
                }
                SurfaceLayers.commit();
                for (Runnable r : committed) {
                    r.run();
                }
            });
        }

        public android.view.SurfaceControl.Transaction clearFrameRate(android.view.SurfaceControl p0) {
            p0.layer();
            return this;
        }
        @Deprecated public android.view.SurfaceControl.Transaction clearTrustedPresentationCallback(android.view.SurfaceControl p0) {
            return this;
        }
        public void close() {
            synchronized (mOps) {
                mOps.clear();
                mCommitted.clear();
            }
        }
        public int describeContents() {
            return 0;
        }
        public android.view.SurfaceControl.Transaction merge(android.view.SurfaceControl.Transaction p0) {
            if (p0 == null || p0 == this) {
                return this;
            }
            synchronized (p0.mOps) {
                synchronized (mOps) {
                    mOps.addAll(p0.mOps);
                    mCommitted.addAll(p0.mCommitted);
                }
                p0.mOps.clear();
                p0.mCommitted.clear();
            }
            return this;
        }
        public android.view.SurfaceControl.Transaction reparent(android.view.SurfaceControl p0, android.view.SurfaceControl p1) {
            final SurfaceLayers.Layer parent = p1 != null ? p1.layer() : null;
            return op(p0, l -> SurfaceLayers.attach(l, parent));
        }
        public android.view.SurfaceControl.Transaction setAlpha(android.view.SurfaceControl p0, float p1) {
            if (p1 < 0 || p1 > 1) {
                throw new IllegalArgumentException("alpha must be between 0 and 1");
            }
            return op(p0, l -> l.alpha = p1);
        }
        public android.view.SurfaceControl.Transaction setBuffer(android.view.SurfaceControl p0, android.hardware.HardwareBuffer p1) {
            return setBuffer(p0, p1, null, null);
        }
        public android.view.SurfaceControl.Transaction setBuffer(android.view.SurfaceControl p0, android.hardware.HardwareBuffer p1, android.hardware.SyncFence p2) {
            return setBuffer(p0, p1, p2, null);
        }

        /**
         * Shows {@code p1}'s pixels as the layer's content once applied (null clears it). The
         * pixels are copied, so the buffer is released ({@code p3}) as soon as they are.
         */
        public android.view.SurfaceControl.Transaction setBuffer(android.view.SurfaceControl p0, android.hardware.HardwareBuffer p1, android.hardware.SyncFence p2, java.util.function.Consumer<android.hardware.SyncFence> p3) {
            return op(p0, l -> {
                if (p2 != null) {
                    p2.awaitForever();
                }
                int w = p1 != null ? p1.getWidth() : Math.max(1, l.bufferWidth);
                int h = p1 != null ? p1.getHeight() : Math.max(1, l.bufferHeight);
                if (w != l.bufferWidth || h != l.bufferHeight) {
                    SurfaceLayers.setBufferSize(l, w, h);
                }
                if (l.bufferSurface == null) {
                    long handle = SurfaceLayers.retainContent(l);
                    if (handle == 0) {
                        return;
                    }
                    l.bufferSurface = Surface.forLayer(l, handle);
                }
                android.graphics.Canvas c = l.bufferSurface.lockCanvas(null);
                c.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR);
                if (p1 != null) {
                    android.graphics.Bitmap b = android.graphics.Bitmap.wrapHardwareBuffer(p1, null);
                    if (b != null) {
                        c.drawBitmap(b, 0, 0, null);
                    }
                }
                l.bufferSurface.unlockCanvasAndPost(c);
                if (p3 != null) {
                    p3.accept(new android.hardware.SyncFence((android.hardware.SyncFence) null));
                }
            });
        }
        public android.view.SurfaceControl.Transaction setBufferSize(android.view.SurfaceControl p0, int p1, int p2) {
            return op(p0, l -> SurfaceLayers.setBufferSize(l, p1, p2));
        }

        /** Kept for the API; buffers show untransformed (ponytail: wl_surface.set_buffer_transform). */
        public android.view.SurfaceControl.Transaction setBufferTransform(android.view.SurfaceControl p0, int p1) {
            p0.layer();
            return this;
        }
        public android.view.SurfaceControl.Transaction setContentPriority(android.view.SurfaceControl p0, int p1) {
            p0.layer();
            return this;
        }
        public android.view.SurfaceControl.Transaction setCrop(android.view.SurfaceControl p0, android.graphics.Rect p1) {
            final Rect crop = p1 == null || p1.isEmpty() ? null : new Rect(p1);
            if (p1 != null && (p1.width() < 0 || p1.height() < 0)) {
                throw new IllegalArgumentException("Crop " + p1 + " has invalid size");
            }
            return op(p0, l -> l.crop = crop);
        }
        public android.view.SurfaceControl.Transaction setDamageRegion(android.view.SurfaceControl p0, android.graphics.Region p1) {
            p0.layer();
            return this;
        }
        public android.view.SurfaceControl.Transaction setDataSpace(android.view.SurfaceControl p0, int p1) {
            p0.layer();
            return this;
        }
        public android.view.SurfaceControl.Transaction setDesiredHdrHeadroom(android.view.SurfaceControl p0, float p1) {
            p0.layer();
            return this;
        }
        public android.view.SurfaceControl.Transaction setDesiredPresentTimeNanos(long p0) {
            return this;
        }
        public android.view.SurfaceControl.Transaction setExtendedRangeBrightness(android.view.SurfaceControl p0, float p1, float p2) {
            p0.layer();
            return this;
        }
        public android.view.SurfaceControl.Transaction setFrameRate(android.view.SurfaceControl p0, float p1, int p2) {
            p0.layer();
            return this;
        }
        public android.view.SurfaceControl.Transaction setFrameRate(android.view.SurfaceControl p0, float p1, int p2, int p3) {
            p0.layer();
            return this;
        }
        public android.view.SurfaceControl.Transaction setFrameRate(android.view.SurfaceControl p0, android.view.Surface.FrameRateParams p1) {
            p0.layer();
            return this;
        }
        public android.view.SurfaceControl.Transaction setFrameTimeline(long p0) {
            return this;
        }

        /**
         * AOSP's: shows {@code p1} (the buffer when null) of the layer scaled into {@code p2}
         * (its own size when null) of the parent; the orientation is kept, not applied.
         */
        @Deprecated public android.view.SurfaceControl.Transaction setGeometry(android.view.SurfaceControl p0, android.graphics.Rect p1, android.graphics.Rect p2, int p3) {
            final Rect source = p1 == null || p1.isEmpty() ? null : new Rect(p1);
            final Rect dest = p2 == null || p2.isEmpty() ? null : new Rect(p2);
            return op(p0, l -> {
                l.crop = source;
                Rect src = source != null ? source
                        : new Rect(0, 0, Math.max(1, l.bufferWidth), Math.max(1, l.bufferHeight));
                Rect dst = dest != null ? dest : new Rect(0, 0, src.width(), src.height());
                l.scaleX = (float) dst.width() / src.width();
                l.scaleY = (float) dst.height() / src.height();
                l.x = dst.left - src.left * l.scaleX;
                l.y = dst.top - src.top * l.scaleY;
            });
        }
        public android.view.SurfaceControl.Transaction setLayer(android.view.SurfaceControl p0, int p1) {
            return op(p0, l -> l.z = p1);
        }
        public android.view.SurfaceControl.Transaction setLuts(android.view.SurfaceControl p0, android.hardware.DisplayLuts p1) {
            p0.layer();
            return this;
        }
        public android.view.SurfaceControl.Transaction setOpaque(android.view.SurfaceControl p0, boolean p1) {
            return op(p0, l -> l.opaque = p1);
        }
        public android.view.SurfaceControl.Transaction setPosition(android.view.SurfaceControl p0, float p1, float p2) {
            return op(p0, l -> {
                l.x = p1;
                l.y = p2;
            });
        }
        public android.view.SurfaceControl.Transaction setScale(android.view.SurfaceControl p0, float p1, float p2) {
            return op(p0, l -> {
                l.scaleX = p1;
                l.scaleY = p2;
            });
        }
        @Deprecated public android.view.SurfaceControl.Transaction setTrustedPresentationCallback(android.view.SurfaceControl p0, android.view.SurfaceControl.TrustedPresentationThresholds p1, java.util.concurrent.Executor p2, java.util.function.Consumer<java.lang.Boolean> p3) {
            throw new droiduin.NotImplemented("android.view.SurfaceControl.Transaction#setTrustedPresentationCallback(android.view.SurfaceControl,android.view.SurfaceControl.TrustedPresentationThresholds,java.util.concurrent.Executor,java.util.function.Consumer)");
        }
        public android.view.SurfaceControl.Transaction setVisibility(android.view.SurfaceControl p0, boolean p1) {
            return op(p0, l -> l.visible = p1);
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            throw new droiduin.NotImplemented("android.view.SurfaceControl.Transaction#writeToParcel(android.os.Parcel,int)");
        }
    }
    public static interface TransactionCommittedListener {
        public void onTransactionCommitted();
    }
    public static final class TransactionStats {
        private final long mLatchTime;

        TransactionStats() {
            this(System.nanoTime());
        }

        TransactionStats(long latchTime) {
            mLatchTime = latchTime;
        }
        public long getLatchTimeNanos() {
            return mLatchTime;
        }

        /** An invalid fence: it counts as signaled (presentation times aren't reported). */
        public android.hardware.SyncFence getPresentFence() {
            return new android.hardware.SyncFence((android.hardware.SyncFence) null);
        }
    }
    @Deprecated public static final class TrustedPresentationThresholds {
        @Deprecated public TrustedPresentationThresholds(float p0, float p1, int p2) {
        }
    }
}
