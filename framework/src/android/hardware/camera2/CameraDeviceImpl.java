package android.hardware.camera2;

import android.hardware.camera2.impl.Cameras;
import android.hardware.camera2.impl.CaptureEngine;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;

/**
 * An open camera of {@link CameraManager}: requests start from templates, and one capture
 * session at a time streams into its outputs (a new session closes the previous one).
 */
final class CameraDeviceImpl extends CameraDevice {
    /** More outputs than a LIMITED camera guarantees are refused. */
    private static final int MAX_OUTPUTS = 4;

    private final Object mLock = new Object();
    private final CameraManager mManager;
    private final Cameras.Info mInfo;
    private final String mId;
    private final StateCallback mCallback;
    private final java.util.concurrent.Executor mExecutor;
    private CaptureEngine mEngine;
    private CameraCaptureSessionImpl mSession;
    private boolean mClosed;
    /** The camera failed or went away: no new sessions. */
    private boolean mGone;

    CameraDeviceImpl(CameraManager manager, Cameras.Info info, StateCallback callback,
            java.util.concurrent.Executor executor) {
        mManager = manager;
        mInfo = info;
        mId = Integer.toString(info.index);
        mCallback = callback;
        mExecutor = executor;
    }

    /** The camera opened (opener thread). */
    void attach(CaptureEngine engine) {
        synchronized (mLock) {
            if (mClosed || mGone) {
                engine.close();
                return;
            }
            mEngine = engine;
        }
        mExecutor.execute(() -> mCallback.onOpened(this));
        // Another open of this webcam (either id, either API) takes it over.
        engine.setEvictionListener(this::disconnect);
    }

    /** Opening failed. */
    void fail(int error) {
        synchronized (mLock) {
            if (mClosed) {
                return;
            }
            mGone = true;
        }
        mManager.released(this);
        mExecutor.execute(() -> mCallback.onError(this, error));
    }

    /** The camera went away, or another open of it took over. */
    void disconnect() {
        CameraCaptureSessionImpl session;
        CaptureEngine engine;
        synchronized (mLock) {
            if (mClosed || mGone) {
                return;
            }
            mGone = true;
            session = mSession;
            mSession = null;
            engine = mEngine;
            mEngine = null;
        }
        if (session != null) {
            session.closeSession();
        }
        if (engine != null) {
            engine.close();
        }
        mManager.released(this);
        mExecutor.execute(() -> mCallback.onDisconnected(this));
    }

    Cameras.Info info() {
        return mInfo;
    }

    CaptureEngine engine() {
        synchronized (mLock) {
            return mEngine;
        }
    }

    private CaptureEngine checkOpen() throws CameraAccessException {
        synchronized (mLock) {
            if (mClosed) {
                throw new IllegalStateException("CameraDevice was already closed");
            }
            if (mGone || mEngine == null) {
                throw new CameraAccessException(CameraAccessException.CAMERA_DISCONNECTED,
                        "The camera device has been disconnected");
            }
            return mEngine;
        }
    }

    /** The session ended (its close, or a new one). */
    void sessionClosed(CameraCaptureSessionImpl session) {
        synchronized (mLock) {
            if (mSession == session) {
                mSession = null;
            }
        }
    }

    @Override
    public void close() {
        CameraCaptureSessionImpl session;
        CaptureEngine engine;
        boolean notify;
        synchronized (mLock) {
            if (mClosed) {
                return;
            }
            mClosed = true;
            notify = !mGone;
            session = mSession;
            mSession = null;
            engine = mEngine;
            mEngine = null;
        }
        if (session != null) {
            session.closeSession();
        }
        if (engine != null) {
            engine.close();
        }
        mManager.released(this);
        if (notify) {
            mExecutor.execute(() -> mCallback.onClosed(this));
        }
    }

