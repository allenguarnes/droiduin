package android.hardware.camera2;

/**
 * The camera service of a machine without cameras: no camera ids, callbacks accepted and never
 * called, and every camera id unknown (IllegalArgumentException, as AOSP for a missing id).
 */
public final class CameraManager {
    private static final CameraManager INSTANCE = new CameraManager();

    CameraManager() {
    }

    /** The {@code Context.CAMERA_SERVICE}. */
    @droiduin.Internal
    public static CameraManager get() {
        return INSTANCE;
    }

    private static IllegalArgumentException unknown(String id) {
        return new IllegalArgumentException("No camera with id " + id);
    }
    public android.hardware.camera2.CameraCharacteristics getCameraCharacteristics(String p0) throws android.hardware.camera2.CameraAccessException {
        throw unknown(p0);
    }
    public android.hardware.camera2.CameraDevice.CameraDeviceSetup getCameraDeviceSetup(String p0) throws android.hardware.camera2.CameraAccessException {
        throw unknown(p0);
    }
    public android.hardware.camera2.CameraExtensionCharacteristics getCameraExtensionCharacteristics(String p0) throws android.hardware.camera2.CameraAccessException {
        throw unknown(p0);
    }
    public String[] getCameraIdList() throws android.hardware.camera2.CameraAccessException {
        return new String[0];
    }
    public java.util.Set<java.util.Set<java.lang.String>> getConcurrentCameraIds() throws android.hardware.camera2.CameraAccessException {
        return new java.util.HashSet<>();
    }
    public int getTorchStrengthLevel(String p0) throws android.hardware.camera2.CameraAccessException {
        throw unknown(p0);
    }
    public boolean isCameraDeviceSetupSupported(String p0) throws android.hardware.camera2.CameraAccessException {
        throw unknown(p0);
    }
    public boolean isConcurrentSessionConfigurationSupported(java.util.Map<java.lang.String, android.hardware.camera2.params.SessionConfiguration> p0) throws android.hardware.camera2.CameraAccessException {
        throw new IllegalArgumentException("No cameras: " + p0.keySet());
    }
    public void openCamera(String p0, android.hardware.camera2.CameraDevice.StateCallback p1, android.os.Handler p2) throws android.hardware.camera2.CameraAccessException {
        throw unknown(p0);
    }
    public void openCamera(String p0, java.util.concurrent.Executor p1, android.hardware.camera2.CameraDevice.StateCallback p2) throws android.hardware.camera2.CameraAccessException {
        throw unknown(p0);
    }
    public void registerAvailabilityCallback(android.hardware.camera2.CameraManager.AvailabilityCallback p0, android.os.Handler p1) {
        java.util.Objects.requireNonNull(p0);
    }
    public void registerAvailabilityCallback(java.util.concurrent.Executor p0, android.hardware.camera2.CameraManager.AvailabilityCallback p1) {
        java.util.Objects.requireNonNull(p1);
    }
    public void registerTorchCallback(android.hardware.camera2.CameraManager.TorchCallback p0, android.os.Handler p1) {
        java.util.Objects.requireNonNull(p0);
    }
    public void registerTorchCallback(java.util.concurrent.Executor p0, android.hardware.camera2.CameraManager.TorchCallback p1) {
        java.util.Objects.requireNonNull(p1);
    }
    public void setTorchMode(String p0, boolean p1) throws android.hardware.camera2.CameraAccessException {
        throw unknown(p0);
    }
    public void turnOnTorchWithStrengthLevel(String p0, int p1) throws android.hardware.camera2.CameraAccessException {
        throw unknown(p0);
    }
    public void unregisterAvailabilityCallback(android.hardware.camera2.CameraManager.AvailabilityCallback p0) {
    }
    public void unregisterTorchCallback(android.hardware.camera2.CameraManager.TorchCallback p0) {
    }
    public abstract static class AvailabilityCallback {
        public AvailabilityCallback() {
        }
        public void onCameraAccessPrioritiesChanged() {
        }
        public void onCameraAvailable(String p0) {
        }
        public void onCameraUnavailable(String p0) {
        }
        public void onPhysicalCameraAvailable(String p0, String p1) {
        }
        public void onPhysicalCameraUnavailable(String p0, String p1) {
        }
    }
    public abstract static class TorchCallback {
        public TorchCallback() {
        }
        public void onTorchModeChanged(String p0, boolean p1) {
        }
        public void onTorchModeUnavailable(String p0) {
        }
        public void onTorchStrengthLevelChanged(String p0, int p1) {
        }
    }
}
