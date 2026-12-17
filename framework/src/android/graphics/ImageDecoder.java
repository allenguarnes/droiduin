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
import android.os.ParcelFileDescriptor;
import android.util.DisplayMetrics;
import android.util.Size;
import android.util.TypedValue;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Callable;

/**
 * AOSP's decoder API over {@link BitmapFactory}'s Skia decode: each decoder opens its source
 * once and decodes it from a file descriptor (or a range of one), an asset stream or bytes
 * ({@link Input}), so a file, asset or resource is never copied into a Java array, nor read
 * whole for its header; an animated GIF or WebP reads it natively too. The header gives the
 * {@link ImageInfo}, and the full decode samples down by a power of two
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

    /** Encoded image data, opened anew by each decoder made from it (AOSP: reusable). */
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

        /** Opens the encoded data for one decoder, which closes it. */
        abstract Input open() throws IOException;
    }

    /**
     * A decoder's opened source. Each decode (header, pixels) reads it again from the image's
     * start through a {@link BitmapFactory} native, which keeps the bytes it reads in native
     * memory only (the header's: only what the codec needs).
     */
    private abstract static class Input implements AutoCloseable {
        /** A {@link BitmapFactory} decode of the whole image. */
        abstract Bitmap decode(BitmapFactory.Options opts) throws IOException;

        /** A stream at the image's start, owned by this input (valid until its next use). */
        abstract InputStream rewind() throws IOException;

        /**
         * The image opened for {@link AnimatedImageDrawable}
         * ({@link AnimatedImageDrawable#openHandle}): its handle, 0 if it is none.
         */
        abstract long openAnimated(int[] info) throws IOException;

        @Override
        public void close() throws IOException {
        }

        /**
         * An input over {@code in}, which it takes ownership of: a plain file stream decodes
         * from its descriptor, an asset (or resource) stream is reset to its start for each
         * decode, as AOSP's {@code AssetInputStream} source; any other stream, and a file
         * stream that can't seek (a pipe), is read whole.
         */
        static Input of(InputStream in) throws IOException {
            Class<?> c = in.getClass();
            if (c == FileInputStream.class
                    || c == ParcelFileDescriptor.AutoCloseInputStream.class) {
                FileInputStream file = (FileInputStream) in;
                long start;
                try {
                    start = file.getChannel().position();
                } catch (IOException e) {
                    start = -1; // not seekable
                }
                if (start >= 0) {
                    return new Fd(file, file, start, -1);
                }
            } else if (in instanceof AssetManager.AssetInputStream) {
                return new Asset((AssetManager.AssetInputStream) in);
            }
            try (in) {
                byte[] data = in.readAllBytes();
                return new Bytes(data, 0, data.length);
            }
        }
    }

    /** {@code data[offset, offset + length)}. */
    private static final class Bytes extends Input {
        final byte[] mData;
        final int mOffset;
        final int mLength;

        Bytes(byte[] data, int offset, int length) {
            mData = data;
            mOffset = offset;
            mLength = length;
        }

        @Override
        Bitmap decode(BitmapFactory.Options opts) {
            return BitmapFactory.decodeByteArray(mData, mOffset, mLength, opts);
        }

        @Override
        InputStream rewind() {
            return new ByteArrayInputStream(mData, mOffset, mLength);
        }

        @Override
        long openAnimated(int[] info) {
            return AnimatedImageDrawable.openHandle(mData, mOffset, mLength, info);
        }
    }

    /**
     * A seekable file's bytes from {@code mStart}, {@code mLength} of them (to its end when
     * negative), decoded from its descriptor without moving its offset.
     */
    private static final class Fd extends Input {
        /** Closes the descriptor. */
        private final java.io.Closeable mOwner;
        private final FileInputStream mIn;
        private final long mStart;
        private final long mLength;

        Fd(java.io.Closeable owner, FileInputStream in, long start, long length) {
            mOwner = owner;
            mIn = in;
            mStart = start;
            mLength = length;
        }

        @Override
        Bitmap decode(BitmapFactory.Options opts) throws IOException {
            return BitmapFactory.decodeFileDescriptor(mIn.getFD(), mStart, mLength, opts);
        }

        @Override
        InputStream rewind() throws IOException {
            mIn.getChannel().position(mStart);
            return mLength < 0 ? mIn : limit(mIn, mLength);
        }

        @Override
        long openAnimated(int[] info) throws IOException {
            return AnimatedImageDrawable.openHandle(mIn.getFD(), mStart, mLength, info);
        }

        @Override
        public void close() throws IOException {
            mOwner.close();
        }
    }

    /** The first {@code length} bytes of {@code in}. */
    private static InputStream limit(InputStream in, long length) {
        return new java.io.FilterInputStream(in) {
            private long mLeft = length;

            @Override
            public int read() throws IOException {
                int b = mLeft > 0 ? super.read() : -1;
                if (b >= 0) {
                    mLeft--;
                }
                return b;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                if (mLeft <= 0) {
                    return len == 0 ? 0 : -1;
                }
                int n = super.read(b, off, (int) Math.min(len, mLeft));
                if (n > 0) {
                    mLeft -= n;
                }
                return n;
            }

            @Override
            public long skip(long n) throws IOException {
                long k = super.skip(Math.min(n, mLeft));
                mLeft -= k;
                return k;
            }
        };
    }

    /**
     * An {@code AssetInputStream}, marked at the image's start and decoded from its native
     * asset.
     */
    private static final class Asset extends Input {
        private final AssetManager.AssetInputStream mIn;

        Asset(AssetManager.AssetInputStream in) {
            mIn = in;
            in.mark(Integer.MAX_VALUE);
        }

        @Override
        Bitmap decode(BitmapFactory.Options opts) throws IOException {
            return BitmapFactory.decodeStream(rewind(), null, opts);
        }

        @Override
        InputStream rewind() throws IOException {
            mIn.reset();
            return mIn;
        }

        @Override
        long openAnimated(int[] info) throws IOException {
            rewind();
            return AnimatedImageDrawable.openHandle(mIn, info);
        }

        @Override
        public void close() throws IOException {
            mIn.close();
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
        Input open() {
            return new Bytes(mData, mOffset, mLength);
        }
    }

    private static final class ByteBufferSource extends Source {
        private final ByteBuffer mBuffer;

        ByteBufferSource(ByteBuffer buffer) {
            mBuffer = buffer;
        }

        /**
         * The bytes from the buffer's position to its limit, the buffer itself untouched: a
         * writable heap buffer's own array (as AOSP), else a copy.
         */
        @Override
        Input open() {
            ByteBuffer buffer = mBuffer.slice();
            if (buffer.hasArray()) {
                return new Bytes(buffer.array(), buffer.arrayOffset(), buffer.remaining());
            }
            byte[] data = new byte[buffer.remaining()];
            buffer.get(data);
            return new Bytes(data, 0, data.length);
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
        Input open() throws IOException {
            InputStream in = mResolver.openInputStream(mUri);
            if (in == null) {
                throw new FileNotFoundException(mUri.toString());
            }
            return Input.of(in);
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
        Input open() throws IOException {
            TypedValue value = new TypedValue();
            InputStream in = mResources.openRawResource(mResId, value);
            if (value.density == TypedValue.DENSITY_DEFAULT) {
                mResDensity = DisplayMetrics.DENSITY_DEFAULT;
            } else if (value.density != TypedValue.DENSITY_NONE) {
                mResDensity = value.density;
            }
            return Input.of(in);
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
        Input open() throws IOException {
            return Input.of(mAssets.open(mFileName));
        }
    }

    private static final class FileSource extends Source {
        private final File mFile;

        FileSource(File file) {
            mFile = file;
        }

        @Override
        Input open() throws IOException {
            return Input.of(new FileInputStream(mFile));
        }
    }

    private static final class CallableSource extends Source {
        private final Callable<AssetFileDescriptor> mCallable;

        CallableSource(Callable<AssetFileDescriptor> callable) {
            mCallable = callable;
        }

        @Override
        Input open() throws IOException {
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
            if (fd.getDeclaredLength() >= 0) {
                // Its range, decoded from the descriptor (a pipe's bounded stream is read whole).
                FileInputStream in = new FileInputStream(fd.getFileDescriptor());
                try {
                    in.getChannel().position();
                    return new Fd(fd, in, fd.getStartOffset(), fd.getDeclaredLength());
                } catch (IOException e) {
                    // Not seekable.
                }
            }
            return Input.of(fd.createInputStream());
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
    /** The opened source. */
    private final Input mInput;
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

    /** Opens {@code source} and reads its header; throws when it is not a decodable image. */
    private ImageDecoder(Source source) throws IOException {
        mSource = source;
        mInput = source.open();
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try {
            mInput.decode(bounds);
            if (bounds.outMimeType == null || bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                throw new DecodeException(DecodeException.SOURCE_MALFORMED_DATA,
                        "Failed to create image decoder: Input contained an error.", null,
                        source);
            }
        } catch (IOException | RuntimeException e) {
            mInput.close();
            throw e;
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
        if (mClosed) {
            return;
        }
        mClosed = true;
        try {
            mInput.close();
        } catch (IOException e) {
            // Nothing is left to read.
        }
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

    /**
     * GIF and WebP may hold several frames; counted once per decoder (false if the source
     * can't be read again).
     */
    private boolean isAnimated() {
        if (mAnimated == null) {
            boolean animated = false;
            if (mayAnimate()) {
                try {
                    int[] info = new int[5];
                    animated = AnimatedImageDrawable.isAnimated(mInput.openAnimated(info), info);
                } catch (IOException e) {
                    // Not animated as far as can be told; the decode reports the error.
                }
            }
            mAnimated = animated;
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
                int[] info = new int[5];
                AnimatedImageDrawable d = AnimatedImageDrawable.open(
                        decoder.mInput.openAnimated(info), info, decoder.mDesiredWidth,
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
    private int computeDensity(Source src) throws IOException {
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
        Bitmap out = Bitmap.createBitmap(width, height, bm.getConfig(), bm.hasAlpha());
        Canvas c = new Canvas(out);
        c.drawBitmap(bm, m, new Paint(Paint.FILTER_BITMAP_FLAG));
        c.setBitmap(null);
        return out;
    }

    /**
     * Whether the PNG carries a nine-patch chunk ({@code npTc}) before its pixels, where the
     * decode looks for it: its chunk headers are read and their data skipped.
     */
    private boolean isNinePatch() throws IOException {
        InputStream in = mInput.rewind();
        byte[] b = new byte[8];
        if (in.readNBytes(b, 0, 8) < 8) { // the signature
            return false;
        }
        while (in.readNBytes(b, 0, 8) == 8) {
            switch (be32(b, 4)) {
                case 0x6e705463: // npTc
                    return true;
                case 0x49444154: // IDAT
                case 0x49454e44: // IEND
                    return false;
                default:
                    break;
            }
            try {
                in.skipNBytes((be32(b, 0) & 0xffffffffL) + 4); // data and CRC
            } catch (EOFException e) {
                return false;
            }
        }
        return false;
    }

    private static int be32(byte[] b, int at) {
        return (b[at] & 0xff) << 24 | (b[at + 1] & 0xff) << 16 | (b[at + 2] & 0xff) << 8
                | (b[at + 3] & 0xff);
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
        if (mDecodeAsAlphaMask) {
            opts.inPreferredConfig = Bitmap.Config.ALPHA_8; // only a grayscale image is one
        }
        Bitmap bm = mInput.decode(opts);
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
                bm = bm.copy(bm.getConfig(), true);
            }
            int opacity = mPostProcessor.onPostProcess(new Canvas(bm));
            if (opacity == PixelFormat.OPAQUE) {
                bm.setHasAlpha(false);
            } else if (opacity != PixelFormat.UNKNOWN && opacity != PixelFormat.TRANSLUCENT
                    && opacity != PixelFormat.TRANSPARENT) {
                throw new IllegalArgumentException("Unsupported PixelFormat " + opacity);
            }
        } else if (mMutable && !bm.isMutable()) {
            bm = bm.copy(bm.getConfig(), true);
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
