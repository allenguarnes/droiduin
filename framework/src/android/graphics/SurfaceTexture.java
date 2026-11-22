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
 * <p>Not supported: consuming frames as a GL external texture ({@link #updateTexImage} binding
 * {@code GL_TEXTURE_EXTERNAL_OES}, {@link #attachToGLContext}), as camera and video GL
 * pipelines do.
 */
public class SurfaceTexture {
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
        this(false);
    }

    public SurfaceTexture(int texName, boolean singleBufferMode) {
        this(singleBufferMode);
    }

    public SurfaceTexture(boolean singleBufferMode) {
        mHandle = Subsurface.createTexture(mWidth, mHeight);
        synchronized (sLive) {
            sLive.add(this);
        }
    }

    public void attachToGLContext(int texName) {
        throw new droiduin.NotImplemented("android.graphics.SurfaceTexture#attachToGLContext(int)");
    }

    public void detachFromGLContext() {
        throw new droiduin.NotImplemented("android.graphics.SurfaceTexture#detachFromGLContext()");
    }

    /** {@code DataSpace.DATASPACE_UNKNOWN}. */
    public int getDataSpace() {
        return 0;
    }

    /** {@link System#nanoTime} when the frame last latched by {@link #updateTexImage} came. */
    public long getTimestamp() {
        return mTimestamp;
    }

    /** Identity: frames are stored top row first, already oriented. */
    public void getTransformMatrix(float[] mtx) {
        if (mtx.length != 16) {
            throw new IllegalArgumentException();
        }
        for (int i = 0; i < 16; i++) {
            mtx[i] = i % 5 == 0 ? 1 : 0;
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
        synchronized (mLock) {
            handle = mHandle;
            mHandle = 0;
        }
        synchronized (sLive) {
            sLive.remove(this);
        }
        if (handle != 0) {
            Subsurface.release(handle);
        }
    }

    public void releaseTexImage() {
        throw new droiduin.NotImplemented("android.graphics.SurfaceTexture#releaseTexImage()");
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
     * Latches the newest frame's timestamp. Frames reach TextureView as pixels, not as a GL
     * texture, so a GL consumer's {@code samplerExternalOES} sees nothing.
     */
    public void updateTexImage() {
        synchronized (mLock) {
            if (mHandle == 0) {
                throw new IllegalStateException("updateTexImage on a released SurfaceTexture");
            }
        }
        mTimestamp = mProducedAt;
    }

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
     * A frame reached native surface {@code handle} (from the producing thread: a software
     * post, or an EGL swap through JNI). Not a texture surface's handle: ignored.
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
            st.mProducedAt = System.nanoTime();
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
