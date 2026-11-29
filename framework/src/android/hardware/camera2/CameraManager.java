package android.hardware.camera2;

import android.hardware.camera2.impl.Cameras;
import android.util.Range;
import android.util.Size;

/**
 * The camera service: the PC's cameras ({@link Cameras}), with ids {@code "0"}, {@code "1"},
 * ... Each is a camera without flash that streams the sizes and rates the webcam offers
 * (hardware level EXTERNAL), facing the front for the first one. It autofocuses (AUTO and the
 * continuous modes) when the webcam does, as the stand-in always does; else its focus is
 * fixed. Opening needs the CAMERA permission (SecurityException otherwise): Allow opens the
 * real camera through the desktop's camera portal (the stand-in when the PC has none), Allow
 * privately a stand-in that shows a placeholder.
 */
public final class CameraManager {
    private static final String TAG = "CameraManager";
    private static final CameraManager INSTANCE = new CameraManager();

    private final Object mLock = new Object();
    /** Open devices by camera id. */
    private final java.util.HashMap<String, CameraDeviceImpl> mOpen = new java.util.HashMap<>();
    private final java.util.ArrayList<Listener<AvailabilityCallback>> mAvailability =
            new java.util.ArrayList<>();

    private static final class Listener<T> {
        final T callback;
        final java.util.concurrent.Executor executor;

        Listener(T callback, java.util.concurrent.Executor executor) {
            this.callback = callback;
            this.executor = executor;
        }
    }

    CameraManager() {
    }

    /** The {@code Context.CAMERA_SERVICE}. */
    @droiduin.Internal
    public static CameraManager get() {
        return INSTANCE;
    }

    private static Cameras.Info info(String id) {
        java.util.Objects.requireNonNull(id, "cameraId must not be null");
        Cameras.Info info = Cameras.get(id);
        if (info == null) {
            throw new IllegalArgumentException("No camera with id " + id);
        }
        return info;
    }

    /** {@code handler}'s, else the calling thread's Looper (AOSP), as an executor. */
    static java.util.concurrent.Executor executor(android.os.Handler handler) {
        if (handler == null) {
            android.os.Looper looper = android.os.Looper.myLooper();
            if (looper == null) {
                throw new IllegalArgumentException(
                        "No handler given, and current thread has no looper!");
            }
            handler = new android.os.Handler(looper);
        }
        return handler::post;
    }

    public CameraCharacteristics getCameraCharacteristics(String cameraId) throws CameraAccessException {
        return characteristics(info(cameraId));
    }

