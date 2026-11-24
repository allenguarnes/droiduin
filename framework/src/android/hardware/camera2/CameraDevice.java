package android.hardware.camera2;

/** An open camera ({@link CameraManager#openCamera}). */
public abstract class CameraDevice implements java.lang.AutoCloseable {
    public static final int AUDIO_RESTRICTION_NONE = 0;
    public static final int AUDIO_RESTRICTION_VIBRATION = 1;
    public static final int AUDIO_RESTRICTION_VIBRATION_SOUND = 3;
    public static final int TEMPLATE_MANUAL = 6;
    public static final int TEMPLATE_PREVIEW = 1;
    public static final int TEMPLATE_RECORD = 3;
    public static final int TEMPLATE_STILL_CAPTURE = 2;
    public static final int TEMPLATE_VIDEO_SNAPSHOT = 4;
    public static final int TEMPLATE_ZERO_SHUTTER_LAG = 5;
    CameraDevice() {
    }
    public abstract void close();
    public abstract android.hardware.camera2.CaptureRequest.Builder createCaptureRequest(int p0) throws android.hardware.camera2.CameraAccessException;
    public android.hardware.camera2.CaptureRequest.Builder createCaptureRequest(int p0, java.util.Set<java.lang.String> p1) throws android.hardware.camera2.CameraAccessException {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraDevice#createCaptureRequest(int,java.util.Set)");
    }
    @Deprecated public abstract void createCaptureSession(java.util.List<android.view.Surface> p0, android.hardware.camera2.CameraCaptureSession.StateCallback p1, android.os.Handler p2) throws android.hardware.camera2.CameraAccessException;
    public void createCaptureSession(android.hardware.camera2.params.SessionConfiguration p0) throws android.hardware.camera2.CameraAccessException {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraDevice#createCaptureSession(android.hardware.camera2.params.SessionConfiguration)");
    }
    @Deprecated public abstract void createCaptureSessionByOutputConfigurations(java.util.List<android.hardware.camera2.params.OutputConfiguration> p0, android.hardware.camera2.CameraCaptureSession.StateCallback p1, android.os.Handler p2) throws android.hardware.camera2.CameraAccessException;
    @Deprecated public abstract void createConstrainedHighSpeedCaptureSession(java.util.List<android.view.Surface> p0, android.hardware.camera2.CameraCaptureSession.StateCallback p1, android.os.Handler p2) throws android.hardware.camera2.CameraAccessException;
    public void createExtensionSession(android.hardware.camera2.params.ExtensionSessionConfiguration p0) throws android.hardware.camera2.CameraAccessException {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraDevice#createExtensionSession(android.hardware.camera2.params.ExtensionSessionConfiguration)");
    }
    public abstract android.hardware.camera2.CaptureRequest.Builder createReprocessCaptureRequest(android.hardware.camera2.TotalCaptureResult p0) throws android.hardware.camera2.CameraAccessException;
    @Deprecated public abstract void createReprocessableCaptureSession(android.hardware.camera2.params.InputConfiguration p0, java.util.List<android.view.Surface> p1, android.hardware.camera2.CameraCaptureSession.StateCallback p2, android.os.Handler p3) throws android.hardware.camera2.CameraAccessException;
    @Deprecated public abstract void createReprocessableCaptureSessionByConfigurations(android.hardware.camera2.params.InputConfiguration p0, java.util.List<android.hardware.camera2.params.OutputConfiguration> p1, android.hardware.camera2.CameraCaptureSession.StateCallback p2, android.os.Handler p3) throws android.hardware.camera2.CameraAccessException;
    public int getCameraAudioRestriction() throws android.hardware.camera2.CameraAccessException {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraDevice#getCameraAudioRestriction()");
    }
    public abstract String getId();
    public boolean isSessionConfigurationSupported(android.hardware.camera2.params.SessionConfiguration p0) throws android.hardware.camera2.CameraAccessException {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraDevice#isSessionConfigurationSupported(android.hardware.camera2.params.SessionConfiguration)");
    }
    public void setCameraAudioRestriction(int p0) throws android.hardware.camera2.CameraAccessException {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraDevice#setCameraAudioRestriction(int)");
    }
    public abstract static class CameraDeviceSetup {
        CameraDeviceSetup() {
        }
        public abstract android.hardware.camera2.CaptureRequest.Builder createCaptureRequest(int p0) throws android.hardware.camera2.CameraAccessException;
        public abstract String getId();
        public abstract android.hardware.camera2.CameraCharacteristics getSessionCharacteristics(android.hardware.camera2.params.SessionConfiguration p0) throws android.hardware.camera2.CameraAccessException;
        public abstract boolean isSessionConfigurationSupported(android.hardware.camera2.params.SessionConfiguration p0) throws android.hardware.camera2.CameraAccessException;
        public abstract void openCamera(java.util.concurrent.Executor p0, android.hardware.camera2.CameraDevice.StateCallback p1) throws android.hardware.camera2.CameraAccessException;
    }
    public abstract static class StateCallback {
        public static final int ERROR_CAMERA_DEVICE = 4;
        public static final int ERROR_CAMERA_DISABLED = 3;
        public static final int ERROR_CAMERA_IN_USE = 1;
        public static final int ERROR_CAMERA_SERVICE = 5;
        public static final int ERROR_MAX_CAMERAS_IN_USE = 2;
        public StateCallback() {
        }
        public void onClosed(android.hardware.camera2.CameraDevice p0) {
            // Nothing by default.
        }
        public abstract void onDisconnected(android.hardware.camera2.CameraDevice p0);
        public abstract void onError(android.hardware.camera2.CameraDevice p0, int p1);
        public abstract void onOpened(android.hardware.camera2.CameraDevice p0);
    }
}
