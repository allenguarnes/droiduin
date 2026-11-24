package android.hardware.camera2;

/** A configured set of camera outputs that captures fill; callbacks do nothing by default. */
public abstract class CameraCaptureSession implements java.lang.AutoCloseable {
    public CameraCaptureSession() {
    }
    public abstract void abortCaptures() throws android.hardware.camera2.CameraAccessException;
    public abstract int capture(android.hardware.camera2.CaptureRequest p0, android.hardware.camera2.CameraCaptureSession.CaptureCallback p1, android.os.Handler p2) throws android.hardware.camera2.CameraAccessException;
    public abstract int captureBurst(java.util.List<android.hardware.camera2.CaptureRequest> p0, android.hardware.camera2.CameraCaptureSession.CaptureCallback p1, android.os.Handler p2) throws android.hardware.camera2.CameraAccessException;
    public int captureBurstRequests(java.util.List<android.hardware.camera2.CaptureRequest> p0, java.util.concurrent.Executor p1, android.hardware.camera2.CameraCaptureSession.CaptureCallback p2) throws android.hardware.camera2.CameraAccessException {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraCaptureSession#captureBurstRequests(java.util.List,java.util.concurrent.Executor,android.hardware.camera2.CameraCaptureSession.CaptureCallback)");
    }
    public int captureSingleRequest(android.hardware.camera2.CaptureRequest p0, java.util.concurrent.Executor p1, android.hardware.camera2.CameraCaptureSession.CaptureCallback p2) throws android.hardware.camera2.CameraAccessException {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraCaptureSession#captureSingleRequest(android.hardware.camera2.CaptureRequest,java.util.concurrent.Executor,android.hardware.camera2.CameraCaptureSession.CaptureCallback)");
    }
    public abstract void close();
    public abstract void finalizeOutputConfigurations(java.util.List<android.hardware.camera2.params.OutputConfiguration> p0) throws android.hardware.camera2.CameraAccessException;
    public abstract android.hardware.camera2.CameraDevice getDevice();
    public abstract android.view.Surface getInputSurface();
    public abstract boolean isReprocessable();
    public abstract void prepare(android.view.Surface p0) throws android.hardware.camera2.CameraAccessException;
    public abstract int setRepeatingBurst(java.util.List<android.hardware.camera2.CaptureRequest> p0, android.hardware.camera2.CameraCaptureSession.CaptureCallback p1, android.os.Handler p2) throws android.hardware.camera2.CameraAccessException;
    public int setRepeatingBurstRequests(java.util.List<android.hardware.camera2.CaptureRequest> p0, java.util.concurrent.Executor p1, android.hardware.camera2.CameraCaptureSession.CaptureCallback p2) throws android.hardware.camera2.CameraAccessException {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraCaptureSession#setRepeatingBurstRequests(java.util.List,java.util.concurrent.Executor,android.hardware.camera2.CameraCaptureSession.CaptureCallback)");
    }
    public abstract int setRepeatingRequest(android.hardware.camera2.CaptureRequest p0, android.hardware.camera2.CameraCaptureSession.CaptureCallback p1, android.os.Handler p2) throws android.hardware.camera2.CameraAccessException;
    public int setSingleRepeatingRequest(android.hardware.camera2.CaptureRequest p0, java.util.concurrent.Executor p1, android.hardware.camera2.CameraCaptureSession.CaptureCallback p2) throws android.hardware.camera2.CameraAccessException {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraCaptureSession#setSingleRepeatingRequest(android.hardware.camera2.CaptureRequest,java.util.concurrent.Executor,android.hardware.camera2.CameraCaptureSession.CaptureCallback)");
    }
    public abstract void stopRepeating() throws android.hardware.camera2.CameraAccessException;
    public boolean supportsOfflineProcessing(android.view.Surface p0) {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraCaptureSession#supportsOfflineProcessing(android.view.Surface)");
    }
    public android.hardware.camera2.CameraOfflineSession switchToOffline(java.util.Collection<android.view.Surface> p0, java.util.concurrent.Executor p1, android.hardware.camera2.CameraOfflineSession.CameraOfflineSessionCallback p2) throws android.hardware.camera2.CameraAccessException {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraCaptureSession#switchToOffline(java.util.Collection,java.util.concurrent.Executor,android.hardware.camera2.CameraOfflineSession.CameraOfflineSessionCallback)");
    }
    public void updateOutputConfiguration(android.hardware.camera2.params.OutputConfiguration p0) throws android.hardware.camera2.CameraAccessException {
        throw new droiduin.NotImplemented("android.hardware.camera2.CameraCaptureSession#updateOutputConfiguration(android.hardware.camera2.params.OutputConfiguration)");
    }
    public abstract static class CaptureCallback {
        public CaptureCallback() {
        }
        public void onCaptureBufferLost(android.hardware.camera2.CameraCaptureSession p0, android.hardware.camera2.CaptureRequest p1, android.view.Surface p2, long p3) {
            // Nothing by default.
        }
        public void onCaptureCompleted(android.hardware.camera2.CameraCaptureSession p0, android.hardware.camera2.CaptureRequest p1, android.hardware.camera2.TotalCaptureResult p2) {
            // Nothing by default.
        }
        public void onCaptureFailed(android.hardware.camera2.CameraCaptureSession p0, android.hardware.camera2.CaptureRequest p1, android.hardware.camera2.CaptureFailure p2) {
            // Nothing by default.
        }
        public void onCaptureProgressed(android.hardware.camera2.CameraCaptureSession p0, android.hardware.camera2.CaptureRequest p1, android.hardware.camera2.CaptureResult p2) {
            // Nothing by default.
        }
        public void onCaptureSequenceAborted(android.hardware.camera2.CameraCaptureSession p0, int p1) {
            // Nothing by default.
        }
        public void onCaptureSequenceCompleted(android.hardware.camera2.CameraCaptureSession p0, int p1, long p2) {
            // Nothing by default.
        }
        public void onCaptureStarted(android.hardware.camera2.CameraCaptureSession p0, android.hardware.camera2.CaptureRequest p1, long p2, long p3) {
            // Nothing by default.
        }
        public void onReadoutStarted(android.hardware.camera2.CameraCaptureSession p0, android.hardware.camera2.CaptureRequest p1, long p2, long p3) {
            // Nothing by default.
        }
    }
    public abstract static class StateCallback {
        public StateCallback() {
        }
        public void onActive(android.hardware.camera2.CameraCaptureSession p0) {
            // Nothing by default.
        }
        public void onCaptureQueueEmpty(android.hardware.camera2.CameraCaptureSession p0) {
            // Nothing by default.
        }
        public void onClosed(android.hardware.camera2.CameraCaptureSession p0) {
            // Nothing by default.
        }
        public abstract void onConfigureFailed(android.hardware.camera2.CameraCaptureSession p0);
        public abstract void onConfigured(android.hardware.camera2.CameraCaptureSession p0);
        public void onReady(android.hardware.camera2.CameraCaptureSession p0) {
            // Nothing by default.
        }
        public void onSurfacePrepared(android.hardware.camera2.CameraCaptureSession p0, android.view.Surface p1) {
            // Nothing by default.
        }
    }
}