    @SuppressWarnings("unchecked")
    static CameraCharacteristics characteristics(Cameras.Info info) {
        CameraCharacteristics c = new CameraCharacteristics();
        Size largest = info.largest();
        long[] durations = new long[info.sizes.length];
        for (int i = 0; i < durations.length; i++) {
            int[] f = info.fps[i];
            durations[i] = 1_000_000_000L / f[f.length - 1];
        }
        int[] rates = info.allFps();
        java.util.ArrayList<Range<Integer>> ranges = new java.util.ArrayList<>();
        for (int r : rates) {
            ranges.add(new Range<>(r, r));
        }
        if (rates.length > 1) {
            ranges.add(new Range<>(rates[0], rates[rates.length - 1]));
        }
        c.set(CameraCharacteristics.LENS_FACING, info.facing);
        c.set(CameraCharacteristics.SENSOR_ORIENTATION, info.orientation());
        c.set(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL,
                CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL);
        c.set(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES,
                new int[] {CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE});
        c.set(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP,
                new android.hardware.camera2.params.StreamConfigurationMap(info.sizes, durations));
        c.set(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM, 1f);
        c.set(CameraCharacteristics.SCALER_CROPPING_TYPE,
                CameraMetadata.SCALER_CROPPING_TYPE_CENTER_ONLY);
        c.set(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES,
                ranges.toArray(new Range[0]));
        c.set(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES,
                new int[] {CameraMetadata.CONTROL_AE_MODE_ON});
        c.set(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES,
                new int[] {CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO});
        c.set(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE, new Range<>(0, 0));
        // No CONTROL_AE_COMPENSATION_STEP: android.util.Rational is not implemented yet.
        c.set(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE, false);
        // The lens focuses itself; with no manual focus control, OFF is not offered.
        c.set(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES, info.autofocus
                ? new int[] {CameraMetadata.CONTROL_AF_MODE_AUTO,
                        CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
                        CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE}
                : new int[] {CameraMetadata.CONTROL_AF_MODE_OFF});
        c.set(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES,
                new int[] {CameraMetadata.CONTROL_AWB_MODE_AUTO});
        c.set(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE, false);
        c.set(CameraCharacteristics.CONTROL_AVAILABLE_MODES,
                new int[] {CameraMetadata.CONTROL_MODE_AUTO});
        c.set(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES,
                new int[] {CameraMetadata.CONTROL_SCENE_MODE_DISABLED});
        c.set(CameraCharacteristics.CONTROL_AVAILABLE_EFFECTS,
                new int[] {CameraMetadata.CONTROL_EFFECT_MODE_OFF});
        c.set(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES,
                new int[] {CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF});
        c.set(CameraCharacteristics.CONTROL_MAX_REGIONS_AE, 0);
        c.set(CameraCharacteristics.CONTROL_MAX_REGIONS_AF, 0);
        c.set(CameraCharacteristics.CONTROL_MAX_REGIONS_AWB, 0);
        c.set(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE, new Range<>(1f, 1f));
        c.set(CameraCharacteristics.FLASH_INFO_AVAILABLE, false);
        // Diopters: an autofocus webcam focuses down to about 10 cm; 0 is fixed focus.
        c.set(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE,
                info.autofocus ? 10f : 0f);
        c.set(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION,
                CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED);
        // A typical webcam: 3.6 mm lens, f/2.0, 1/4" sensor (about 70 degrees across).
        c.set(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS, new float[] {3.6f});
        c.set(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES, new float[] {2.0f});
        c.set(CameraCharacteristics.LENS_INFO_AVAILABLE_FILTER_DENSITIES, new float[] {0f});
        c.set(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION,
                new int[] {CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF});
        c.set(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE,
                new android.util.SizeF(4.8f, 4.8f * largest.getHeight() / largest.getWidth()));
        c.set(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE, largest);
        c.set(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE,
                new android.graphics.Rect(0, 0, largest.getWidth(), largest.getHeight()));
        c.set(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE,
                new android.graphics.Rect(0, 0, largest.getWidth(), largest.getHeight()));
        c.set(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE,
                CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_UNKNOWN);
        c.set(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION, 1_000_000_000L / rates[0]);
        c.set(CameraCharacteristics.JPEG_AVAILABLE_THUMBNAIL_SIZES, new Size[] {new Size(0, 0)});
        c.set(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES,
                new int[] {CameraMetadata.NOISE_REDUCTION_MODE_OFF});
        c.set(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES,
                new int[] {CameraMetadata.EDGE_MODE_OFF});
        c.set(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES,
                new int[] {CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF});
        c.set(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES,
                new int[] {CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF});
        c.set(CameraCharacteristics.STATISTICS_INFO_MAX_FACE_COUNT, 0);
        c.set(CameraCharacteristics.SYNC_MAX_LATENCY, CameraMetadata.SYNC_MAX_LATENCY_UNKNOWN);
        c.set(CameraCharacteristics.REQUEST_PARTIAL_RESULT_COUNT, 1);
        c.set(CameraCharacteristics.REQUEST_PIPELINE_MAX_DEPTH, (byte) 4);
        c.set(CameraCharacteristics.REQUEST_MAX_NUM_OUTPUT_PROC, 3);
        c.set(CameraCharacteristics.REQUEST_MAX_NUM_OUTPUT_PROC_STALLING, 1);
        c.set(CameraCharacteristics.REQUEST_MAX_NUM_OUTPUT_RAW, 0);
        c.set(CameraCharacteristics.REQUEST_MAX_NUM_INPUT_STREAMS, 0);
        return c;
    }

