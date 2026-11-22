package android.media;

public abstract class Image implements java.lang.AutoCloseable {
    private android.graphics.Rect mCropRect;

    Image() {
    }
    public abstract void close();
    public android.graphics.Rect getCropRect() {
        return mCropRect != null ? new android.graphics.Rect(mCropRect)
                : new android.graphics.Rect(0, 0, getWidth(), getHeight());
    }
    public int getDataSpace() {
        throw new droiduin.NotImplemented("android.media.Image#getDataSpace()");
    }
    public android.hardware.SyncFence getFence() throws java.io.IOException {
        throw new droiduin.NotImplemented("android.media.Image#getFence()");
    }
    public abstract int getFormat();
    public android.hardware.HardwareBuffer getHardwareBuffer() {
        throw new droiduin.NotImplemented("android.media.Image#getHardwareBuffer()");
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
        throw new droiduin.NotImplemented("android.media.Image#setDataSpace(int)");
    }
    public void setFence(android.hardware.SyncFence p0) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.media.Image#setFence(android.hardware.SyncFence)");
    }
    public void setTimestamp(long p0) {
        throw new droiduin.NotImplemented("android.media.Image#setTimestamp(long)");
    }
    public abstract static class Plane {
        Plane() {
        }
        public abstract java.nio.ByteBuffer getBuffer();
        public abstract int getPixelStride();
        public abstract int getRowStride();
    }
}
