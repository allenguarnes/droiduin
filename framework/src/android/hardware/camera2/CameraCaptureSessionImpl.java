package android.hardware.camera2;

import android.hardware.camera2.impl.CaptureEngine;
import android.hardware.camera2.params.OutputConfiguration;

/**
 * A capture session: its requests (queued single captures first, else the repeating one) are
 * matched one to one with the camera's frames on the capture thread. Each frame goes to the
 * request's targets: ImageReaders get NV21 or a JPEG in one of their buffers (the JPEG
 * encoded on a thread of its own, so stills don't hold up the stream), other Surfaces
 * (SurfaceView, SurfaceTexture) the frame drawn at their buffer size, mirrored for a front
 * camera as Android's previews are. The camera streams at the largest output's size (as
 * close as the camera has) and the request's top target frame rate, and stops while no
 * request is pending.
 */
final class CameraCaptureSessionImpl extends CameraCaptureSession implements CaptureEngine.Sink {
    private final Object mLock = new Object();
    private final CameraDeviceImpl mDevice;
    private final CaptureEngine mEngine;
    private final java.util.List<OutputConfiguration> mOutputs;
    private final java.util.concurrent.Executor mExecutor;
    private final StateCallback mCallback;
    private final boolean mMirror;
    private final java.util.ArrayDeque<Pending> mQueue = new java.util.ArrayDeque<>();
    private Pending mRepeating;
    private int mNextSequence;
    private long mNextFrame;
    private boolean mActive;
    private boolean mClosed;
    /** An AF trigger locked the focus (capture thread). */
    private boolean mAfLocked;

    /** Requests of one sequence. */
    private static final class Pending {
        final CaptureRequest[] requests;
        final CaptureCallback callback;
        final java.util.concurrent.Executor executor;
        final int sequence;
        final boolean repeating;
        int next;
        long lastFrame = -1;

        Pending(CaptureRequest[] requests, CaptureCallback callback,
                java.util.concurrent.Executor executor, int sequence, boolean repeating) {
            this.requests = requests;
            this.callback = callback;
            this.executor = executor;
            this.sequence = sequence;
            this.repeating = repeating;
        }
    }

    CameraCaptureSessionImpl(CameraDeviceImpl device, CaptureEngine engine,
            java.util.List<OutputConfiguration> outputs, java.util.concurrent.Executor executor,
            StateCallback callback) {
        mDevice = device;
        mEngine = engine;
        mOutputs = new java.util.ArrayList<>(outputs);
        mExecutor = executor;
        mCallback = callback;
        mMirror = device.info().front();
    }

    private void checkOpen() {
        if (mClosed) {
            throw new IllegalStateException("Session has been closed; further changes are illegal.");
        }
    }

    private boolean isOutput(android.view.Surface s) {
        for (OutputConfiguration o : mOutputs) {
            if (o.getSurfaces().contains(s)) {
                return true;
            }
        }
        return false;
    }

    private void check(CaptureRequest request) {
        java.util.Objects.requireNonNull(request, "request must not be null");
        if (request.mTargets.isEmpty()) {
            throw new IllegalArgumentException("Each request must have at least one Surface target");
        }
        for (android.view.Surface s : request.mTargets) {
            if (!isOutput(s)) {
                throw new IllegalArgumentException(
                        "Request targets Surface that is not part of current capture session");
            }
        }
    }

    private static java.util.concurrent.Executor executorFor(CaptureCallback callback,
            android.os.Handler handler) {
        return callback == null ? null : CameraManager.executor(handler);
    }

    /** Queues a sequence; returns its id. */
    private int submit(java.util.List<CaptureRequest> requests, CaptureCallback callback,
            java.util.concurrent.Executor executor, boolean repeating) {
        if (requests == null || requests.isEmpty()) {
            throw new IllegalArgumentException("Requests must not be null or empty");
        }
        if (callback != null) {
            java.util.Objects.requireNonNull(executor, "executor must not be null");
        }
        for (CaptureRequest r : requests) {
            check(r);
        }
        Pending replaced = null;
        int sequence;
        synchronized (mLock) {
            checkOpen();
            sequence = mNextSequence++;
            Pending p = new Pending(requests.toArray(new CaptureRequest[0]), callback, executor,
                    sequence, repeating);
            if (repeating) {
                replaced = mRepeating;
                mRepeating = p;
            } else {
                mQueue.add(p);
            }
        }
        if (replaced != null) {
            sequenceEnded(replaced);
        }
        stream(requests.get(0));
        return sequence;
    }

