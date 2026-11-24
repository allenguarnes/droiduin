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
 * Decodes rectangles of an image. The encoded bytes are kept; a region is cut from a whole-image
 * decode at the finest {@code inSampleSize} asked so far, which is cached. Output sizes follow
 * AOSP (subset / sample, at least 1), and a rectangle that reaches past the image keeps its
 * size with the outside left transparent.
 */
public final class BitmapRegionDecoder {
    private final Object mLock = new Object();
    private final byte[] mData;
    private final int mWidth;
    private final int mHeight;
    private boolean mRecycled;
    // ponytail: whole image decoded at the finest sample asked (sample 1 holds the full image);
    // a native Skia subset decode (SkAndroidCodec) would bound memory for huge images.
    private Bitmap mDecoded;
    private int mDecodedSample;

    private BitmapRegionDecoder(byte[] data, int width, int height) {
        mData = data;
        mWidth = width;
        mHeight = height;
    }

    private static BitmapRegionDecoder create(byte[] data) throws java.io.IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (o.outMimeType == null || o.outWidth <= 0 || o.outHeight <= 0) {
            throw new java.io.IOException("Image format not supported");
        }
        return new BitmapRegionDecoder(data, o.outWidth, o.outHeight);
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
            if (mDecoded == null || sample < mDecodedSample) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = sample;
                o.inScaled = false;
                Bitmap decoded = BitmapFactory.decodeByteArray(mData, 0, mData.length, o);
                if (decoded == null) {
                    return null;
                }
                if (mDecoded != null) {
                    mDecoded.recycle();
                }
                mDecoded = decoded;
                mDecodedSample = sample;
            }
            int w = rect.width();
            int h = rect.height();
            int outW = sample > w ? 1 : w / sample;
            int outH = sample > h ? 1 : h / sample;
            Bitmap out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
            // The part of rect inside the image, in image, output and cached-decode coordinates.
            Rect in = new Rect(Math.max(rect.left, 0), Math.max(rect.top, 0),
                    Math.min(rect.right, mWidth), Math.min(rect.bottom, mHeight));
            float sx = mDecoded.getWidth() / (float) mWidth;
            float sy = mDecoded.getHeight() / (float) mHeight;
            Rect src = new Rect(Math.round(in.left * sx), Math.round(in.top * sy),
                    Math.round(in.right * sx), Math.round(in.bottom * sy));
            float ox = outW / (float) w;
            float oy = outH / (float) h;
            RectF dst = new RectF((in.left - rect.left) * ox, (in.top - rect.top) * oy,
                    (in.right - rect.left) * ox, (in.bottom - rect.top) * oy);
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
            new Canvas(out).drawBitmap(mDecoded, src, dst, paint);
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
                if (mDecoded != null) {
                    mDecoded.recycle();
                    mDecoded = null;
                }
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
}
