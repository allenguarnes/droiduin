package android.hardware.camera2.impl;

/**
 * One open camera and its capture thread, shared by Camera2 ({@code CameraDevice}) and the old
 * {@code android.hardware.Camera}. While a {@link Sink} is set and a stream is configured, the
 * thread streams from the camera and calls the sink for each frame; the sink delivers the
 * frame to its outputs with {@link #toSurface}, {@link #toNv21} and {@link #jpeg} or
 * {@link #still} (each one native pass, no allocation but stills) before the next frame is
 * taken. Without a sink
 * the camera stops streaming.
 *
 * <p>One engine per webcam ({@link Cameras.Info#source}; cameras 0 and 1 share the first) at a
 * time, as the camera service keeps one client per device: a new open takes the webcam over,
 * and the older engine closes and calls its {@linkplain #setEvictionListener eviction
 * listener} (Camera2's {@code onDisconnected}, the old Camera's {@code CAMERA_ERROR_EVICTED}).
 * The older engine has stopped streaming before the new one can start.
 */
@droiduin.Internal
public final class CaptureEngine {
    /** Called on the capture thread. */
    @droiduin.Internal
    public interface Sink {
        /** A new frame, captured at {@code timestampNs} ({@link System#nanoTime} base). */
        void onFrame(CaptureEngine engine, long timestampNs);

        /** The camera went away; no frames follow. */
        void onDisconnected(CaptureEngine engine);
    }

    /** The open engine of each webcam, by {@link Cameras.Info#source}. */
    private static final java.util.HashMap<Integer, CaptureEngine> OWNERS =
            new java.util.HashMap<>();

    private final Object mLock = new Object();
    private final Cameras.Info mInfo;
    /** The camera's orientation when opened ({@link Cameras.Info#orientation}), fixed. */
    private final int mOrientation;
    private final long mHandle;
    private final Thread mThread;
    private Sink mSink;
    private int mWidth;
    private int mHeight;
    private int mFps;
    /** The stream asked differs from the one running. */
    private boolean mDirty;
    private boolean mClosed;
    /** Another open took the webcam over. */
    private boolean mEvicted;
    private Runnable mEvictionListener;
    /** Capture thread only. */
    private boolean mStreaming;
    private volatile android.util.Size mStreamSize = new android.util.Size(0, 0);

    private CaptureEngine(Cameras.Info info, long handle) {
        mInfo = info;
        mOrientation = info.orientation();
        mHandle = handle;
        mThread = new Thread(this::run, "CameraCapture-" + info.index);
        mThread.setDaemon(true);
        mThread.start();
    }

    /**
     * Opens {@code info}: the real camera with {@code real}, else the stand-in. Evicts the
     * engine that has its webcam open, if any (its thread has ended when this returns).
     */
    public static CaptureEngine open(Cameras.Info info, boolean real) throws java.io.IOException {
        evict(own(info.source, null));
        CaptureEngine engine = new CaptureEngine(info, CameraNative.nOpen(real, info.source));
        // An open that finished meanwhile is older: this one wins.
        evict(own(info.source, engine));
        return engine;
    }

    /** Makes {@code engine} the owner of webcam {@code source} (none when null): the previous. */
    private static CaptureEngine own(int source, CaptureEngine engine) {
        synchronized (OWNERS) {
            return engine == null ? OWNERS.remove(source) : OWNERS.put(source, engine);
        }
    }

    private static void evict(CaptureEngine engine) {
        if (engine == null || !engine.shutDown()) {
            return;
        }
        Runnable listener;
        synchronized (engine.mLock) {
            engine.mEvicted = true;
            listener = engine.mEvictionListener;
        }
        android.util.Log.i("Camera", "Camera " + engine.mInfo.index
                + " evicted: another open took the webcam over");
        if (listener != null) {
            listener.run();
        }
    }

    /**
     * Runs {@code listener} (on the evicting thread) when another open takes the webcam over;
     * right away when that happened already.
     */
    public void setEvictionListener(Runnable listener) {
        synchronized (mLock) {
            mEvictionListener = listener;
            if (!mEvicted) {
                return;
            }
        }
        listener.run();
    }

    public Cameras.Info info() {
        return mInfo;
    }

    /** Degrees the sensor's picture turns to be upright, as reported while it is open. */
    public int orientation() {
        return mOrientation;
    }

    /** Streams at (near) {@code w} x {@code h} and {@code fps} while a sink is set. */
    public void configure(int w, int h, int fps) {
        synchronized (mLock) {
            if (mClosed || (w == mWidth && h == mHeight && fps == mFps)) {
                return;
            }
            mWidth = w;
            mHeight = h;
            mFps = fps;
            mDirty = true;
            wake();
        }
    }

    /**
     * Wakes the capture thread; under {@link #mLock} and not closed, so the handle is live
     * (the thread frees it only after seeing {@link #mClosed}).
     */
    private void wake() {
        mLock.notifyAll();
        CameraNative.nInterrupt(mHandle);
    }

    /** Frames go to {@code sink}; null stops streaming. */
    public void setSink(Sink sink) {
        synchronized (mLock) {
            if (mClosed) {
                return;
            }
            mSink = sink;
            wake();
        }
    }

