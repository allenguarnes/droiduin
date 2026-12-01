/*
 * Copyright (C) 2017 The Android Open Source Project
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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/ImageDecoder.java @ android-15.0.0_r36

package android.graphics;

import android.content.ContentResolver;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.NinePatchDrawable;
import android.net.Uri;
import android.util.DisplayMetrics;
import android.util.Size;
import android.util.TypedValue;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Callable;

/**
 * AOSP's decoder API over {@link BitmapFactory}'s Skia decode: each source is read into memory,
 * the header gives the {@link ImageInfo}, and the full decode samples down by a power of two
 * before an exact filtered scale to the target size, then crops and post-processes. As AOSP,
 * the default and hardware allocators give an immutable HARDWARE bitmap (unless it must be
 * mutable or is an alpha mask), the software ones ARGB_8888 pixels. The EXIF
 * orientation (JPEG, WebP, PNG) is applied as AOSP's: sizes are those of the oriented image.
 * {@code decodeDrawable} gives an {@link AnimatedImageDrawable} for a GIF or WebP of more than
 * one frame, a bitmap drawable otherwise. Color spaces follow AOSP: the image's embedded one
 * (sRGB without one), or the target color space the pixels are converted into. Unpremultiplied
 * pixels, alpha masks and partial images are not honored; a scaled, cropped, oriented or
 * post-processed bitmap stays mutable.
 */
public final class ImageDecoder implements AutoCloseable {
    public static final int ALLOCATOR_DEFAULT = 0;
    public static final int ALLOCATOR_SOFTWARE = 1;
    public static final int ALLOCATOR_SHARED_MEMORY = 2;
    public static final int ALLOCATOR_HARDWARE = 3;
    public static final int MEMORY_POLICY_LOW_RAM = 0;
    public static final int MEMORY_POLICY_DEFAULT = 1;

    /** Encoded image data, read whole when a decoder is created. */
    public abstract static class Source {
        Source() {
        }

        Resources getResources() {
            return null;
        }

        int getDensity() {
            return Bitmap.DENSITY_NONE;
        }

        final int computeDstDensity() {
            Resources res = getResources();
            return res == null ? Bitmap.defaultDensity() : res.getDisplayMetrics().densityDpi;
        }

        /** The encoded bytes; {@code [0, length)} of the array unless overridden. */
        abstract byte[] read() throws IOException;

        int offset() {
            return 0;
        }

        int length(byte[] data) {
            return data.length;
        }
    }

    private static final class ByteArraySource extends Source {
        private final byte[] mData;
        private final int mOffset;
        private final int mLength;

        ByteArraySource(byte[] data, int offset, int length) {
            mData = data;
            mOffset = offset;
            mLength = length;
        }

        @Override
        byte[] read() {
            return mData;
        }

        @Override
        int offset() {
            return mOffset;
        }

        @Override
        int length(byte[] data) {
            return mLength;
        }
    }

    private static final class ByteBufferSource extends Source {
        private final ByteBuffer mBuffer;

        ByteBufferSource(ByteBuffer buffer) {
            mBuffer = buffer;
        }

        /** The bytes from the buffer's position to its limit; the buffer itself is untouched. */
        @Override
        byte[] read() {
            ByteBuffer buffer = mBuffer.slice();
            byte[] data = new byte[buffer.remaining()];
            buffer.get(data);
            return data;
        }
    }

    private static final class ContentResolverSource extends Source {
        private final ContentResolver mResolver;
        private final Uri mUri;

        ContentResolverSource(ContentResolver resolver, Uri uri) {
            mResolver = resolver;
            mUri = uri;
        }

        @Override
        byte[] read() throws IOException {
            try (InputStream in = mResolver.openInputStream(mUri)) {
                if (in == null) {
                    throw new FileNotFoundException(mUri.toString());
                }
                return in.readAllBytes();
            }
        }
    }

    private static final class ResourceSource extends Source {
        private final Resources mResources;
        private final int mResId;
        private volatile int mResDensity = Bitmap.DENSITY_NONE;

        ResourceSource(Resources res, int resId) {
            mResources = res;
            mResId = resId;
        }

