package android.media;

/**
 * Inert: there are no device loudness (CTA-2075) parameters to apply, so no codec is ever
 * configured and every codec keeps its own defaults.
 */
public class LoudnessCodecController implements java.lang.AutoCloseable {
    LoudnessCodecController() {
    }
    public boolean addMediaCodec(android.media.MediaCodec p0) {
        return false;
    }
    public void close() {
    }
    public static android.media.LoudnessCodecController create(int p0) {
        return new LoudnessCodecController();
    }
    public static android.media.LoudnessCodecController create(int p0, java.util.concurrent.Executor p1, android.media.LoudnessCodecController.OnLoudnessCodecUpdateListener p2) {
        if (p1 == null || p2 == null) throw new NullPointerException();
        return new LoudnessCodecController();
    }
    public android.os.Bundle getLoudnessCodecParams(android.media.MediaCodec p0) {
        return new android.os.Bundle();
    }
    public void removeMediaCodec(android.media.MediaCodec p0) {
    }
    public static interface OnLoudnessCodecUpdateListener {
        public default android.os.Bundle onLoudnessCodecUpdate(android.media.MediaCodec p0, android.os.Bundle p1) {
            return p1;
        }
    }
}
