package android.view;

/**
 * Stylus motion prediction. AOSP runs a TensorFlow Lite model behind
 * {@code config_enableMotionPrediction}; this device has no model and no stylus, so prediction
 * is disabled, as on an AOSP device with the config off: {@link #record} drops events,
 * {@link #predict} returns null and {@link #isPredictionAvailable} is false.
 */
public final class MotionPredictor {
    public MotionPredictor(android.content.Context context) {
    }

    public void record(android.view.MotionEvent event) {
    }

    public android.view.MotionEvent predict(long predictionTimeNanos) {
        return null;
    }

    public boolean isPredictionAvailable(int deviceId, int source) {
        return false;
    }
}
