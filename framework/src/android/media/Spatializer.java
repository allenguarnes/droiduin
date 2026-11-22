package android.media;

/** No spatializer: output is never spatialized and its state never changes. */
public class Spatializer {
    public static final int SPATIALIZER_IMMERSIVE_LEVEL_MULTICHANNEL = 1;
    public static final int SPATIALIZER_IMMERSIVE_LEVEL_NONE = 0;
    public static final int SPATIALIZER_IMMERSIVE_LEVEL_OTHER = -1;
    Spatializer() {
    }
    public void addOnHeadTrackerAvailableListener(java.util.concurrent.Executor p0, android.media.Spatializer.OnHeadTrackerAvailableListener p1) {
    }
    public void addOnSpatializerStateChangedListener(java.util.concurrent.Executor p0, android.media.Spatializer.OnSpatializerStateChangedListener p1) {
    }
    public boolean canBeSpatialized(android.media.AudioAttributes p0, android.media.AudioFormat p1) {
        return false;
    }
    public int getImmersiveAudioLevel() {
        return SPATIALIZER_IMMERSIVE_LEVEL_NONE;
    }
    public java.util.List<java.lang.Integer> getSpatializedChannelMasks() {
        return java.util.Collections.emptyList();
    }
    public boolean isAvailable() {
        return false;
    }
    public boolean isEnabled() {
        return false;
    }
    public boolean isHeadTrackerAvailable() {
        return false;
    }
    public void removeOnHeadTrackerAvailableListener(android.media.Spatializer.OnHeadTrackerAvailableListener p0) {
    }
    public void removeOnSpatializerStateChangedListener(android.media.Spatializer.OnSpatializerStateChangedListener p0) {
    }
    public static interface OnHeadTrackerAvailableListener {
        public void onHeadTrackerAvailableChanged(android.media.Spatializer p0, boolean p1);
    }
    public static interface OnSpatializerStateChangedListener {
        public void onSpatializerAvailableChanged(android.media.Spatializer p0, boolean p1);
        public void onSpatializerEnabledChanged(android.media.Spatializer p0, boolean p1);
    }
}
