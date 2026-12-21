package android.view;

import android.graphics.Canvas;
import android.graphics.Rect;

import droiduin.Internal;
import droiduin.display.RemoteSurface;
import droiduin.display.Subsurface;
import droiduin.graphics.DisplayList;

/**
 * A buffer producer for a SurfaceView or a SurfaceControl buffer layer
 * ({@code droiduin.display.Subsurface} natively: a Wayland subsurface, or memory when
 * headless). Software drawing records into a
 * {@link DisplayList} between {@link #lockCanvas} and {@link #unlockCanvasAndPost}, which
 * replays it into the surface's next buffer and commits it on the calling thread; EGL window
 * surfaces use the same native surface. Any thread may draw; the SurfaceView swaps the native
 * surface in and out on the main thread without waiting for a draw in progress (that draw
 * holds its own reference and lands on an unmapped surface).
 *
 * <p>A Surface parcels as its producer, a binder. Read in the same process it is the same
 * native surface; read in another process ({@code droiduin.display.RemoteSurface}) it is a
 * native surface of that process whose frames (canvases, {@code ANativeWindow}s, EGL window
 * surfaces) go over the binder to this one's, at its size, until it is destroyed.
 */
public class Surface implements android.os.Parcelable {
    public static final int CHANGE_FRAME_RATE_ALWAYS = 1;
    public static final int CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS = 0;
    /** As AOSP's: a surface read from the parcel, or null (logged) when that fails. */
    public static final android.os.Parcelable.Creator<android.view.Surface> CREATOR =
            new android.os.Parcelable.Creator<android.view.Surface>() {
        @Override
        public Surface createFromParcel(android.os.Parcel source) {
            try {
                Surface s = new Surface();
                s.readFromParcel(source);
                return s;
            } catch (Exception e) {
                android.util.Log.e("Surface", "Exception creating surface from parcel", e);
                return null;
            }
        }

        @Override
        public Surface[] newArray(int size) {
            return new Surface[size];
        }
    };
    public static final int FRAME_RATE_COMPATIBILITY_DEFAULT = 0;
    public static final int FRAME_RATE_COMPATIBILITY_FIXED_SOURCE = 1;
    public static final int FRAME_RATE_COMPATIBILITY_GTE = 2;
    public static final int ROTATION_0 = 0;
    public static final int ROTATION_180 = 2;
    public static final int ROTATION_270 = 3;
    public static final int ROTATION_90 = 1;

    private final Object mLock = new Object();
    /** Native subsurface handle; 0 while invalid. */
    private long mNative;
    private int mWidth = 1;
    private int mHeight = 1;
    private final DisplayList mList = new DisplayList();
    private Canvas mLockedCanvas;
    private final Rect mDirty = new Rect();
    /** The SurfaceTexture this surface produces for, else null; its buffer size wins. */
    private android.graphics.SurfaceTexture mTexture;
    /** The SurfaceControl layer this surface produces for, else null; its buffer size wins. */
    private SurfaceLayers.Layer mLayer;
    /** The in-process consumer (an ImageReader) this surface feeds, else null. */
    private Object mConsumer;
    private boolean mReleased;
    /** The producer binder of the Surface in another process this one draws to, else null. */
    private android.os.IBinder mRemote;

    /** An invalid surface; its SurfaceView gives it a native surface when it is created. */
    Surface() {
    }