    public android.hardware.camera2.CameraDevice.CameraDeviceSetup getCameraDeviceSetup(String p0) throws android.hardware.camera2.CameraAccessException {
        info(p0);
        throw new UnsupportedOperationException("CameraDeviceSetup is not supported");
    }
    public android.hardware.camera2.CameraExtensionCharacteristics getCameraExtensionCharacteristics(String p0) throws android.hardware.camera2.CameraAccessException {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraManager#getCameraExtensionCharacteristics(java.lang.String)");
    }

    public String[] getCameraIdList() throws CameraAccessException {
        Cameras.Info[] list = Cameras.list();
        String[] ids = new String[list.length];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = Integer.toString(list[i].index);
        }
        return ids;
    }

    /** None: two cameras are never streamed together. */
    public java.util.Set<java.util.Set<String>> getConcurrentCameraIds() throws CameraAccessException {
        return new java.util.HashSet<>();
    }

    public int getTorchStrengthLevel(String cameraId) throws CameraAccessException {
        info(cameraId);
        throw new IllegalArgumentException("Camera " + cameraId + " has no flash unit");
    }

    public boolean isCameraDeviceSetupSupported(String cameraId) throws CameraAccessException {
        info(cameraId);
        return false;
    }

    public boolean isConcurrentSessionConfigurationSupported(java.util.Map<String, android.hardware.camera2.params.SessionConfiguration> p0) throws CameraAccessException {
        throw new IllegalArgumentException("No concurrent cameras: " + p0.keySet());
    }

    public void openCamera(String cameraId, CameraDevice.StateCallback callback,
            android.os.Handler handler) throws CameraAccessException {
        openCamera(cameraId, executor(handler), callback);
    }

    /**
     * Opens the camera on a thread of its own (the desktop may ask the user first), then calls
     * {@code callback}. An app opening a camera it already has open takes it over, as on
     * Android: the earlier device gets {@code onDisconnected}. So does an earlier open of the
     * same webcam under the other id (cameras 0 and 1 are one webcam) or through the old
     * Camera API ({@code CaptureEngine}).
     */
    public void openCamera(String cameraId, java.util.concurrent.Executor executor,
            CameraDevice.StateCallback callback) throws CameraAccessException {
        java.util.Objects.requireNonNull(executor, "executor must not be null");
        java.util.Objects.requireNonNull(callback, "callback must not be null");
        Cameras.Info known = info(cameraId);
        String answer = Cameras.openAnswer();
        if (answer == null) {
            throw new SecurityException("validateClientPermissionsLocked:1220: Caller \""
                    + "uid\" cannot open camera \"" + cameraId
                    + "\" without camera permission");
        }
        boolean real = droiduin.app.Permissions.ALLOW.equals(answer);
        Cameras.Info info = real == known.real ? known : Cameras.get(cameraId);
        CameraDeviceImpl device = new CameraDeviceImpl(this, info, callback, executor);
        CameraDeviceImpl previous;
        synchronized (mLock) {
            previous = mOpen.put(cameraId, device);
        }
        if (previous != null) {
            previous.disconnect();
        } else {
            availability(cameraId, false);
        }
        Thread opener = new Thread(() -> {
            try {
                device.attach(android.hardware.camera2.impl.CaptureEngine.open(info, real));
                if (real) {
                    droiduin.app.Permissions.recordAccess(droiduin.app.Permissions.CAMERA);
                }
            } catch (java.io.IOException e) {
                android.util.Log.w(TAG, "Could not open camera " + cameraId + ": "
                        + e.getMessage());
                device.fail(CameraDevice.StateCallback.ERROR_CAMERA_DISABLED);
            }
        }, "CameraOpen-" + cameraId);
        opener.setDaemon(true);
        opener.start();
    }

    /** A device closed or failed: the camera is free again. */
    void released(CameraDeviceImpl device) {
        String id = device.getId();
        synchronized (mLock) {
            if (mOpen.get(id) != device) {
                return;
            }
            mOpen.remove(id);
        }
        availability(id, true);
    }

    private void availability(String id, boolean available) {
        java.util.ArrayList<Listener<AvailabilityCallback>> listeners;
        synchronized (mLock) {
            listeners = new java.util.ArrayList<>(mAvailability);
        }
        for (Listener<AvailabilityCallback> l : listeners) {
            l.executor.execute(() -> {
                if (available) {
                    l.callback.onCameraAvailable(id);
                } else {
                    l.callback.onCameraUnavailable(id);
                }
            });
        }
    }

    public void registerAvailabilityCallback(AvailabilityCallback callback,
            android.os.Handler handler) {
        registerAvailabilityCallback(executor(handler), callback);
    }

    /** Reports each camera's current state right away, as Android does. */
    public void registerAvailabilityCallback(java.util.concurrent.Executor executor,
            AvailabilityCallback callback) {
        java.util.Objects.requireNonNull(callback);
        java.util.Objects.requireNonNull(executor);
        java.util.HashSet<String> open;
        synchronized (mLock) {
            for (Listener<AvailabilityCallback> l : mAvailability) {
                if (l.callback == callback) {
                    return;
                }
            }
            mAvailability.add(new Listener<>(callback, executor));
            open = new java.util.HashSet<>(mOpen.keySet());
        }
        for (Cameras.Info info : Cameras.list()) {
            String id = Integer.toString(info.index);
            boolean available = !open.contains(id);
            executor.execute(() -> {
                if (available) {
                    callback.onCameraAvailable(id);
                } else {
                    callback.onCameraUnavailable(id);
                }
            });
        }
    }

    public void registerTorchCallback(TorchCallback callback, android.os.Handler handler) {
        registerTorchCallback(executor(handler), callback);
    }

    /** No camera has a flash: each one reports its torch unavailable. */
    public void registerTorchCallback(java.util.concurrent.Executor executor,
            TorchCallback callback) {
        java.util.Objects.requireNonNull(callback);
        for (Cameras.Info info : Cameras.list()) {
            String id = Integer.toString(info.index);
            executor.execute(() -> callback.onTorchModeUnavailable(id));
        }
    }

    public void setTorchMode(String cameraId, boolean enabled) throws CameraAccessException {
        info(cameraId);
        throw new IllegalArgumentException("Camera " + cameraId + " has no flash unit");
    }

    public void turnOnTorchWithStrengthLevel(String cameraId, int level) throws CameraAccessException {
        setTorchMode(cameraId, true);
    }

    public void unregisterAvailabilityCallback(AvailabilityCallback callback) {
        synchronized (mLock) {
            mAvailability.removeIf(l -> l.callback == callback);
        }
    }

    public void unregisterTorchCallback(TorchCallback callback) {
    }

    public abstract static class AvailabilityCallback {
        public AvailabilityCallback() {
        }
        public void onCameraAccessPrioritiesChanged() {
        }
        public void onCameraAvailable(String cameraId) {
        }
        public void onCameraUnavailable(String cameraId) {
        }
        public void onPhysicalCameraAvailable(String cameraId, String physicalCameraId) {
        }
        public void onPhysicalCameraUnavailable(String cameraId, String physicalCameraId) {
        }
    }

    public abstract static class TorchCallback {
        public TorchCallback() {
        }
        public void onTorchModeChanged(String cameraId, boolean enabled) {
        }
        public void onTorchModeUnavailable(String cameraId) {
        }
        public void onTorchStrengthLevelChanged(String cameraId, int newStrengthLevel) {
        }
    }
}