        @Override
        Resources getResources() {
            return mResources;
        }

        @Override
        int getDensity() {
            return mResDensity;
        }

        @Override
        byte[] read() throws IOException {
            TypedValue value = new TypedValue();
            try (InputStream in = mResources.openRawResource(mResId, value)) {
                if (value.density == TypedValue.DENSITY_DEFAULT) {
                    mResDensity = DisplayMetrics.DENSITY_DEFAULT;
                } else if (value.density != TypedValue.DENSITY_NONE) {
                    mResDensity = value.density;
                }
                return in.readAllBytes();
            }
        }
    }

    private static final class AssetSource extends Source {
        private final AssetManager mAssets;
        private final String mFileName;

        AssetSource(AssetManager assets, String fileName) {
            mAssets = assets;
            mFileName = fileName;
        }

        @Override
        byte[] read() throws IOException {
            try (InputStream in = mAssets.open(mFileName)) {
                return in.readAllBytes();
            }
        }
    }

    private static final class FileSource extends Source {
        private final File mFile;

        FileSource(File file) {
            mFile = file;
        }

        @Override
        byte[] read() throws IOException {
            return java.nio.file.Files.readAllBytes(mFile.toPath());
        }
    }

    private static final class CallableSource extends Source {
        private final Callable<AssetFileDescriptor> mCallable;

        CallableSource(Callable<AssetFileDescriptor> callable) {
            mCallable = callable;
        }

        @Override
        byte[] read() throws IOException {
            AssetFileDescriptor fd;
            try {
                fd = mCallable.call();
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException(e);
            }
            if (fd == null) {
                throw new FileNotFoundException();
            }
            try (InputStream in = fd.createInputStream()) {
                return in.readAllBytes();
            }
        }
    }

    public static class ImageInfo {
        private final Size mSize;
        private final String mMimeType;

        private final ImageDecoder mDecoder;

        ImageInfo(Size size, String mimeType, ImageDecoder decoder) {
            mSize = size;
            mMimeType = mimeType;
            mDecoder = decoder;
        }

        public Size getSize() {
            return mSize;
        }

        public String getMimeType() {
            return mMimeType;
        }

        public boolean isAnimated() {
            return mDecoder.isAnimated();
        }

        /** The space the pixels decode to without a target: the image's own (AOSP). */
        public ColorSpace getColorSpace() {
            return mDecoder.mColorSpace;
        }
    }

    public static interface OnHeaderDecodedListener {
        public void onHeaderDecoded(ImageDecoder decoder, ImageInfo info, Source source);
    }

    public static final class DecodeException extends IOException {
        public static final int SOURCE_EXCEPTION = 1;
        public static final int SOURCE_INCOMPLETE = 2;
        public static final int SOURCE_MALFORMED_DATA = 3;

        private final int mError;
        private final Source mSource;

        DecodeException(int error, String msg, Throwable cause, Source source) {
            super(msg, cause);
            mError = error;
            mSource = source;
        }

        public int getError() {
            return mError;
        }

        public Source getSource() {
            return mSource;
        }
    }

    public static interface OnPartialImageListener {
        public boolean onPartialImage(DecodeException exception);
    }

    private final Source mSource;
    private final byte[] mData;
    private final int mOffset;
    private final int mLength;
    private final int mWidth;
    private final int mHeight;
    private final String mMimeType;
    /** The image's color space (its ICC profile's, sRGB without one). */
    private final ColorSpace mColorSpace;
    /** EXIF orientation, 1..8 (1 = as stored); {@link #mWidth}/{@link #mHeight} are oriented. */
    private final int mOrigin;
    /** Whether the image has more than one frame; null until asked. */
    private Boolean mAnimated;
    private boolean mClosed;

    private int mDesiredWidth;
    private int mDesiredHeight;
    private int mAllocator = ALLOCATOR_DEFAULT;
    private boolean mUnpremultipliedRequired;
    private boolean mMutable;
    private boolean mConserveMemory;
    private boolean mDecodeAsAlphaMask;
    private ColorSpace mDesiredColorSpace;
    private Rect mCropRect;
    private PostProcessor mPostProcessor;
    private OnPartialImageListener mOnPartialImageListener;