    /** Stops streaming if {@code sink} is still the one set. */
    public void removeSink(Sink sink) {
        synchronized (mLock) {
            if (mSink != sink || mClosed) {
                return;
            }
            mSink = null;
            wake();
        }
    }

    /** Stops for good; waits for the capture thread unless called on it. */
    public void close() {
        synchronized (OWNERS) {
            OWNERS.remove(mInfo.source, this);
        }
        shutDown();
    }

    /** {@link #close} but for ownership: whether this call closed it. */
    private boolean shutDown() {
        synchronized (mLock) {
            if (mClosed) {
                return false;
            }
            mClosed = true;
            mSink = null;
            // The thread frees the handle once it sees mClosed, which needs mLock: still live.
            CameraNative.nInterrupt(mHandle);
            mLock.notifyAll();
        }
        if (Thread.currentThread() != mThread) {
            boolean interrupted = false;
            while (true) {
                try {
                    mThread.join();
                    break;
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        return true;
    }

    /** The size the camera streams at (0 x 0 before it started). */
    public android.util.Size streamSize() {
        return mStreamSize;
    }

    // ---- capture thread: the current frame into outputs ----

    /**
     * Draws the frame into {@code surface}'s native surface at its buffer size (SurfaceView,
     * SurfaceTexture, encoder input): the upright picture of a {@code sensorW} x
     * {@code sensorH} sensor frame (the buffer's size when 0), mirrored with {@code mirror}
     * (front camera previews, as Android's are), then turned {@code rotation} degrees
     * clockwise. Consumers get the pixels as Android shows them after the buffer transform,
     * so their transform matrix stays plain. False for a Surface without one.
     */
    public boolean toSurface(android.view.Surface surface, int sensorW, int sensorH,
            int rotation, boolean mirror) {
        long native_ = surface.nativeHandle();
        if (native_ == 0 || !CameraNative.nToSurface(mHandle, native_, sensorW, sensorH,
                mOrientation, rotation, mirror)) {
            return false;
        }
        android.graphics.SurfaceTexture.onNativeFrame(native_);
        return true;
    }

    /**
     * The frame as NV21 of {@code w} x {@code h} into {@code dst} (direct) from its start, in
     * the sensor's layout (turned back by {@link #orientation}).
     */
    public boolean toNv21(java.nio.ByteBuffer dst, int w, int h) {
        return CameraNative.nToNv21(mHandle, dst, w, h, mOrientation);
    }

    public boolean toNv21(byte[] dst, int w, int h) {
        return CameraNative.nToNv21Array(mHandle, dst, w, h, mOrientation);
    }

    /**
     * The frame as a JPEG of a {@code w} x {@code h} sensor-layout picture turned
     * {@code rotation} degrees clockwise (the app's JPEG rotation; 90 and 270 swap the
     * JPEG's width and height), or null.
     */
    public byte[] jpeg(int w, int h, int quality, int rotation) {
        return encodeJpeg(still(w, h, rotation), quality);
    }

    /**
     * The frame as a still for {@link #encodeJpeg} (0 when there is none), as {@link #jpeg}
     * pictures it: the conversion only, so the capture thread need not wait for the encoder.
     */
    public long still(int w, int h, int rotation) {
        return CameraNative.nStill(mHandle, w, h, mOrientation, rotation);
    }

    /** Encodes a {@link #still} (any thread, once), or null when it is 0 or fails. */
    public static byte[] encodeJpeg(long still, int quality) {
        return still == 0 ? null : CameraNative.nEncodeJpeg(still, quality);
    }

    private void run() {
        try {
            loop();
        } finally {
            if (mStreaming) {
                CameraNative.nStop(mHandle);
            }
            CameraNative.nClose(mHandle);
        }
    }

    private void loop() {
        boolean gone = false;
        while (true) {
            Sink sink;
            boolean restart;
            int w;
            int h;
            int fps;
            synchronized (mLock) {
                while (!mClosed && (gone || mSink == null || mWidth == 0)) {
                    if (mStreaming) {
                        CameraNative.nStop(mHandle);
                        mStreaming = false;
                    }
                    try {
                        mLock.wait();
                    } catch (InterruptedException e) {
                        // Only close ends the thread.
                    }
                }
                if (mClosed) {
                    return;
                }
                sink = mSink;
                restart = mDirty || !mStreaming;
                mDirty = false;
                w = mWidth;
                h = mHeight;
                fps = mFps;
            }
            if (restart) {
                try {
                    long size = CameraNative.nStart(mHandle, w, h, fps);
                    mStreamSize = new android.util.Size((int) (size >>> 32), (int) size);
                    mStreaming = true;
                } catch (java.io.IOException e) {
                    android.util.Log.w("Camera", "Camera " + mInfo.index + " failed: " + e.getMessage());
                    gone = true;
                    sink.onDisconnected(this);
                    continue;
                }
            }
            long timestamp = CameraNative.nNext(mHandle, 200);
            if (timestamp < 0) {
                gone = true;
                sink.onDisconnected(this);
            } else if (timestamp > 0) {
                try {
                    sink.onFrame(this, timestamp);
                } catch (RuntimeException e) {
                    android.util.Log.e("Camera", "Frame delivery failed", e);
                }
            }
        }
    }
}