    /** Streams for {@code request} and becomes the engine's sink. */
    private void stream(CaptureRequest request) {
        int w = 0;
        int h = 0;
        for (OutputConfiguration o : mOutputs) {
            android.util.Size size = o.deferredSize();
            for (android.view.Surface s : o.getSurfaces()) {
                Object c = s.consumer();
                size = c instanceof android.media.ImageReader
                        ? new android.util.Size(((android.media.ImageReader) c).getWidth(),
                                ((android.media.ImageReader) c).getHeight())
                        : s.bufferSize();
            }
            if (size != null && (long) size.getWidth() * size.getHeight() > (long) w * h) {
                w = size.getWidth();
                h = size.getHeight();
            }
        }
        android.util.Range<Integer> range = request.get(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE);
        int fps = range != null ? range.getUpper() : 30;
        mEngine.configure(Math.max(w, 2), Math.max(h, 2), fps);
        mEngine.setSink(this);
        boolean activated;
        synchronized (mLock) {
            activated = !mActive;
            mActive = true;
        }
        if (activated) {
            mExecutor.execute(() -> mCallback.onActive(this));
        }
    }

    /** A sequence will get no more frames: completed after its last one, else aborted. */
    private void sequenceEnded(Pending p) {
        if (p.callback == null) {
            return;
        }
        long last = p.lastFrame;
        p.executor.execute(() -> {
            if (last >= 0) {
                p.callback.onCaptureSequenceCompleted(this, p.sequence, last);
            } else {
                p.callback.onCaptureSequenceAborted(this, p.sequence);
            }
        });
    }

    /** Nothing left to capture: stop streaming and tell the app the session is ready. */
    private void idle() {
        boolean ready;
        synchronized (mLock) {
            ready = mActive && !mClosed;
            mActive = false;
        }
        mEngine.removeSink(this);
        if (ready) {
            mExecutor.execute(() -> mCallback.onReady(this));
        }
    }

    // ---- capture thread ----

    @Override
    public void onFrame(CaptureEngine engine, long timestamp) {
        Pending p;
        CaptureRequest request;
        long frame;
        boolean ended;
        synchronized (mLock) {
            if (mClosed) {
                return;
            }
            p = mQueue.peek();
            if (p == null) {
                p = mRepeating;
            }
            if (p == null) {
                request = null;
                frame = 0;
                ended = false;
            } else {
                request = p.requests[p.next % p.requests.length];
                p.next++;
                frame = mNextFrame++;
                p.lastFrame = frame;
                ended = !p.repeating && p.next == p.requests.length;
                if (ended) {
                    mQueue.poll();
                }
            }
        }
        if (p == null) {
            idle();
            return;
        }
        Pending sequence = p;
        int afState = afState(request);
        if (p.callback != null) {
            p.executor.execute(() -> sequence.callback.onCaptureStarted(this, request, timestamp, frame));
        }
        for (android.view.Surface s : request.mTargets) {
            Object consumer = s.consumer();
            if (consumer instanceof android.media.ImageReader) {
                toReader((android.media.ImageReader) consumer, request, timestamp);
            } else if (s.isValid()) {
                // Previews show the picture upright (Android's buffer transform turns the
                // sensor's), front ones mirrored; encoders take the sensor's layout.
                android.graphics.SurfaceTexture st = s.texture();
                if (st != null && st.hasFrameSink()) {
                    engine.toSurface(s, 0, 0, 360 - engine.orientation(), false);
                } else {
                    engine.toSurface(s, 0, 0, 0, mMirror);
                }
            }
        }
        if (p.callback != null) {
            android.util.Size size = engine.streamSize();
            int[] fps = mDevice.info().allFps();
            TotalCaptureResult result = new TotalCaptureResult(mDevice.getId(), request,
                    p.sequence, frame, timestamp, 1_000_000_000L / fps[fps.length - 1],
                    new android.graphics.Rect(0, 0, size.getWidth(), size.getHeight()), afState);
            p.executor.execute(() -> sequence.callback.onCaptureCompleted(this, request, result));
        }
        if (ended) {
            sequenceEnded(p);
        }
    }

