package android.media;

import android.graphics.ImageFormat;

/**
 * Frames from a producer as Images, in memory: the camera writes {@code YUV_420_888} frames
 * (NV21 layout: a full Y plane, then interleaved V/U, so the U and V planes have pixel stride
 * 2 and overlap, as on most phones) and {@code JPEG} stills into one of {@code maxImages}
 * direct buffers. When the app holds none free, the oldest queued frame is reused; when it
 * holds them all, frames are dropped. {@code RGBA_8888} and {@code RGBX_8888} readers take
 * GPU and canvas producers instead (an EGL window surface on {@link #getSurface}, the usual
 * GPU read back path of camera effect and ML pipelines): the Surface draws through a
 * headless SurfaceTexture, and each frame is copied into an Image (one plane, pixel stride 4).
 * {@code PRIVATE} images have no planes and get no frames. An RGBA image's
 * {@link Image#getHardwareBuffer} is a copy of its frame.
 */
public class ImageReader implements java.lang.AutoCloseable {
    private final Object mLock = new Object();
    private final int mWidth;
    private final int mHeight;
    private final int mFormat;
    private final int mMaxImages;
    private final long mUsage;
    private final java.util.ArrayDeque<java.nio.ByteBuffer> mFree = new java.util.ArrayDeque<>();
    private final java.util.ArrayDeque<ReaderImage> mQueued = new java.util.ArrayDeque<>();
    private int mAllocated;
    private int mAcquired;
    private boolean mClosed;
    private android.view.Surface mSurface;
    private OnImageAvailableListener mListener;
    private android.os.Handler mHandler;
    private final Runnable mAvailable = this::notifyAvailable;
    /** RGBA readers: the producers' frames land here, null for other formats. */
    private final android.graphics.SurfaceTexture mTexture;
    /** RGBA readers: the frame copied out of {@link #mTexture}, made on the first frame. */
    private android.graphics.Bitmap mFrame;

    private ImageReader(int width, int height, int format, int maxImages, long usage) {
        if (width < 1 || height < 1) {
            throw new IllegalArgumentException("The image dimensions must be positive");
        }
        if (maxImages < 1) {
            throw new IllegalArgumentException("Maximum outstanding image count must be at least 1");
        }
        if (format == ImageFormat.NV21) {
            throw new IllegalArgumentException("NV21 format is not supported");
        }
        mWidth = width;
        mHeight = height;
        mFormat = format;
        mMaxImages = maxImages;
        mUsage = usage;
        if (rgba(format)) {
            mTexture = new android.graphics.SurfaceTexture(false);
            mTexture.setDefaultBufferSize(width, height);
            mTexture.setFrameSink(this::produced);
            mSurface = android.view.Surface.forConsumer(this, mTexture);
        } else {
            mTexture = null;
            mSurface = android.view.Surface.forConsumer(this, width, height);
        }
    }

    private static boolean rgba(int format) {
        return format == android.graphics.PixelFormat.RGBA_8888
                || format == android.graphics.PixelFormat.RGBX_8888;
    }

    /**
     * A GL swap or canvas post reached {@link #mTexture} (on the producing thread): copies it
     * into a free buffer as RGBA rows and queues it.
     */
    // ponytail: two CPU copies per frame (frame -> Bitmap -> buffer); a native copy straight
    // into the buffer if large readers show up in profiles.
    private void produced(long timestampNs) {
        int size = mWidth * mHeight * 4;
        java.nio.ByteBuffer b = dequeueFrame(size);
        if (b == null) {
            return;
        }
        boolean copied;
        synchronized (mTexture) {
            if (mFrame == null) {
                mFrame = android.graphics.Bitmap.createBitmap(mWidth, mHeight,
                        android.graphics.Bitmap.Config.ARGB_8888);
            }
            copied = droiduin.display.Subsurface.copyFrame(mTexture.nativeHandle(),
                    mFrame.nativeHandle(), mFormat == android.graphics.PixelFormat.RGBX_8888) >= 0;
            if (copied) {
                mFrame.readPixelsDirect(b);
            }
        }
        if (copied) {
            queueFrame(b, size, timestampNs);
        } else {
            synchronized (mLock) {
                recycle(b);
            }
        }
    }

    public static ImageReader newInstance(int width, int height, int format, int maxImages) {
        return new ImageReader(width, height, format, maxImages, 3 /* CPU read often */);
    }

    public static ImageReader newInstance(int width, int height, int format, int maxImages,
            long usage) {
        return new ImageReader(width, height, format, maxImages, usage);
    }

    public android.media.Image acquireLatestImage() {
        synchronized (mLock) {
            while (mQueued.size() > 1) {
                recycle(mQueued.poll().mData);
            }
        }
        return acquireNextImage();
    }