    /** Reads {@code source} and its header; throws when the data is not a decodable image. */
    private ImageDecoder(Source source) throws IOException {
        mSource = source;
        mData = source.read();
        mOffset = source.offset();
        mLength = source.length(mData);
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(mData, mOffset, mLength, bounds);
        if (bounds.outMimeType == null || bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new DecodeException(DecodeException.SOURCE_MALFORMED_DATA,
                    "Failed to create image decoder: Input contained an error.", null, source);
        }
        mOrigin = bounds.origin >= 1 && bounds.origin <= 8 ? bounds.origin : 1;
        boolean swap = mOrigin >= 5;
        mWidth = swap ? bounds.outHeight : bounds.outWidth;
        mHeight = swap ? bounds.outWidth : bounds.outHeight;
        mDesiredWidth = mWidth;
        mDesiredHeight = mHeight;
        mMimeType = bounds.outMimeType;
        mColorSpace = bounds.outColorSpace;
    }

    public static boolean isMimeTypeSupported(String mimeType) {
        Objects.requireNonNull(mimeType);
        switch (mimeType.toLowerCase(Locale.US)) {
            case "image/png":
            case "image/jpeg":
            case "image/webp":
            case "image/gif":
            case "image/bmp":
            case "image/x-ico":
            case "image/vnd.wap.wbmp":
                return true;
            default:
                return false;
        }
    }

    public static Source createSource(Resources res, int resId) {
        return new ResourceSource(res, resId);
    }

    public static Source createSource(ContentResolver cr, Uri uri) {
        return new ContentResolverSource(cr, uri);
    }

    public static Source createSource(AssetManager assets, String fileName) {
        return new AssetSource(assets, fileName);
    }

    public static Source createSource(byte[] data, int offset, int length)
            throws ArrayIndexOutOfBoundsException {
        if (data == null) {
            throw new NullPointerException("null byte[] in createSource!");
        }
        if (offset < 0 || length < 0 || offset >= data.length || offset + length > data.length) {
            throw new ArrayIndexOutOfBoundsException("invalid offset/length!");
        }
        return new ByteArraySource(data, offset, length);
    }

    public static Source createSource(byte[] data) {
        return createSource(data, 0, data.length);
    }

    public static Source createSource(ByteBuffer buffer) {
        return new ByteBufferSource(buffer);
    }

    public static Source createSource(File file) {
        return new FileSource(file);
    }

    public static Source createSource(Callable<AssetFileDescriptor> callable) {
        return new CallableSource(callable);
    }