    /**
     * {@code CONTROL_AF_STATE} for a frame of {@code request}: the lens focuses by itself (or
     * not at all), so a trigger finds it focused and locks at once, and cancel unlocks it.
     */
    private int afState(CaptureRequest request) {
        Integer mode = request.get(CaptureRequest.CONTROL_AF_MODE);
        Integer trigger = request.get(CaptureRequest.CONTROL_AF_TRIGGER);
        if (mode == null || mode == CameraMetadata.CONTROL_AF_MODE_OFF
                || mode == CameraMetadata.CONTROL_AF_MODE_EDOF) {
            mAfLocked = false;
            return CameraMetadata.CONTROL_AF_STATE_INACTIVE;
        }
        if (trigger != null && trigger == CameraMetadata.CONTROL_AF_TRIGGER_START) {
            mAfLocked = true;
        } else if (trigger != null && trigger == CameraMetadata.CONTROL_AF_TRIGGER_CANCEL) {
            mAfLocked = false;
        }
        if (mAfLocked) {
            return CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED;
        }
        return mode == CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                || mode == CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                ? CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED
                : CameraMetadata.CONTROL_AF_STATE_INACTIVE;
    }

    private void toReader(android.media.ImageReader reader, CaptureRequest request,
            long timestamp) {
        int w = reader.getWidth();
        int h = reader.getHeight();
        switch (reader.getImageFormat()) {
            case android.graphics.ImageFormat.YUV_420_888: {
                int size = reader.frameBytes();
                java.nio.ByteBuffer b = reader.dequeueFrame(size);
                if (b != null && mEngine.toNv21(b, w, h)) {
                    reader.queueFrame(b, size, timestamp);
                }
                break;
            }
            case android.graphics.ImageFormat.JPEG: {
                Byte q = request.get(CaptureRequest.JPEG_QUALITY);
                Integer o = request.get(CaptureRequest.JPEG_ORIENTATION);
                long still = mEngine.still(w, h, o != null ? o : 0);
                if (still == 0) {
                    break;
                }
                int quality = q != null ? q & 0xff : 95;
                // Encoding takes several frames' time: off the capture thread, so the preview
                // and other outputs keep their rate.
                Stills.ENCODER.execute(() -> {
                    byte[] jpeg = CaptureEngine.encodeJpeg(still, quality);
                    if (jpeg == null) {
                        return;
                    }
                    java.nio.ByteBuffer b = reader.dequeueFrame(jpeg.length);
                    if (b != null) {
                        b.put(jpeg);
                        reader.queueFrame(b, jpeg.length, timestamp);
                    }
                });
                break;
            }
            default:
                // PRIVATE and other GPU formats have no CPU frame to fill.
        }
    }