    public android.media.Image acquireNextImage() {
        synchronized (mLock) {
            if (mClosed) {
                throw new IllegalStateException("ImageReader is closed");
            }
            if (mQueued.isEmpty()) {
                return null;
            }
            if (mAcquired >= mMaxImages) {
                throw new IllegalStateException(
                        "maxImages (" + mMaxImages + ") has already been acquired, "
                        + "call #close before acquiring more.");
            }
            mAcquired++;
            ReaderImage image = mQueued.poll();
            image.mAcquired = true;
            return image;
        }
    }

    public void close() {
        synchronized (mLock) {
            if (mClosed) {
                return;
            }
            mClosed = true;
            mQueued.clear();
            mFree.clear();
            if (mHandler != null) {
                mHandler.removeCallbacks(mAvailable);
            }
        }
        mSurface.release();
        if (mTexture != null) {
            mTexture.release();
        }
    }

    public void discardFreeBuffers() {
        synchronized (mLock) {
            mAllocated -= mFree.size();
            mFree.clear();
        }
    }

    /** {@code DataSpace.DATASPACE_JFIF} for JPEG, else unknown. */
    public int getDataSpace() {
        return mFormat == ImageFormat.JPEG ? 146931712 : 0;
    }

    public int getHardwareBufferFormat() {
        throw new droiduin.NotImplemented("android.media.ImageReader#getHardwareBufferFormat()");
    }

    public int getHeight() {
        return mHeight;
    }

    public int getImageFormat() {
        return mFormat;
    }

    public int getMaxImages() {
        return mMaxImages;
    }

    public android.view.Surface getSurface() {
        return mSurface;
    }

    public long getUsage() {
        return mUsage;
    }

    public int getWidth() {
        return mWidth;
    }

    public void setOnImageAvailableListener(OnImageAvailableListener listener,
            android.os.Handler handler) {
        android.os.Handler h = handler;
        if (listener != null && h == null) {
            android.os.Looper looper = android.os.Looper.myLooper();
            if (looper == null) {
                throw new IllegalArgumentException(
                        "handler is null but the current thread is not a looper");
            }
            h = new android.os.Handler(looper);
        }
        synchronized (mLock) {
            if (mHandler != null) {
                mHandler.removeCallbacks(mAvailable);
            }
            mListener = listener;
            mHandler = listener != null ? h : null;
        }
    }

    /**
     * A buffer for the producer's next frame (direct, at least {@code size} bytes, cleared):
     * a free one, else the oldest queued frame's; null when the app holds every buffer or the
     * reader is closed.
     */
    @droiduin.Internal
    public java.nio.ByteBuffer dequeueFrame(int size) {
        synchronized (mLock) {
            if (mClosed) {
                return null;
            }
            java.nio.ByteBuffer b = mFree.poll();
            if (b == null && mAllocated < mMaxImages) {
                mAllocated++;
                b = java.nio.ByteBuffer.allocateDirect(size);
            }
            if (b == null && !mQueued.isEmpty()) {
                b = mQueued.poll().mData;
            }
            if (b == null) {
                return null;
            }
            if (b.capacity() < size) {
                b = java.nio.ByteBuffer.allocateDirect(size);
            }
            b.clear();
            return b;
        }
    }

    /** Queues a frame written into {@code data} (its first {@code size} bytes). */
    @droiduin.Internal
    public void queueFrame(java.nio.ByteBuffer data, int size, long timestampNs) {
        android.os.Handler h;
        synchronized (mLock) {
            if (mClosed) {
                return;
            }
            data.position(0).limit(size);
            mQueued.add(new ReaderImage(this, data, timestampNs));
            h = mHandler;
        }
        if (h != null) {
            h.post(mAvailable);
        }
    }

    /** The bytes a YUV_420_888 frame takes (NV21 of the reader's size). */
    @droiduin.Internal
    public int frameBytes() {
        return mWidth * mHeight + 2 * ((mWidth + 1) / 2) * ((mHeight + 1) / 2);
    }

    private void notifyAvailable() {
        OnImageAvailableListener l;
        int count;
        synchronized (mLock) {
            l = mListener;
            count = mQueued.size();
        }
        // One call per frame queued since the last ones were reported (each post may cover
        // several frames that came at once).
        if (l != null && count > 0) {
            l.onImageAvailable(this);
        }
    }

    private void recycle(java.nio.ByteBuffer data) {
        if (!mClosed) {
            mFree.add(data);
        }
    }

    void released(ReaderImage image) {
        synchronized (mLock) {
            if (image.mAcquired) {
                image.mAcquired = false;
                mAcquired--;
                recycle(image.mData);
            }
        }
    }