    /**
     * A producer for {@code p0}'s buffer layer: frames go to its surface, at its buffer size,
     * and show wherever the layer is composed.
     */
    public Surface(android.view.SurfaceControl p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("from must not be null");
        }
        SurfaceLayers.Layer layer = p0.layer();
        long handle;
        synchronized (SurfaceLayers.LOCK) {
            handle = SurfaceLayers.retainContent(layer);
        }
        mLayer = layer;
        setNative(handle, layer.bufferWidth, layer.bufferHeight);
    }

    /** A producer for buffer layer {@code layer}, on its surface reference {@code handle}. */
    static Surface forLayer(SurfaceLayers.Layer layer, long handle) {
        Surface s = new Surface();
        s.mLayer = layer;
        s.setNative(handle, layer.bufferWidth, layer.bufferHeight);
        return s;
    }
    /**
     * A producer for {@code surfaceTexture} (a TextureView's): software frames and EGL window
     * surfaces go to its native surface, at its default buffer size.
     */
    public Surface(android.graphics.SurfaceTexture surfaceTexture) {
        if (surfaceTexture == null) {
            throw new IllegalArgumentException("surfaceTexture must not be null");
        }
        mTexture = surfaceTexture;
        long handle = surfaceTexture.nativeHandle();
        if (handle != 0) {
            setNative(Subsurface.retain(handle), surfaceTexture.bufferWidth(),
                    surfaceTexture.bufferHeight());
        }
    }

    /**
     * Replaces the native surface (0: none) and its buffer size; the old one's reference is
     * dropped. Main thread.
     */
    void setNative(long handle, int width, int height) {
        long old;
        synchronized (mLock) {
            old = mNative;
            mNative = handle;
            mWidth = Math.max(1, width);
            mHeight = Math.max(1, height);
        }
        if (old != 0 && old != handle) {
            Subsurface.release(old);
        }
    }

    /** New buffer size of the same native surface. */
    void setSize(int width, int height) {
        synchronized (mLock) {
            mWidth = Math.max(1, width);
            mHeight = Math.max(1, height);
        }
    }

    /** The native surface handle, 0 while invalid (for EGL window surfaces). */
    @Internal
    public long nativeHandle() {
        synchronized (mLock) {
            return mNative;
        }
    }

    /**
     * A reference to the native surface ({@code Subsurface.retain}), 0 while invalid; the
     * caller releases it. For producers drawing natively (MediaCodec output).
     */
    @Internal
    public long retainNative() {
        synchronized (mLock) {
            return mNative != 0 ? Subsurface.retain(mNative) : 0;
        }
    }

    public void clearFrameRate() {
    }
    public int describeContents() {
        return 0;
    }
    public boolean isValid() {
        synchronized (mLock) {
            return mNative != 0 || (mConsumer != null && !mReleased);
        }
    }

    /**
     * A surface whose frames go to {@code consumer} in this process (an ImageReader's, which
     * the camera fills directly) rather than to a native surface.
     */
    @Internal
    public static Surface forConsumer(Object consumer, int width, int height) {
        Surface s = new Surface();
        s.mConsumer = consumer;
        s.mWidth = Math.max(1, width);
        s.mHeight = Math.max(1, height);
        return s;
    }

    /**
     * A surface for {@code consumer} (an ImageReader's) whose producers draw through
     * {@code texture}: EGL window surfaces and canvases work on it, as on a SurfaceTexture's.
     */
    @Internal
    public static Surface forConsumer(Object consumer, android.graphics.SurfaceTexture texture) {
        Surface s = new Surface(texture);
        s.mConsumer = consumer;
        return s;
    }

    /**
     * Called natively ({@code ANativeWindow_toSurface}): a producer for native surface
     * {@code handle} (the caller's reference), {@code texture}'s when it is an
     * {@code AImageReader}'s.
     */
    static Surface forWindow(long handle, android.graphics.SurfaceTexture texture, int width,
            int height) {
        if (texture != null) {
            return new Surface(texture);
        }
        Surface s = new Surface();
        s.setNative(Subsurface.retain(handle), width, height);
        return s;
    }

    /**
     * Called natively ({@code AImageReader_new}): the texture producers of native reader
     * {@code reader} draw through, each frame reported to it on the producing thread.
     */
    static android.graphics.SurfaceTexture readerTexture(long reader, int width, int height) {
        android.graphics.SurfaceTexture st = new android.graphics.SurfaceTexture(false);
        st.setDefaultBufferSize(width, height);
        st.setFrameSink(timestampNs -> nReaderFrame(reader, timestampNs));
        return st;
    }

    /** Bound by {@code ndk/shim/media/image_reader.rs} as it makes a reader. */
    private static native void nReaderFrame(long reader, long timestampNs);

    /** The consumer of a {@link #forConsumer} surface, null once released or for others. */
    @Internal
    public Object consumer() {
        synchronized (mLock) {
            return mReleased ? null : mConsumer;
        }
    }

    /** The SurfaceTexture this surface produces for, else null. */
    @Internal
    public android.graphics.SurfaceTexture texture() {
        return mTexture;
    }
    /** The size producers draw at: the SurfaceTexture's, the view's or the consumer's. */
    @Internal
    public android.util.Size bufferSize() {
        synchronized (mLock) {
            if (mTexture != null) {
                return new android.util.Size(Math.max(1, mTexture.bufferWidth()),
                        Math.max(1, mTexture.bufferHeight()));
            }
            if (mLayer != null) {
                return new android.util.Size(Math.max(1, mLayer.bufferWidth),
                        Math.max(1, mLayer.bufferHeight));
            }
            return new android.util.Size(mWidth, mHeight);
        }
    }

    /**
     * A canvas for the next frame, clipped to {@code inOutDirty} when given. Pixels outside
     * the dirty rect keep the previous frame; with no dirty rect, the whole frame must be
     * drawn.
     */
    public android.graphics.Canvas lockCanvas(android.graphics.Rect inOutDirty) throws java.lang.IllegalArgumentException, android.view.Surface.OutOfResourcesException {
        synchronized (mLock) {
            if (mNative == 0) {
                throw new IllegalStateException("Surface has already been released.");
            }
            if (mLockedCanvas != null) {
                throw new IllegalArgumentException("Surface was already locked");
            }
            if (mRemote != null) {
                long size = RemoteSurface.refresh(mNative);
                if (size == 0) {
                    throw new IllegalArgumentException("Surface was abandoned");
                }
                mWidth = (int) (size >>> 32);
                mHeight = (int) size;
            } else if (mTexture != null) {
                mWidth = Math.max(1, mTexture.bufferWidth());
                mHeight = Math.max(1, mTexture.bufferHeight());
            } else if (mLayer != null) {
                mWidth = Math.max(1, mLayer.bufferWidth);
                mHeight = Math.max(1, mLayer.bufferHeight);
            }
            Canvas c = mList.beginRecording(mWidth, mHeight);
            if (inOutDirty != null && !inOutDirty.isEmpty()
                    && mDirty.setIntersect(inOutDirty, new Rect(0, 0, mWidth, mHeight))) {
                inOutDirty.set(mDirty);
                c.clipRect(mDirty);
            } else {
                mDirty.setEmpty();
                if (inOutDirty != null) {
                    inOutDirty.set(0, 0, mWidth, mHeight);
                }
            }
            mLockedCanvas = c;
            return c;
        }
    }
    public android.graphics.Canvas lockHardwareCanvas() {
        return lockCanvas(null);
    }
    /**
     * Becomes a producer for the surface {@link #writeToParcel} wrote, as AOSP's surface
     * takes the parceled buffer producer: in the same process the same native surface, buffer
     * size and consumer; in another process a native surface that sends its frames to that
     * one ({@code RemoteSurface}).
     */
    public void readFromParcel(android.os.Parcel p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("source must not be null");
        }
        p0.readString(); // name
        p0.readInt(); // single-buffered
        android.os.IBinder producer = p0.readStrongBinder();
        Surface from = producer instanceof Producer p ? p.mSurface : null;
        long handle = 0;
        int width = 1;
        int height = 1;
        android.os.IBinder remote = null;
        if (from != null) {
            synchronized (from.mLock) {
                handle = from.mNative != 0 ? Subsurface.retain(from.mNative) : 0;
                width = from.mWidth;
                height = from.mHeight;
                mTexture = from.mTexture;
                mLayer = from.mLayer;
                mConsumer = from.mConsumer;
                mReleased = from.mReleased;
                remote = from.mRemote;
            }
        } else if (producer != null) {
            remote = producer;
            handle = RemoteSurface.connect(producer);
            long size = RemoteSurface.refresh(handle);
            width = (int) (size >>> 32);
            height = (int) size;
        }
        synchronized (mLock) {
            mRemote = remote;
        }
        setNative(handle, width, height);
    }

    /**
     * What a parcel carries for a surface: its producer, a binder (AOSP's
     * IGraphicBufferProducer). Another process's surface posts its frames through it.
     */
    private static final class Producer extends android.os.Binder {
        final Surface mSurface;
        private final RemoteSurface.Consumer mConsumer = new RemoteSurface.Consumer();

        Producer(Surface surface) {
            mSurface = surface;
        }

        @Override
        protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply,
                int flags) throws android.os.RemoteException {
            // The Surface's native surface as it is now, held for the call.
            long handle = mSurface.retainNative();
            try {
                if (mConsumer.onTransact(code, data, reply, handle)) {
                    return true;
                }
            } finally {
                Subsurface.release(handle);
            }
            return super.onTransact(code, data, reply, flags);
        }
    }
    public void release() {
        synchronized (mLock) {
            mReleased = true;
            mRemote = null;
        }
        setNative(0, mWidth, mHeight);
    }
    public void setFrameRate(android.view.Surface.FrameRateParams p0) {
    }
    public void setFrameRate(float p0, int p1, int p2) {
    }
    public void setFrameRate(float p0, int p1) {
    }
    @Deprecated public void unlockCanvas(android.graphics.Canvas canvas) {
        unlockCanvasAndPost(canvas);
    }

    /** Replays the frame drawn into {@code canvas} into the surface and shows it. */
    public void unlockCanvasAndPost(android.graphics.Canvas canvas) {
        long picture;
        long handle;
        int l, t, r, b;
        synchronized (mLock) {
            if (canvas == null || canvas != mLockedCanvas) {
                throw new IllegalArgumentException("canvas object must be the same instance that "
                        + "was previously returned by lockCanvas");
            }
            mLockedCanvas = null;
            mList.endRecording();
            picture = mList.recordPicture();
            handle = mNative != 0 ? Subsurface.retain(mNative) : 0;
            l = mDirty.left;
            t = mDirty.top;
            r = mDirty.right;
            b = mDirty.bottom;
        }
        if (handle == 0) {
            DisplayList.freePicture(picture);
            return;
        }
        try {
            Subsurface.post(handle, picture, l, t, r, b);
        } finally {
            Subsurface.release(handle);
        }
    }
    /**
     * Writes the surface as AOSP does (name, single-buffered, then its buffer producer); a
     * return value ({@code PARCELABLE_WRITE_RETURN_VALUE}) releases this surface.
     */
    public void writeToParcel(android.os.Parcel p0, int p1) {
        if (p0 == null) {
            throw new IllegalArgumentException("dest must not be null");
        }
        p0.writeString(null);
        p0.writeInt(0);
        // A surface of another process stays that one's: its producer is passed on.
        android.os.IBinder remote;
        synchronized (mLock) {
            remote = mRemote;
        }
        p0.writeStrongBinder(remote != null ? remote : new Producer(this));
        if ((p1 & android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE) != 0) {
            release();
        }
    }

    @Override
    public String toString() {
        return "Surface(native=0x" + Long.toHexString(nativeHandle()) + ")";
    }
    public static class FrameRateParams {
        public static final android.view.Surface.FrameRateParams IGNORE = null;
        FrameRateParams() {
        }
        public int getChangeFrameRateStrategy() {
            throw new droiduin.NotImplemented("android.view.Surface.FrameRateParams#getChangeFrameRateStrategy()");
        }
        public float getDesiredMaxRate() {
            throw new droiduin.NotImplemented("android.view.Surface.FrameRateParams#getDesiredMaxRate()");
        }
        public float getDesiredMinRate() {
            throw new droiduin.NotImplemented("android.view.Surface.FrameRateParams#getDesiredMinRate()");
        }
        public float getFixedSourceRate() {
            throw new droiduin.NotImplemented("android.view.Surface.FrameRateParams#getFixedSourceRate()");
        }
        public static final class Builder {
            public Builder() {
                throw new droiduin.NotImplemented("android.view.Surface.FrameRateParams.Builder#<init>()");
            }
            public android.view.Surface.FrameRateParams build() {
                throw new droiduin.NotImplemented("android.view.Surface.FrameRateParams.Builder#build()");
            }
            public android.view.Surface.FrameRateParams.Builder setChangeFrameRateStrategy(int p0) {
                throw new droiduin.NotImplemented("android.view.Surface.FrameRateParams.Builder#setChangeFrameRateStrategy(int)");
            }
            public android.view.Surface.FrameRateParams.Builder setDesiredRateRange(float p0, float p1) {
                throw new droiduin.NotImplemented("android.view.Surface.FrameRateParams.Builder#setDesiredRateRange(float,float)");
            }
            public android.view.Surface.FrameRateParams.Builder setFixedSourceRate(float p0) {
                throw new droiduin.NotImplemented("android.view.Surface.FrameRateParams.Builder#setFixedSourceRate(float)");
            }
        }
    }
    public static class OutOfResourcesException extends java.lang.RuntimeException {
        public OutOfResourcesException() {
            super();
        }
        public OutOfResourcesException(String p0) {
            super(p0);
        }
    }
}
