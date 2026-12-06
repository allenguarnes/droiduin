package android.graphics;

import android.os.Handler;
import android.os.Looper;

import droiduin.Internal;
import droiduin.display.Subsurface;

import java.util.ArrayList;

/**
 * A stream of frames from a producer ({@code new Surface(surfaceTexture)}: software canvases,
 * or the app's EGL window surface) to a consumer, the TextureView drawing it. The frames live
 * in a native headless surface ({@code droiduin.display.Subsurface#createTexture}): EGL
 * renders to a pbuffer that each swap reads back into it, so the consumer gets pixels, not a
 * GL texture. Each frame calls the {@link OnFrameAvailableListener} on its handler's thread.
 *
 * <p>Made with a texture name (or attached to a GL context), it is also a GL consumer:
 * {@link #updateTexImage}, on the thread whose EGL context owns the texture, uploads the
 * newest frame into that {@code GL_TEXTURE_EXTERNAL_OES} texture (Rust
 * {@code natives/egl/texture.rs}), as camera and video GL pipelines expect; its transform
 * matrix then flips rows, since frames are stored top row first.
 */
public class SurfaceTexture {
    static {
        droiduin.Native.bind(SurfaceTexture.class);
    }

    /** Live instances, for frame callbacks by native handle (few at a time). */
    private static final ArrayList<SurfaceTexture> sLive = new ArrayList<>();

    private final Object mLock = new Object();
    /** Native texture surface; 0 once released. */
    private long mHandle;
    private int mWidth = 1;
    private int mHeight = 1;
    private OnFrameAvailableListener mListener;
    private Handler mHandler;
    private long mTimestamp;
    private volatile long mProducedAt;
    /** Takes each frame synchronously on the producing thread (a MediaCodec input Surface). */
    private volatile java.util.function.LongConsumer mSink;
    /** The GL texture frames go to, when attached to a GL context. */
    private boolean mAttached;
    private int mTexName;
    /** Native GL state of the attachment, 0 before the first latch. */
    private long mLatch;

    private final Runnable mFrameAvailable = new Runnable() {
        @Override
        public void run() {
            OnFrameAvailableListener l;
            synchronized (mLock) {
                l = mListener;
            }
            if (l != null) {
                l.onFrameAvailable(SurfaceTexture.this);
            }
        }
    };

    public SurfaceTexture(int texName) {
        this(texName, false);
    }

    public SurfaceTexture(int texName, boolean singleBufferMode) {
        this(singleBufferMode);
        mAttached = true;
        mTexName = texName;
        nSetLatched(mHandle, true);
    }

    public SurfaceTexture(boolean singleBufferMode) {
        mHandle = Subsurface.createTexture(mWidth, mHeight);
        synchronized (sLive) {
            sLive.add(this);
        }
    }

    /** Frames go to {@code texName} of the calling thread's GL context from now on. */
    public void attachToGLContext(int texName) {
        synchronized (mLock) {
            if (mAttached) {
                throw new RuntimeException("Error during attachToGLContext (see logcat for details)");
            }
            mAttached = true;
            mTexName = texName;
            if (mHandle != 0) {
                nSetLatched(mHandle, true);
            }
        }
    }

    /** Frees the GL objects (on the owning context's thread) and stops uploading. */
    public void detachFromGLContext() {
        long latch;
        synchronized (mLock) {
            if (!mAttached) {
                throw new RuntimeException("Error during detachFromGLContext (see logcat for details)");
            }
            mAttached = false;
            latch = mLatch;
            mLatch = 0;
            if (mHandle != 0) {
                nSetLatched(mHandle, false);
            }
        }
        freeLatch(latch);
    }

    private static void freeLatch(long latch) {
        if (latch != 0) {
            nFreeLatch(latch);
        }
    }

    /** {@code DataSpace.DATASPACE_UNKNOWN}. */
    public int getDataSpace() {
        return 0;
    }

    /** {@link System#nanoTime} when the frame last latched by {@link #updateTexImage} came. */
    public long getTimestamp() {
        return mTimestamp;
    }

    /**
     * For a GL consumer, a vertical flip (frames are uploaded top row first, GL samples the
     * first row at t = 0), as Android's buffers need; otherwise the identity.
     */
    public void getTransformMatrix(float[] mtx) {
        if (mtx.length != 16) {
            throw new IllegalArgumentException();
        }
        for (int i = 0; i < 16; i++) {
            mtx[i] = i % 5 == 0 ? 1 : 0;
        }
        boolean attached;
        synchronized (mLock) {
            attached = mAttached;
        }
        if (attached) {
            mtx[5] = -1;
            mtx[13] = 1;
        }
    }

    public boolean isReleased() {
        synchronized (mLock) {
            return mHandle == 0;
        }
    }

    /** Frees the native surface; producers' Surfaces keep theirs until released. */
    public void release() {
        long handle;
        long latch;
        synchronized (mLock) {
            handle = mHandle;
            mHandle = 0;
            latch = mLatch;
            mLatch = 0;
        }
        freeLatch(latch);
        synchronized (sLive) {
            sLive.remove(this);
        }
        if (handle != 0) {
            Subsurface.release(handle);
        }
    }

