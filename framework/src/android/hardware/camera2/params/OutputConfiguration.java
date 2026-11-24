package android.hardware.camera2.params;

/**
 * One output of a capture session: its Surfaces (a deferred one gets its Surface later), size
 * and class, and options the camera records but does not need (mirroring, stream use, ...).
 */
public final class OutputConfiguration implements android.os.Parcelable {
    private final java.util.ArrayList<android.view.Surface> mSurfaces = new java.util.ArrayList<>();
    private final int mGroupId;
    private final android.util.Size mSize;
    private final Class<?> mClass;
    private boolean mShared;
    private int mMirrorMode;
    private long mStreamUseCase;
    private long mDynamicRange = 1;
    private int mTimestampBase;
    private boolean mReadoutTimestamp;
    public static final android.os.Parcelable.Creator<android.hardware.camera2.params.OutputConfiguration> CREATOR = null;
    public static final int MIRROR_MODE_AUTO = 0;
    public static final int MIRROR_MODE_H = 2;
    public static final int MIRROR_MODE_NONE = 1;
    public static final int MIRROR_MODE_V = 3;
    public static final int SURFACE_GROUP_ID_NONE = -1;
    public static final int TIMESTAMP_BASE_CHOREOGRAPHER_SYNCED = 4;
    public static final int TIMESTAMP_BASE_DEFAULT = 0;
    public static final int TIMESTAMP_BASE_MONOTONIC = 2;
    public static final int TIMESTAMP_BASE_REALTIME = 3;
    public static final int TIMESTAMP_BASE_SENSOR = 1;
    public OutputConfiguration(android.view.Surface p0) {
        this(-1, p0);
    }
    public OutputConfiguration(int p0, android.view.Surface p1) {
        mGroupId = p0;
        mSurfaces.add(java.util.Objects.requireNonNull(p1, "Surface must not be null"));
        mSize = null;
        mClass = null;
    }
    public <T> OutputConfiguration(android.util.Size p0, Class<T> p1) {
        if (p1 != android.graphics.SurfaceTexture.class && p1 != android.view.SurfaceHolder.class) {
            throw new IllegalArgumentException("Unknown surface source class type");
        }
        mGroupId = -1;
        mSize = java.util.Objects.requireNonNull(p0, "surfaceSize must not be null");
        mClass = p1;
    }
    public OutputConfiguration(int p0, android.util.Size p1) {
        throw new droiduin.NotImplemented("android.hardware.camera2.params.OutputConfiguration#<init>(int,android.util.Size)");
    }
    public OutputConfiguration(int p0, int p1, android.util.Size p2) {
        throw new droiduin.NotImplemented("android.hardware.camera2.params.OutputConfiguration#<init>(int,int,android.util.Size)");
    }
    public OutputConfiguration(int p0, android.util.Size p1, long p2) {
        throw new droiduin.NotImplemented("android.hardware.camera2.params.OutputConfiguration#<init>(int,android.util.Size,long)");
    }
    public OutputConfiguration(int p0, int p1, android.util.Size p2, long p3) {
        throw new droiduin.NotImplemented("android.hardware.camera2.params.OutputConfiguration#<init>(int,int,android.util.Size,long)");
    }
    public void addSensorPixelModeUsed(int p0) {
        throw new droiduin.NotImplemented("android.hardware.camera2.params.OutputConfiguration#addSensorPixelModeUsed(int)");
    }
    public void addSurface(android.view.Surface p0) {
        java.util.Objects.requireNonNull(p0, "Surface must not be null");
        if (mSurfaces.contains(p0)) {
            throw new IllegalStateException("Surface is already added!");
        }
        if (!mSurfaces.isEmpty() && !mShared) {
            throw new IllegalStateException("Cannot have 2 surfaces for a non-sharing configuration");
        }
        mSurfaces.add(p0);
    }
    public static java.util.Collection<android.hardware.camera2.params.OutputConfiguration> createInstancesForMultiResolutionOutput(android.hardware.camera2.MultiResolutionImageReader p0) {
        throw new droiduin.NotImplemented("android.hardware.camera2.params.OutputConfiguration#createInstancesForMultiResolutionOutput(android.hardware.camera2.MultiResolutionImageReader)");
    }
    public static java.util.List<android.hardware.camera2.params.OutputConfiguration> createInstancesForMultiResolutionOutput(java.util.Collection<android.hardware.camera2.params.MultiResolutionStreamInfo> p0, int p1) {
        throw new droiduin.NotImplemented("android.hardware.camera2.params.OutputConfiguration#createInstancesForMultiResolutionOutput(java.util.Collection,int)");
    }
    public int describeContents() {
        return 0;
    }
    public void enableSurfaceSharing() {
        mShared = true;
    }
    public long getDynamicRangeProfile() {
        return mDynamicRange;
    }
    public int getMaxSharedSurfaceCount() {
        return 4;
    }
    public int getMirrorMode() {
        return mMirrorMode;
    }
    public int getMirrorMode(android.view.Surface p0) {
        throw new droiduin.NotImplemented("android.hardware.camera2.params.OutputConfiguration#getMirrorMode(android.view.Surface)");
    }
    public long getStreamUseCase() {
        return mStreamUseCase;
    }
    public android.view.Surface getSurface() {
        return mSurfaces.isEmpty() ? null : mSurfaces.get(0);
    }
    public int getSurfaceGroupId() {
        return mGroupId;
    }
    public java.util.List<android.view.Surface> getSurfaces() {
        return java.util.Collections.unmodifiableList(mSurfaces);
    }
    public int getTimestampBase() {
        return mTimestampBase;
    }
    public boolean isReadoutTimestampEnabled() {
        return mReadoutTimestamp;
    }
    public void removeSensorPixelModeUsed(int p0) {
        throw new droiduin.NotImplemented("android.hardware.camera2.params.OutputConfiguration#removeSensorPixelModeUsed(int)");
    }
    public void removeSurface(android.view.Surface p0) {
        if (!mSurfaces.remove(p0)) {
            throw new IllegalArgumentException("Surface is not part of this output configuration");
        }
    }
    public void setDynamicRangeProfile(long p0) {
        mDynamicRange = p0;
    }
    public void setMirrorMode(int p0) {
        mMirrorMode = p0;
    }
    public void setMirrorMode(android.view.Surface p0, int p1) {
        throw new droiduin.NotImplemented("android.hardware.camera2.params.OutputConfiguration#setMirrorMode(android.view.Surface,int)");
    }
    public void setPhysicalCameraId(String p0) {
        // One camera: nothing to select.
    }
    public void setReadoutTimestampEnabled(boolean p0) {
        mReadoutTimestamp = p0;
    }
    public void setStreamUseCase(long p0) {
        mStreamUseCase = p0;
    }
    public static void setSurfacesForMultiResolutionOutput(java.util.Collection<android.hardware.camera2.params.OutputConfiguration> p0, android.hardware.camera2.MultiResolutionImageReader p1) {
        throw new droiduin.NotImplemented("android.hardware.camera2.params.OutputConfiguration#setSurfacesForMultiResolutionOutput(java.util.Collection,android.hardware.camera2.MultiResolutionImageReader)");
    }
    public void setTimestampBase(int p0) {
        mTimestampBase = p0;
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.hardware.camera2.params.OutputConfiguration#writeToParcel(android.os.Parcel,int)");
    }

    /** The size of a deferred output (from its {@code (Size, Class)} constructor), else null. */
    @droiduin.Internal
    public android.util.Size deferredSize() {
        return mSize;
    }
}