    @Override
    public CaptureRequest.Builder createCaptureRequest(int templateType) throws CameraAccessException {
        checkOpen();
        if (templateType < TEMPLATE_PREVIEW || templateType > TEMPLATE_MANUAL) {
            throw new IllegalArgumentException("Unknown template " + templateType);
        }
        if (templateType == TEMPLATE_MANUAL || templateType == TEMPLATE_ZERO_SHUTTER_LAG) {
            throw new IllegalArgumentException("Template " + templateType + " is not supported");
        }
        java.util.HashMap<CaptureRequest.Key<?>, Object> v = new java.util.HashMap<>();
        int[] rates = mInfo.allFps();
        int top = rates[rates.length - 1];
        v.put(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO);
        v.put(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
        boolean video = templateType == TEMPLATE_RECORD || templateType == TEMPLATE_VIDEO_SNAPSHOT;
        v.put(CaptureRequest.CONTROL_AF_MODE, !mInfo.autofocus ? CameraMetadata.CONTROL_AF_MODE_OFF
                : video ? CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                : CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        v.put(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO);
        v.put(CaptureRequest.CONTROL_AE_LOCK, false);
        v.put(CaptureRequest.CONTROL_AWB_LOCK, false);
        v.put(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE,
                CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO);
        v.put(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, 0);
        v.put(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE);
        v.put(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE);
        v.put(CaptureRequest.CONTROL_CAPTURE_INTENT, templateType);
        v.put(CaptureRequest.CONTROL_EFFECT_MODE, CameraMetadata.CONTROL_EFFECT_MODE_OFF);
        v.put(CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_DISABLED);
        v.put(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF);
        v.put(CaptureRequest.CONTROL_ZOOM_RATIO, 1f);
        // Recording asks for a steady rate; previews may vary.
        v.put(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, templateType == TEMPLATE_RECORD
                ? new android.util.Range<>(top, top)
                : new android.util.Range<>(rates[0], top));
        v.put(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF);
        v.put(CaptureRequest.JPEG_QUALITY, (byte) 95);
        v.put(CaptureRequest.JPEG_ORIENTATION, 0);
        v.put(CaptureRequest.STATISTICS_FACE_DETECT_MODE,
                CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF);
        v.put(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_OFF);
        v.put(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_OFF);
        android.util.Size s = mInfo.largest();
        v.put(CaptureRequest.SCALER_CROP_REGION,
                new android.graphics.Rect(0, 0, s.getWidth(), s.getHeight()));
        return new CaptureRequest.Builder(v);
    }

    @Override
    public void createCaptureSession(java.util.List<android.view.Surface> outputs,
            CameraCaptureSession.StateCallback callback, android.os.Handler handler)
            throws CameraAccessException {
        java.util.ArrayList<OutputConfiguration> configs = new java.util.ArrayList<>();
        for (android.view.Surface s : outputs) {
            configs.add(new OutputConfiguration(s));
        }
        configure(configs, CameraManager.executor(handler), callback);
    }

    @Override
    public void createCaptureSession(SessionConfiguration config) throws CameraAccessException {
        if (config.getSessionType() != SessionConfiguration.SESSION_REGULAR) {
            throw new IllegalArgumentException("Only regular sessions are supported");
        }
        if (config.getInputConfiguration() != null) {
            throw new IllegalArgumentException("Reprocessing is not supported");
        }
        configure(config.getOutputConfigurations(), config.getExecutor(),
                config.getStateCallback());
    }

    @Override
    public void createCaptureSessionByOutputConfigurations(java.util.List<OutputConfiguration> outputs,
            CameraCaptureSession.StateCallback callback, android.os.Handler handler)
            throws CameraAccessException {
        configure(outputs, CameraManager.executor(handler), callback);
    }

    private void configure(java.util.List<OutputConfiguration> outputs,
            java.util.concurrent.Executor executor, CameraCaptureSession.StateCallback callback)
            throws CameraAccessException {
        java.util.Objects.requireNonNull(executor, "executor must not be null");
        java.util.Objects.requireNonNull(callback, "callback must not be null");
        CaptureEngine engine = checkOpen();
        CameraCaptureSessionImpl session = new CameraCaptureSessionImpl(this, engine, outputs,
                executor, callback);
        CameraCaptureSessionImpl previous;
        synchronized (mLock) {
            previous = mSession;
            mSession = session;
        }
        if (previous != null) {
            previous.closeSession();
        }
        if (outputs.isEmpty() || outputs.size() > MAX_OUTPUTS) {
            sessionClosed(session);
            executor.execute(() -> callback.onConfigureFailed(session));
            return;
        }
        executor.execute(() -> {
            callback.onConfigured(session);
            callback.onReady(session);
        });
    }

    @Override
    public void createConstrainedHighSpeedCaptureSession(java.util.List<android.view.Surface> outputs,
            CameraCaptureSession.StateCallback callback, android.os.Handler handler)
            throws CameraAccessException {
        throw new IllegalArgumentException("High-speed capture is not supported");
    }

    @Override
    public CaptureRequest.Builder createReprocessCaptureRequest(TotalCaptureResult inputResult)
            throws CameraAccessException {
        throw new IllegalArgumentException("Reprocessing is not supported");
    }

    @Override
    public void createReprocessableCaptureSession(android.hardware.camera2.params.InputConfiguration inputConfig,
            java.util.List<android.view.Surface> outputs,
            CameraCaptureSession.StateCallback callback, android.os.Handler handler)
            throws CameraAccessException {
        throw new IllegalArgumentException("Reprocessing is not supported");
    }

    @Override
    public void createReprocessableCaptureSessionByConfigurations(android.hardware.camera2.params.InputConfiguration inputConfig,
            java.util.List<OutputConfiguration> outputs,
            CameraCaptureSession.StateCallback callback, android.os.Handler handler)
            throws CameraAccessException {
        throw new IllegalArgumentException("Reprocessing is not supported");
    }

    @Override
    public String getId() {
        return mId;
    }

    @Override
    public boolean isSessionConfigurationSupported(SessionConfiguration config)
            throws CameraAccessException {
        checkOpen();
        int n = config.getOutputConfigurations().size();
        return config.getSessionType() == SessionConfiguration.SESSION_REGULAR
                && config.getInputConfiguration() == null && n > 0 && n <= MAX_OUTPUTS;
    }
}
