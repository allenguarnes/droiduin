package android.hardware.camera2;

/** A capture's whole result: one part, no physical cameras. */
public final class TotalCaptureResult extends CaptureResult {
    TotalCaptureResult(String cameraId, CaptureRequest request, int sequenceId,
            long frameNumber, long timestamp, long frameDuration,
            android.graphics.Rect crop, int afState) {
        super(cameraId, request, sequenceId, frameNumber, timestamp, frameDuration, crop,
                afState);
    }

    public java.util.List<CaptureResult> getPartialResults() {
        return java.util.Collections.emptyList();
    }

    @Deprecated
    public java.util.Map<String, CaptureResult> getPhysicalCameraResults() {
        return java.util.Collections.emptyMap();
    }

    public java.util.Map<String, TotalCaptureResult> getPhysicalCameraTotalResults() {
        return java.util.Collections.emptyMap();
    }
}
