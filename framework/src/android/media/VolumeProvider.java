package android.media;

/** A remote playback volume a MediaSession reports. Holds the values an app sets. */
public abstract class VolumeProvider {
    public static final int VOLUME_CONTROL_ABSOLUTE = 2;
    public static final int VOLUME_CONTROL_FIXED = 0;
    public static final int VOLUME_CONTROL_RELATIVE = 1;

    private final int mControlType;
    private final int mMaxVolume;
    private final String mControlId;
    private volatile int mCurrentVolume;

    public VolumeProvider(int p0, int p1, int p2) {
        this(p0, p1, p2, null);
    }
    public VolumeProvider(int p0, int p1, int p2, String p3) {
        mControlType = p0;
        mMaxVolume = p1;
        mCurrentVolume = p2;
        mControlId = p3;
    }
    public final int getCurrentVolume() {
        return mCurrentVolume;
    }
    public final int getMaxVolume() {
        return mMaxVolume;
    }
    public final int getVolumeControl() {
        return mControlType;
    }
    public final String getVolumeControlId() {
        return mControlId;
    }
    public void onAdjustVolume(int p0) {
    }
    public void onSetVolumeTo(int p0) {
    }
    public final void setCurrentVolume(int p0) {
        mCurrentVolume = p0;
    }
}