    public void setTargetSize(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Dimensions must be positive! "
                    + "provided (" + width + ", " + height + ")");
        }
        mDesiredWidth = width;
        mDesiredHeight = height;
    }

    /** Skia's sampled dimensions: the size divided by {@code sampleSize}, at least 1. */
    public void setTargetSampleSize(int sampleSize) {
        if (sampleSize <= 0) {
            throw new IllegalArgumentException("sampleSize must be positive! "
                    + "provided " + sampleSize);
        }
        checkOpen();
        setTargetSize(Math.max(1, mWidth / sampleSize), Math.max(1, mHeight / sampleSize));
    }

    public void setAllocator(int allocator) {
        if (allocator < ALLOCATOR_DEFAULT || allocator > ALLOCATOR_HARDWARE) {
            throw new IllegalArgumentException("invalid allocator " + allocator);
        }
        mAllocator = allocator;
    }

    public int getAllocator() {
        return mAllocator;
    }

    public void setUnpremultipliedRequired(boolean unpremultipliedRequired) {
        mUnpremultipliedRequired = unpremultipliedRequired;
    }

    public boolean isUnpremultipliedRequired() {
        return mUnpremultipliedRequired;
    }

    public void setPostProcessor(PostProcessor postProcessor) {
        mPostProcessor = postProcessor;
    }

    public PostProcessor getPostProcessor() {
        return mPostProcessor;
    }

    public void setOnPartialImageListener(OnPartialImageListener listener) {
        mOnPartialImageListener = listener;
    }

    public OnPartialImageListener getOnPartialImageListener() {
        return mOnPartialImageListener;
    }

    public void setCrop(Rect subset) {
        mCropRect = subset;
    }

    public Rect getCrop() {
        return mCropRect;
    }

    public void setMutableRequired(boolean mutable) {
        mMutable = mutable;
    }

    public boolean isMutableRequired() {
        return mMutable;
    }

    public void setMemorySizePolicy(int policy) {
        mConserveMemory = policy == MEMORY_POLICY_LOW_RAM;
    }

    public int getMemorySizePolicy() {
        return mConserveMemory ? MEMORY_POLICY_LOW_RAM : MEMORY_POLICY_DEFAULT;
    }

    public void setDecodeAsAlphaMaskEnabled(boolean enabled) {
        mDecodeAsAlphaMask = enabled;
    }

    public boolean isDecodeAsAlphaMaskEnabled() {
        return mDecodeAsAlphaMask;
    }

    public void setTargetColorSpace(ColorSpace colorSpace) {
        mDesiredColorSpace = colorSpace;
    }

    @Override
    public void close() {
        mClosed = true;
    }

    private void checkOpen() {
        if (mClosed) {
            throw new IllegalStateException("Cannot use closed ImageDecoder!");
        }
    }

    /** AOSP {@code checkState}: the settings must describe a bitmap that can be made. */
    private void checkState() {
        checkOpen();
        Rect r = mCropRect;
        if (r != null) {
            if (r.width() <= 0 || r.height() <= 0) {
                throw new IllegalStateException("Subset " + r + " is empty/unsorted");
            }
            if (r.left < 0 || r.top < 0 || r.right > mDesiredWidth
                    || r.bottom > mDesiredHeight) {
                throw new IllegalStateException("Subset " + r + " not contained by "
                        + "scaled image bounds: (" + mDesiredWidth + " x " + mDesiredHeight
                        + ")");
            }
        }
        if (mAllocator == ALLOCATOR_HARDWARE) {
            if (mMutable) {
                throw new IllegalStateException("Cannot make mutable HARDWARE Bitmap!");
            }
            if (mDecodeAsAlphaMask) {
                throw new IllegalStateException("Cannot make HARDWARE Alpha mask Bitmap!");
            }
        }
        if (mPostProcessor != null && mUnpremultipliedRequired) {
            throw new IllegalStateException("Cannot draw to unpremultiplied pixels!");
        }
    }

    private ImageInfo info() {
        return new ImageInfo(new Size(mWidth, mHeight), mMimeType, this);
    }

    /** GIF and WebP may hold several frames; counted once per decoder. */
    private boolean isAnimated() {
        if (mAnimated == null) {
            mAnimated = mayAnimate() && AnimatedImageDrawable.isAnimated(mData, mOffset, mLength);
        }
        return mAnimated;
    }

    private boolean mayAnimate() {
        return mAnimated != Boolean.FALSE
                && (mMimeType.equals("image/gif") || mMimeType.equals("image/webp"));
    }

    public static Drawable decodeDrawable(Source src, OnHeaderDecodedListener listener)
            throws IOException {
        if (listener == null) {
            throw new IllegalArgumentException("listener cannot be null! "
                    + "Use decodeDrawable(Source) to not have a listener");
        }
        return decodeDrawableImpl(src, listener);
    }

    public static Drawable decodeDrawable(Source src) throws IOException {
        return decodeDrawableImpl(src, null);
    }

    private static Drawable decodeDrawableImpl(Source src, OnHeaderDecodedListener listener)
            throws IOException {
        try (ImageDecoder decoder = new ImageDecoder(src)) {
            if (listener != null) {
                listener.onHeaderDecoded(decoder, decoder.info(), src);
            }
            if (decoder.mUnpremultipliedRequired) {
                throw new IllegalStateException(
                        "Cannot decode a Drawable with unpremultiplied pixels!");
            }
            if (decoder.mMutable) {
                throw new IllegalStateException("Cannot decode a mutable Drawable!");
            }
            int srcDensity = decoder.computeDensity(src);
            if (decoder.mayAnimate()) {
                decoder.checkState();
                Picture post = null;
                if (decoder.mPostProcessor != null) {
                    post = new Picture();
                    decoder.mPostProcessor.onPostProcess(
                            post.beginRecording(decoder.mDesiredWidth, decoder.mDesiredHeight));
                    post.endRecording();
                }
                AnimatedImageDrawable d = AnimatedImageDrawable.open(decoder.mData,
                        decoder.mOffset, decoder.mLength, decoder.mDesiredWidth,
                        decoder.mDesiredHeight, decoder.mCropRect, post, srcDensity,
                        src.computeDstDensity());
                if (d != null) {
                    return d;
                }
            }
            Bitmap bm = decoder.decodeBitmapInternal();
            bm.setDensity(srcDensity);
            Resources res = src.getResources();
            byte[] np = bm.getNinePatchChunk();
            if (np != null && NinePatch.isNinePatchChunk(np)) {
                Rect padding = new Rect();
                NinePatch.readPadding(np, padding);
                return new NinePatchDrawable(res, bm, np, padding, null);
            }
            return new BitmapDrawable(res, bm);
        }
    }

    public static Bitmap decodeBitmap(Source src, OnHeaderDecodedListener listener)
            throws IOException {
        if (listener == null) {
            throw new IllegalArgumentException("listener cannot be null! "
                    + "Use decodeBitmap(Source) to not have a listener");
        }
        return decodeBitmapImpl(src, listener);
    }

    public static Bitmap decodeBitmap(Source src) throws IOException {
        return decodeBitmapImpl(src, null);
    }

    private static Bitmap decodeBitmapImpl(Source src, OnHeaderDecodedListener listener)
            throws IOException {
        try (ImageDecoder decoder = new ImageDecoder(src)) {
            if (listener != null) {
                listener.onHeaderDecoded(decoder, decoder.info(), src);
            }
            int srcDensity = decoder.computeDensity(src);
            Bitmap bm = decoder.decodeBitmapInternal();
            bm.setDensity(srcDensity);
            return bm;
        }
    }

    /**
     * AOSP {@code computeDensity}: a source with a density other than the display's scales to
     * it, unless the caller resized; returns the density the bitmap gets.
     */
    private int computeDensity(Source src) {
        if (mWidth != mDesiredWidth || mHeight != mDesiredHeight) {
            return Bitmap.DENSITY_NONE;
        }
        int srcDensity = src.getDensity();
        if (srcDensity == Bitmap.DENSITY_NONE) {
            return srcDensity;
        }
        if (mPostProcessor == null && mMimeType.equals("image/png") && isNinePatch()) {
            return srcDensity;
        }
        int dstDensity = src.computeDstDensity();
        // Only downscales: AOSP skips upscaling for apps targeting P or later, as all apps here
        // are treated.
        if (srcDensity >= dstDensity) {
            if (srcDensity == dstDensity) {
                return srcDensity;
            }
            float scale = (float) dstDensity / srcDensity;
            setTargetSize(Math.max((int) (mWidth * scale + 0.5f), 1),
                    Math.max((int) (mHeight * scale + 0.5f), 1));
            return dstDensity;
        }
        return srcDensity;
    }

    /**
     * {@code bm} (as stored) turned to EXIF orientation {@code origin} and scaled to
     * {@code width} x {@code height} (oriented) in one filtered draw; the matrices are Skia's
     * {@code SkEncodedOriginToMatrix}.
     */
    static Bitmap orient(Bitmap bm, int origin, int width, int height) {
        float w = bm.getWidth();
        float h = bm.getHeight();
        // x' = a x + b y + c, y' = d x + e y + f, onto the oriented image at stored scale.
        float[] v;
        switch (origin) {
            case 2: v = new float[] {-1, 0, w, 0, 1, 0}; break; // mirrored horizontally
            case 3: v = new float[] {-1, 0, w, 0, -1, h}; break; // rotated 180
            case 4: v = new float[] {1, 0, 0, 0, -1, h}; break; // mirrored vertically
            case 5: v = new float[] {0, 1, 0, 1, 0, 0}; break; // transposed
            case 6: v = new float[] {0, -1, h, 1, 0, 0}; break; // rotated 90 clockwise
            case 7: v = new float[] {0, -1, h, -1, 0, w}; break; // transversed
            case 8: v = new float[] {0, 1, 0, -1, 0, w}; break; // rotated 270 clockwise
            default: return bm;
        }
        Matrix m = new Matrix();
        m.setValues(new float[] {v[0], v[1], v[2], v[3], v[4], v[5], 0, 0, 1});
        float ow = origin >= 5 ? h : w;
        float oh = origin >= 5 ? w : h;
        m.postScale(width / ow, height / oh);
        Bitmap out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, bm.hasAlpha());
        Canvas c = new Canvas(out);
        c.drawBitmap(bm, m, new Paint(Paint.FILTER_BITMAP_FLAG));
        c.setBitmap(null);
        return out;
    }

    /** Whether the PNG carries a nine-patch chunk ({@code npTc}). */
    private boolean isNinePatch() {
        for (int i = mOffset, end = mOffset + mLength - 4; i < end; i++) {
            if (mData[i] == 'n' && mData[i + 1] == 'p' && mData[i + 2] == 'T'
                    && mData[i + 3] == 'c') {
                return true;
            }
        }
        return false;
    }

    private Bitmap decodeBitmapInternal() throws IOException {
        checkState();
        boolean resize = mDesiredWidth != mWidth || mDesiredHeight != mHeight;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inMutable = mMutable && !resize && mCropRect == null && mPostProcessor == null;
        opts.inScaled = false;
        int sample = 1;
        while (mWidth / (sample * 2) >= mDesiredWidth && mHeight / (sample * 2) >= mDesiredHeight) {
            sample *= 2;
        }
        if (mOrigin != 1) {
            opts.inMutable = false;
        }
        opts.inSampleSize = sample;
        opts.inPreferredColorSpace = mDesiredColorSpace;
        Bitmap bm = BitmapFactory.decodeByteArray(mData, mOffset, mLength, opts);
        if (bm == null) {
            DecodeException e = new DecodeException(DecodeException.SOURCE_INCOMPLETE,
                    "Input was incomplete.", null, mSource);
            if (mOnPartialImageListener != null) {
                mOnPartialImageListener.onPartialImage(e);
            }
            throw e;
        }
        if (mOrigin != 1) {
            bm = orient(bm, mOrigin, mDesiredWidth, mDesiredHeight);
        } else if (bm.getWidth() != mDesiredWidth || bm.getHeight() != mDesiredHeight) {
            bm = Bitmap.createScaledBitmap(bm, mDesiredWidth, mDesiredHeight, true);
        }
        Rect crop = mCropRect;
        if (crop != null) {
            bm = Bitmap.createBitmap(bm, crop.left, crop.top, crop.width(), crop.height());
        }
        if (mPostProcessor != null) {
            if (!bm.isMutable()) {
                bm = bm.copy(Bitmap.Config.ARGB_8888, true);
            }
            int opacity = mPostProcessor.onPostProcess(new Canvas(bm));
            if (opacity == PixelFormat.OPAQUE) {
                bm.setHasAlpha(false);
            } else if (opacity != PixelFormat.UNKNOWN && opacity != PixelFormat.TRANSLUCENT
                    && opacity != PixelFormat.TRANSPARENT) {
                throw new IllegalArgumentException("Unsupported PixelFormat " + opacity);
            }
        } else if (mMutable && !bm.isMutable()) {
            bm = bm.copy(Bitmap.Config.ARGB_8888, true);
        }
        // AOSP: the default and hardware allocators give a HARDWARE bitmap unless it must be
        // mutable or is an alpha mask (ImageDecoder.cpp `isHardware`).
        if (!mMutable && !mDecodeAsAlphaMask && bm.getConfig() != Bitmap.Config.ALPHA_8
                && bm.getConfig() != Bitmap.Config.HARDWARE
                && (mAllocator == ALLOCATOR_DEFAULT || mAllocator == ALLOCATOR_HARDWARE)) {
            bm.makeHardware();
        }
        return bm;
    }
}