    /**
     * Lets go of the latest frame: a decoder's picture goes back to its decoder, and the
     * texture keeps what was uploaded until the next {@link #updateTexImage}.
     */
    public void releaseTexImage() {
        long handle = nativeHandle();
        if (handle != 0) {
            nReleaseFrame(handle);
        }
    }

    /**
     * A view draws the frames with the window renderer (a TextureView), or no longer does:
     * decoders configured for the surface meanwhile may hand it their pictures in GPU
     * memory instead of converting each.
     */
    @Internal
    public void setDrawnByView(boolean drawn) {
        long handle = nativeHandle();
        if (handle != 0) {
            nSetDrawn(handle, drawn);
        }
    }

    /** The size producers draw at (a TextureView sets its own size). */
    public void setDefaultBufferSize(int width, int height) {
        long handle;
        synchronized (mLock) {
            mWidth = Math.max(1, width);
            mHeight = Math.max(1, height);
            handle = mHandle;
        }
        if (handle != 0) {
            Subsurface.resize(handle, mWidth, mHeight);
        }
    }

    public void setOnFrameAvailableListener(OnFrameAvailableListener listener) {
        setOnFrameAvailableListener(listener, null);
    }

    /**
     * Frames call {@code listener} on {@code handler}'s thread; without a handler, on the
     * creating thread's Looper if it has one, else the main thread's (AOSP).
     */
    public void setOnFrameAvailableListener(OnFrameAvailableListener listener,
            Handler handler) {
        Handler h = handler;
        if (listener != null && h == null) {
            Looper looper = Looper.myLooper();
            h = new Handler(looper != null ? looper : Looper.getMainLooper());
        }
        synchronized (mLock) {
            if (mHandler != null) {
                mHandler.removeCallbacks(mFrameAvailable);
            }
            mListener = listener;
            mHandler = listener != null ? h : null;
        }
    }

    /**
     * Latches the newest frame's timestamp; attached to a GL context, also uploads the frame
     * into the texture (calling thread's context).
     */
    public void updateTexImage() {
        long handle;
        boolean attached;
        int texName;
        long latch;
        synchronized (mLock) {
            if (mHandle == 0) {
                throw new IllegalStateException("updateTexImage on a released SurfaceTexture");
            }
            handle = mHandle;
            attached = mAttached;
            texName = mTexName;
            latch = mLatch;
        }
        mTimestamp = mProducedAt;
        if (attached) {
            latch = nLatch(handle, texName, latch);
            synchronized (mLock) {
                mLatch = latch;
            }
        }
    }

    private static native long nLatch(long handle, int texName, long latch);

    private static native void nFreeLatch(long latch);

    private static native void nSetDrawn(long handle, boolean drawn);

    private static native void nSetLatched(long handle, boolean latched);

    private static native void nReleaseFrame(long handle);

    /** The native texture surface, 0 once released. */
    @Internal
    public long nativeHandle() {
        synchronized (mLock) {
            return mHandle;
        }
    }

    @Internal
    public int bufferWidth() {
        synchronized (mLock) {
            return mWidth;
        }
    }

    @Internal
    public int bufferHeight() {
        synchronized (mLock) {
            return mHeight;
        }
    }

    /**
     * Frames go to {@code sink} as they are produced, on the producing thread, with their
     * timestamp (ns): an encoder's input Surface, which must see every frame, so its EGL
     * swaps are not paced to the display either. Null removes it.
     */
    /** Whether frames go to a {@link #setFrameSink} (an encoder's input) rather than a view. */
    @Internal
    public boolean hasFrameSink() {
        return mSink != null;
    }

    @Internal
    public void setFrameSink(java.util.function.LongConsumer sink) {
        mSink = sink;
        long handle = nativeHandle();
        if (handle != 0) {
            Subsurface.setPaced(handle, sink == null);
        }
    }

    /**
     * A frame reached native surface {@code handle} (from the producing thread: a software
     * post, or an EGL swap through JNI). Its timestamp is the producer's
     * {@code eglPresentationTimeANDROID}, else now. Not a texture surface's handle: ignored.
     */
    @Internal
    public static void onNativeFrame(long handle) {
        SurfaceTexture st = null;
        synchronized (sLive) {
            for (int i = 0, n = sLive.size(); i < n; i++) {
                SurfaceTexture s = sLive.get(i);
                if (s.mHandle == handle) {
                    st = s;
                    break;
                }
            }
        }
        if (st != null) {
            long ts = Subsurface.takeTimestamp(handle);
            st.mProducedAt = ts != Long.MIN_VALUE ? ts : System.nanoTime();
            java.util.function.LongConsumer sink = st.mSink;
            if (sink != null) {
                sink.accept(st.mProducedAt);
            }
            Handler h;
            synchronized (st.mLock) {
                h = st.mHandler;
            }
            if (h != null) {
                h.post(st.mFrameAvailable);
            }
        }
    }

    public static interface OnFrameAvailableListener {
        public void onFrameAvailable(android.graphics.SurfaceTexture surfaceTexture);
    }

    @Deprecated
    public static class OutOfResourcesException extends java.lang.Exception {
        @Deprecated
        public OutOfResourcesException() {
            super();
        }

        @Deprecated
        public OutOfResourcesException(String message) {
            super(message);
        }
    }
}