    /** One frame of the reader. */
    private static final class ReaderImage extends Image {
        private final ImageReader mReader;
        final java.nio.ByteBuffer mData;
        private final long mTimestamp;
        boolean mAcquired;
        private Plane[] mPlanes;
        private boolean mClosed;

        ReaderImage(ImageReader reader, java.nio.ByteBuffer data, long timestamp) {
            mReader = reader;
            mData = data;
            mTimestamp = timestamp;
        }

        private void check() {
            if (mClosed) {
                throw new IllegalStateException("Image is already closed");
            }
        }

        @Override
        public void close() {
            if (!mClosed) {
                mClosed = true;
                mPlanes = null;
                mReader.released(this);
            }
        }

        @Override
        public int getFormat() {
            check();
            return mReader.mFormat;
        }

        @Override
        public int getWidth() {
            check();
            return mReader.mWidth;
        }

        @Override
        public int getHeight() {
            check();
            return mReader.mHeight;
        }

        @Override
        public long getTimestamp() {
            check();
            return mTimestamp;
        }

        @Override
        public Plane[] getPlanes() {
            check();
            if (mPlanes == null) {
                int w = mReader.mWidth;
                int h = mReader.mHeight;
                switch (mReader.mFormat) {
                    case ImageFormat.YUV_420_888: {
                        int y = w * h;
                        int vu = mData.limit() - y;
                        mPlanes = new Plane[] {
                            new ReaderPlane(slice(0, y), 1, w),
                            new ReaderPlane(slice(y + 1, vu - 1), 2, w),
                            new ReaderPlane(slice(y, vu - 1), 2, w),
                        };
                        break;
                    }
                    case ImageFormat.JPEG:
                        mPlanes = new Plane[] {new ReaderPlane(slice(0, mData.limit()), 0, 0)};
                        break;
                    case android.graphics.PixelFormat.RGBA_8888:
                    case android.graphics.PixelFormat.RGBX_8888:
                        mPlanes = new Plane[] {new ReaderPlane(slice(0, w * h * 4), 4, w * 4)};
                        break;
                    default:
                        mPlanes = new Plane[0];
                }
            }
            return mPlanes.clone();
        }

        /**
         * RGBA images: a new buffer with a copy of the frame (AOSP shares the image's own),
         * with the reader's usage; null for other formats, as AOSP's base.
         */
        @Override
        public android.hardware.HardwareBuffer getHardwareBuffer() {
            check();
            if (!rgba(mReader.mFormat)) {
                return null;
            }
            int w = mReader.mWidth;
            int h = mReader.mHeight;
            android.hardware.HardwareBuffer hb = android.hardware.HardwareBuffer.create(w, h,
                    mReader.mFormat, 1, mReader.mUsage);
            hb.pixels().put(slice(0, w * h * 4));
            return hb;
        }

        private java.nio.ByteBuffer slice(int at, int len) {
            java.nio.ByteBuffer b = mData.duplicate();
            b.clear();
            b.position(at).limit(at + len);
            return b.slice().order(java.nio.ByteOrder.nativeOrder());
        }
    }

    private static final class ReaderPlane extends Image.Plane {
        private final java.nio.ByteBuffer mBuffer;
        private final int mPixelStride;
        private final int mRowStride;

        ReaderPlane(java.nio.ByteBuffer buffer, int pixelStride, int rowStride) {
            mBuffer = buffer;
            mPixelStride = pixelStride;
            mRowStride = rowStride;
        }

        @Override
        public java.nio.ByteBuffer getBuffer() {
            return mBuffer;
        }

        @Override
        public int getPixelStride() {
            return mPixelStride;
        }

        @Override
        public int getRowStride() {
            return mRowStride;
        }
    }

    public static final class Builder {
        private final int mWidth;
        private final int mHeight;
        private int mFormat = ImageFormat.UNKNOWN;
        private int mMaxImages = 1;
        private long mUsage = 3;

        public Builder(int width, int height) {
            mWidth = width;
            mHeight = height;
        }

        public ImageReader build() {
            return new ImageReader(mWidth, mHeight, mFormat, mMaxImages, mUsage);
        }

        public Builder setDefaultDataSpace(int dataSpace) {
            return this;
        }

        public Builder setDefaultHardwareBufferFormat(int hardwareBufferFormat) {
            throw new droiduin.NotImplemented("android.media.ImageReader.Builder#setDefaultHardwareBufferFormat(int)");
        }

        public Builder setImageFormat(int imageFormat) {
            mFormat = imageFormat;
            return this;
        }

        public Builder setMaxImages(int maxImages) {
            mMaxImages = maxImages;
            return this;
        }

        public Builder setUsage(long usage) {
            mUsage = usage;
            return this;
        }
    }

    public static interface OnImageAvailableListener {
        public void onImageAvailable(ImageReader reader);
    }
}