    /** The thread that encodes JPEG stills, in capture order (made on first use). */
    private static final class Stills {
        static final java.util.concurrent.Executor ENCODER =
                java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "CameraStills");
                    t.setDaemon(true);
                    return t;
                });
    }

    @Override
    public void onDisconnected(CaptureEngine engine) {
        mDevice.disconnect();
    }

    // ---- API ----

    @Override
    public void abortCaptures() throws CameraAccessException {
        java.util.ArrayList<Pending> aborted;
        synchronized (mLock) {
            checkOpen();
            aborted = new java.util.ArrayList<>(mQueue);
            mQueue.clear();
            if (mRepeating != null) {
                aborted.add(mRepeating);
                mRepeating = null;
            }
        }
        for (Pending p : aborted) {
            sequenceEnded(p);
        }
        idle();
    }

    @Override
    public int capture(CaptureRequest request, CaptureCallback callback,
            android.os.Handler handler) throws CameraAccessException {
        return submit(java.util.Collections.singletonList(request), callback,
                executorFor(callback, handler), false);
    }

    @Override
    public int captureBurst(java.util.List<CaptureRequest> requests, CaptureCallback callback,
            android.os.Handler handler) throws CameraAccessException {
        return submit(requests, callback, executorFor(callback, handler), false);
    }

    @Override
    public int captureBurstRequests(java.util.List<CaptureRequest> requests,
            java.util.concurrent.Executor executor, CaptureCallback callback)
            throws CameraAccessException {
        return submit(requests, callback, executor, false);
    }

    @Override
    public int captureSingleRequest(CaptureRequest request,
            java.util.concurrent.Executor executor, CaptureCallback callback)
            throws CameraAccessException {
        return submit(java.util.Collections.singletonList(request), callback, executor, false);
    }

    @Override
    public int setRepeatingBurst(java.util.List<CaptureRequest> requests,
            CaptureCallback callback, android.os.Handler handler) throws CameraAccessException {
        return submit(requests, callback, executorFor(callback, handler), true);
    }

    @Override
    public int setRepeatingBurstRequests(java.util.List<CaptureRequest> requests,
            java.util.concurrent.Executor executor, CaptureCallback callback)
            throws CameraAccessException {
        return submit(requests, callback, executor, true);
    }

    @Override
    public int setRepeatingRequest(CaptureRequest request, CaptureCallback callback,
            android.os.Handler handler) throws CameraAccessException {
        return submit(java.util.Collections.singletonList(request), callback,
                executorFor(callback, handler), true);
    }

    @Override
    public int setSingleRepeatingRequest(CaptureRequest request,
            java.util.concurrent.Executor executor, CaptureCallback callback)
            throws CameraAccessException {
        return submit(java.util.Collections.singletonList(request), callback, executor, true);
    }

    @Override
    public void stopRepeating() throws CameraAccessException {
        Pending stopped;
        boolean empty;
        synchronized (mLock) {
            checkOpen();
            stopped = mRepeating;
            mRepeating = null;
            empty = mQueue.isEmpty();
        }
        if (stopped != null) {
            sequenceEnded(stopped);
        }
        if (empty) {
            idle();
        }
    }

    @Override
    public void close() {
        closeSession();
    }

    /** Ends the session (its close, a new session, or the device closing). */
    void closeSession() {
        java.util.ArrayList<Pending> ended;
        synchronized (mLock) {
            if (mClosed) {
                return;
            }
            mClosed = true;
            mActive = false;
            ended = new java.util.ArrayList<>(mQueue);
            mQueue.clear();
            if (mRepeating != null) {
                ended.add(mRepeating);
                mRepeating = null;
            }
        }
        for (Pending p : ended) {
            sequenceEnded(p);
        }
        mEngine.removeSink(this);
        mDevice.sessionClosed(this);
        mExecutor.execute(() -> mCallback.onClosed(this));
    }

    @Override
    public void finalizeOutputConfigurations(java.util.List<OutputConfiguration> configs)
            throws CameraAccessException {
        synchronized (mLock) {
            checkOpen();
        }
        for (OutputConfiguration c : configs) {
            if (c.getSurfaces().isEmpty()) {
                throw new IllegalArgumentException("output configuration has no surface");
            }
        }
    }

    @Override
    public CameraDevice getDevice() {
        return mDevice;
    }

    @Override
    public android.view.Surface getInputSurface() {
        return null;
    }

    @Override
    public boolean isReprocessable() {
        return false;
    }

    /** Nothing to allocate ahead: the Surface is ready right away. */
    @Override
    public void prepare(android.view.Surface surface) throws CameraAccessException {
        if (!isOutput(surface)) {
            throw new IllegalArgumentException("Surface is not part of this session");
        }
        mExecutor.execute(() -> mCallback.onSurfacePrepared(this, surface));
    }

    @Override
    public boolean supportsOfflineProcessing(android.view.Surface surface) {
        return false;
    }

    @Override
    public void updateOutputConfiguration(OutputConfiguration config)
            throws CameraAccessException {
        synchronized (mLock) {
            checkOpen();
        }
    }
}
