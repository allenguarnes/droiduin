package android.media;

public abstract class Image implements java.lang.AutoCloseable {
    private android.graphics.Rect mCropRect;
    /** {@code DataSpace.DATASPACE_UNKNOWN} until set. */
    private int mDataSpace;

    Image() {
    }
    public abstract void close();
    public android.graphics.Rect getCropRect() {
        return mCropRect != null ? new android.graphics.Rect(mCropRect)
                : new android.graphics.Rect(0, 0, getWidth(), getHeight());
    }
    public int getDataSpace() {
        return mDataSpace;
    }
    /** AOSP's base: an empty fence (the image is ready). */
    public android.hardware.SyncFence getFence() throws java.io.IOException {
        return new android.hardware.SyncFence((android.hardware.SyncFence) null);
    }
    public abstract int getFormat();
    /** AOSP's base: null, as for an image not backed by a hardware buffer (none is here). */
    public android.hardware.HardwareBuffer getHardwareBuffer() {
        return null;
    }
    public abstract int getHeight();
    public abstract android.media.Image.Plane[] getPlanes();
    public abstract long getTimestamp();
    public abstract int getWidth();
    public void setCropRect(android.graphics.Rect p0) {
        android.graphics.Rect r = null;
        if (p0 != null) {
            r = new android.graphics.Rect(p0);
            if (!r.intersect(0, 0, getWidth(), getHeight())) {
                r.setEmpty();
            }
        }
        mCropRect = r;
    }
    public void setDataSpace(int p0) {
        mDataSpace = p0;
    }
    /** AOSP's base ignores the fence: only images queued to a writer use one. */
    public void setFence(android.hardware.SyncFence p0) throws java.io.IOException {
    }
    /** AOSP's base ignores it: only images queued to a writer carry a new timestamp. */
    public void setTimestamp(long p0) {
    }
    public abstract static class Plane {
        Plane() {
        }
        public abstract java.nio.ByteBuffer getBuffer();
        public abstract int getPixelStride();
        public abstract int getRowStride();
    }
}
