/* Copyright (C) 2010 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/graphics/java/android/graphics/BitmapRegionDecoder.java @ android-15.0.0_r36

package android.graphics;

/**
 * Decodes rectangles of an image. The encoded bytes live natively; each region is decoded on
 * its own at the asked {@code inSampleSize} without decoding the rest of the image (WebP and
 * scanline codecs; others decode the whole image per call, see {@code region_decoder.rs}).
 * Output sizes follow AOSP (subset / sample, at least 1), and a rectangle that reaches past the
 * image keeps its size with the outside left transparent.
 */
public final class BitmapRegionDecoder {
    private static java.lang.ref.Cleaner sCleaner;

    /** Frees the native handle once: from {@link #recycle} or after the decoder is collected. */
    private static final class Releaser implements Runnable {
        long handle;

        Releaser(long handle) {
            this.handle = handle;
        }

        @Override
        public synchronized void run() {
            if (handle != 0) {
                nFree(handle);
                handle = 0;
            }
        }
    }

    private final Object mLock = new Object();
    private final Releaser mReleaser;
    private final int mWidth;
    private final int mHeight;
    private boolean mRecycled;

    private BitmapRegionDecoder(long handle, int width, int height) {
        mReleaser = new Releaser(handle);
        mWidth = width;
        mHeight = height;
        synchronized (BitmapRegionDecoder.class) {
            if (sCleaner == null) {
                sCleaner = java.lang.ref.Cleaner.create();
            }
            sCleaner.register(this, mReleaser);
        }
    }

    private static BitmapRegionDecoder create(byte[] data) throws java.io.IOException {
        int[] size = new int[2];
        long handle = nCreate(data, size);
        if (handle == 0) {
            throw new java.io.IOException("Image format not supported");
        }
        return new BitmapRegionDecoder(handle, size[0], size[1]);
    }

    public static BitmapRegionDecoder newInstance(byte[] data, int offset, int length)
            throws java.io.IOException {
        if ((offset | length) < 0 || data.length < offset + length) {
            throw new ArrayIndexOutOfBoundsException();
        }
        return create(java.util.Arrays.copyOfRange(data, offset, offset + length));
    }

    @Deprecated
    public static BitmapRegionDecoder newInstance(byte[] data, int offset, int length,
            boolean isShareable) throws java.io.IOException {
        return newInstance(data, offset, length);
    }

    public static BitmapRegionDecoder newInstance(android.os.ParcelFileDescriptor pfd)
            throws java.io.IOException {
        return newInstance(pfd.getFileDescriptor(), false);
    }

    @Deprecated
    public static BitmapRegionDecoder newInstance(java.io.FileDescriptor fd, boolean isShareable)
            throws java.io.IOException {
        // Reads from the descriptor's current offset; the stream is not closed (the caller owns fd).
        return create(new java.io.FileInputStream(fd).readAllBytes());
    }

    public static BitmapRegionDecoder newInstance(java.io.InputStream is)
            throws java.io.IOException {
        if (is == null) {
            return null;
        }
        return create(is.readAllBytes());
    }

    @Deprecated
    public static BitmapRegionDecoder newInstance(java.io.InputStream is, boolean isShareable)
            throws java.io.IOException {
        return newInstance(is);
    }

    public static BitmapRegionDecoder newInstance(String pathName) throws java.io.IOException {
        try (java.io.InputStream in = new java.io.FileInputStream(pathName)) {
            return newInstance(in);
        }
    }

    @Deprecated
    public static BitmapRegionDecoder newInstance(String pathName, boolean isShareable)
            throws java.io.IOException {
        return newInstance(pathName);
    }

    public Bitmap decodeRegion(Rect rect, BitmapFactory.Options options) {
        synchronized (mLock) {
            checkRecycled("decodeRegion called on recycled region decoder");
            if (rect.right <= 0 || rect.bottom <= 0 || rect.left >= mWidth
                    || rect.top >= mHeight) {
                throw new IllegalArgumentException("rectangle is outside the image");
            }
            int sample = options != null ? Math.max(1, options.inSampleSize) : 1;
            int w = rect.width();
            int h = rect.height();
            int outW = sample > w ? 1 : w / sample;
            int outH = sample > h ? 1 : h / sample;
            // The part of rect inside the image, and where it lands in the output.
            Rect in = new Rect(Math.max(rect.left, 0), Math.max(rect.top, 0),
                    Math.min(rect.right, mWidth), Math.min(rect.bottom, mHeight));
            float ox = outW / (float) w;
            float oy = outH / (float) h;
            Rect dst = new Rect(Math.round((in.left - rect.left) * ox),
                    Math.round((in.top - rect.top) * oy), Math.round((in.right - rect.left) * ox),
                    Math.round((in.bottom - rect.top) * oy));
            boolean whole = in.equals(rect);
            if (whole) {
                dst.set(0, 0, outW, outH);
            }
            boolean mutable = options != null && options.inMutable;
            int[] info = new int[5];
            long bitmap = nDecodeRegion(mReleaser.handle, in.left, in.top, in.right, in.bottom,
                    Math.max(1, dst.width()), Math.max(1, dst.height()), mutable, info);
            if (bitmap == 0) {
                return null;
            }
            Bitmap part = Bitmap.fromDecode(bitmap, info, mutable,
                    Bitmap.defaultDensity());
            Bitmap out = part;
            if (!whole) { // ponytail: past the edge the result is mutable whatever inMutable says
                out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
                new Canvas(out).drawBitmap(part, dst.left, dst.top, null);
            }
            if (options != null) {
                options.outWidth = outW;
                options.outHeight = outH;
                options.outConfig = Bitmap.Config.ARGB_8888;
            }
            return out;
        }
    }

    public int getWidth() {
        synchronized (mLock) {
            checkRecycled("getWidth called on recycled region decoder");
            return mWidth;
        }
    }

    public int getHeight() {
        synchronized (mLock) {
            checkRecycled("getHeight called on recycled region decoder");
            return mHeight;
        }
    }

    public void recycle() {
        synchronized (mLock) {
            if (!mRecycled) {
                mReleaser.run();
                mRecycled = true;
            }
        }
    }

    public boolean isRecycled() {
        return mRecycled;
    }

    private void checkRecycled(String errorMessage) {
        if (mRecycled) {
            throw new IllegalStateException(errorMessage);
        }
    }

    private static native long nCreate(byte[] data, int[] outSize);

    /**
     * Decodes {@code [left, top, right, bottom)} (inside the image) scaled to
     * {@code outWidth x outHeight}; a bitmap handle or 0, with {@code outInfo} as
     * {@code BitmapFactory.nDecode}.
     */
    private static native long nDecodeRegion(long handle, int left, int top, int right,
            int bottom, int outWidth, int outHeight, boolean mutable, int[] outInfo);

    private static native void nFree(long handle);
}
