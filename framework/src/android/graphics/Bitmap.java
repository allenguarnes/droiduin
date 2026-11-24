/*
 * Copyright (C) 2006 The Android Open Source Project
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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/Bitmap.java @ android-15.0.0_r36

package android.graphics;

import droiduin.Internal;
import droiduin.graphics.DisplayList;

/**
 * Pixels in a native Skia bitmap ({@code natives/graphics/bitmap.rs}). The handle is reference
 * counted natively: decoded resource images share one handle target process-wide, and a
 * recorded frame keeps its own reference to the image, so {@link #recycle} only drops this
 * object's reference. Drawing a bitmap records an index into the display list's object table;
 * replay draws the native image with no pixel copy.
 *
 * <p>Only N32 (ARGB_8888) pixels come from decoding; {@code createBitmap} honors ALPHA_8,
 * RGB_565, ARGB_4444, RGBA_F16 and RGBA_1010102 natively (HARDWARE is plain ARGB_8888). Color
 * spaces, gainmaps and parceling are not implemented.
 */
public final class Bitmap implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.graphics.Bitmap> CREATOR = null;
    public static final int DENSITY_NONE = 0;

    private static volatile int sDefaultDensity = 160;
    private static java.lang.ref.Cleaner sCleaner;

    /** Frees the native handle once: from {@link #recycle} or after the bitmap is collected. */
    private static final class Releaser implements Runnable {
        long handle;

        Releaser(long handle) {
            this.handle = handle;
        }

        @Override
        public void run() {
            synchronized (DisplayList.HANDLE_LOCK) {
                if (handle != 0) {
                    nFree(handle);
                    handle = 0;
                }
            }
        }
    }

    private final Releaser mReleaser;
    private final int mWidth;
    private final int mHeight;
    private final Config mConfig;
    private final boolean mMutable;
    private boolean mHasAlpha;
    private boolean mHasMipMap;
    private int mDensity;
    /** Kept, never applied: an SDR display shows the base image on Android too. */
    private android.graphics.Gainmap mGainmap;
    private int mGenerationId = 1;
    private boolean mChunkLoaded;
    private byte[] mChunk;

    /** Object table index of this bitmap in {@link #mListOwner}'s current recording. */
    private DisplayList mListOwner;
    private int mListGeneration;
    private int mListIndex;

    /** The canvas with draws not yet replayed into these pixels; guarded by {@code this}. */
    private Canvas mWriter;

    private Bitmap(long handle, int width, int height, Config config, boolean mutable,
            boolean hasAlpha, int density, int chunkLength) {
        mReleaser = new Releaser(handle);
        mWidth = width;
        mHeight = height;
        mConfig = config;
        mMutable = mutable;
        mHasAlpha = hasAlpha;
        mDensity = density;
        mChunkLoaded = chunkLength == 0;
        cleaner().register(this, mReleaser);
    }

    private static synchronized java.lang.ref.Cleaner cleaner() {
        if (sCleaner == null) {
            sCleaner = java.lang.ref.Cleaner.create();
        }
        return sCleaner;
    }

    /**
     * Wraps a new native handle from a decode (see {@code BitmapFactory.nDecode}):
     * {@code info} is {@code [width, height, opaque, chunk length]}.
     */
    @Internal
    public static Bitmap fromDecode(long handle, int[] info, boolean mutable, int density) {
        return new Bitmap(handle, info[0], info[1], Config.ARGB_8888, mutable, info[2] == 0,
                density, info[3]);
    }

    /** Density new bitmaps get: the device density, set by Resources. */
    @Internal
    public static void setDefaultDensity(int density) {
        sDefaultDensity = density;
    }

    @Internal
    public static int defaultDensity() {
        return sDefaultDensity;
    }

    /** The native handle (0 once recycled); read it only under {@link DisplayList#HANDLE_LOCK}. */
    @Internal
    public long nativeHandle() {
        return mReleaser.handle;
    }

    /**
     * The object table index of this bitmap in {@code list}'s recording {@code generation}, or -1.
     * Cached on the bitmap so drawing the same bitmap again costs no lookup.
     */
    @Internal
    public int listIndex(DisplayList list, int generation) {
        return mListOwner == list && mListGeneration == generation ? mListIndex : -1;
    }

    @Internal
    public void setListIndex(DisplayList list, int generation, int index) {
        mListOwner = list;
        mListGeneration = generation;
        mListIndex = index;
    }

    /** Throws as AOSP when drawing a recycled bitmap. */
    @Internal
    public void checkDrawable() {
        if (mReleaser.handle == 0) {
            throw new RuntimeException("Canvas: trying to use a recycled bitmap " + this);
        }
    }

    private void checkRecycled(String message) {
        if (mReleaser.handle == 0) {
            throw new IllegalStateException(message);
        }
    }

    private void checkMutable() {
        if (!mMutable) {
            throw new IllegalStateException();
        }
    }

    void touched() {
        mGenerationId++;
    }

    /**
     * {@code canvas} has pending draws for these pixels; another canvas's pending draws are
     * flushed first so the order holds. Called with {@code this} locked.
     */
    void addWriter(Canvas canvas) {
        if (mWriter != null && mWriter != canvas) {
            mWriter.flush();
        }
        mWriter = canvas;
    }

    /** Called with {@code this} locked by a canvas about to replay its pending draws. */
    void dropWriter(Canvas canvas) {
        if (mWriter == canvas) {
            mWriter = null;
        }
    }

    /**
     * Replays a bitmap canvas's pending draws into these pixels. Every path that reads the pixels
     * calls this first, outside {@link DisplayList#HANDLE_LOCK} (lock order: bitmap, then
     * handles).
     */
    @Internal
    public void syncPending() {
        synchronized (this) {
            if (mWriter != null) {
                mWriter.flush();
            }
        }
    }

    private static Bitmap wrapNew(long handle, int width, int height, Config config,
            boolean hasAlpha, int density) {
        if (handle == 0) {
            throw new OutOfMemoryError("cannot allocate a " + width + "x" + height + " bitmap");
        }
        return new Bitmap(handle, width, height, config, true, hasAlpha, density, 0);
    }

    // ---- creation ----

    public static Bitmap createBitmap(int width, int height, Config config) {
        return createBitmap(width, height, config, true);
    }

    public static Bitmap createBitmap(int width, int height, Config config, boolean hasAlpha) {
        return create(null, width, height, config, hasAlpha);
    }

    public static Bitmap createBitmap(int width, int height, Config config, boolean hasAlpha,
            ColorSpace colorSpace) {
        return create(null, width, height, config, hasAlpha);
    }

    public static Bitmap createBitmap(android.util.DisplayMetrics display, int width, int height,
            Config config) {
        return create(display, width, height, config, true);
    }

    public static Bitmap createBitmap(android.util.DisplayMetrics display, int width, int height,
            Config config, boolean hasAlpha) {
        return create(display, width, height, config, hasAlpha);
    }

    public static Bitmap createBitmap(android.util.DisplayMetrics display, int width, int height,
            Config config, boolean hasAlpha, ColorSpace colorSpace) {
        return create(display, width, height, config, hasAlpha);
    }

    private static Bitmap create(android.util.DisplayMetrics display, int width, int height,
            Config config, boolean hasAlpha) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("width and height must be > 0");
        }
        if (config == null) {
            throw new NullPointerException("config is null");
        }
        boolean alpha = hasAlpha || config == Config.ALPHA_8;
        long h = nCreate(width, height, config.ordinal(), alpha);
        int density = display != null ? display.densityDpi : sDefaultDensity;
        return wrapNew(h, width, height, config, alpha, density);
    }

    public static Bitmap createBitmap(int[] colors, int offset, int stride, int width,
            int height, Config config) {
        return createBitmap(null, colors, offset, stride, width, height, config);
    }

    public static Bitmap createBitmap(android.util.DisplayMetrics display, int[] colors,
            int offset, int stride, int width, int height, Config config) {
        Bitmap b = create(display, width, height, config, true);
        b.setPixelsUnchecked(colors, offset, stride, 0, 0, width, height);
        return b;
    }

    public static Bitmap createBitmap(int[] colors, int width, int height, Config config) {
        return createBitmap(null, colors, 0, width, width, height, config);
    }

    public static Bitmap createBitmap(android.util.DisplayMetrics display, int[] colors,
            int width, int height, Config config) {
        return createBitmap(display, colors, 0, width, width, height, config);
    }

    public static Bitmap createBitmap(Bitmap src) {
        return createBitmap(src, 0, 0, src.getWidth(), src.getHeight());
    }

    public static Bitmap createBitmap(Bitmap source, int x, int y, int width, int height) {
        return createBitmap(source, x, y, width, height, null, false);
    }

    /** Subsets copy pixels; a non-identity matrix is supported for pure scales only. */
    public static Bitmap createBitmap(Bitmap source, int x, int y, int width, int height,
            Matrix m, boolean filter) {
        if (x < 0 || y < 0 || width <= 0 || height <= 0 || x + width > source.getWidth()
                || y + height > source.getHeight()) {
            throw new IllegalArgumentException("invalid subset " + x + "," + y + " " + width
                    + "x" + height);
        }
        source.checkRecycled("Can't call createBitmap on a recycled bitmap");
        boolean whole = x == 0 && y == 0 && width == source.mWidth && height == source.mHeight;
        if (whole && (m == null || m.isIdentity()) && !source.mMutable) {
            return source;
        }
        Bitmap sub = source;
        if (!whole) {
            int[] px = new int[width * height];
            source.getPixels(px, 0, width, x, y, width, height);
            sub = create(null, width, height, Config.ARGB_8888, true);
            sub.setPixelsUnchecked(px, 0, width, 0, 0, width, height);
            sub.mDensity = source.mDensity;
        }
        if (m != null && !m.isIdentity()) {
            float[] v = new float[9];
            m.getValues(v);
            if (v[Matrix.MSKEW_X] != 0 || v[Matrix.MSKEW_Y] != 0 || v[Matrix.MPERSP_0] != 0
                    || v[Matrix.MPERSP_1] != 0) {
                throw new droiduin.NotImplemented(
                        "android.graphics.Bitmap#createBitmap with a rotating matrix");
            }
            int w = Math.max(1, Math.round(width * Math.abs(v[Matrix.MSCALE_X])));
            int h = Math.max(1, Math.round(height * Math.abs(v[Matrix.MSCALE_Y])));
            return createScaledBitmap(sub, w, h, filter);
        }
        return sub == source ? source.copy(Config.ARGB_8888, true) : sub;
    }

    public static Bitmap createScaledBitmap(Bitmap src, int dstWidth, int dstHeight,
            boolean filter) {
        if (dstWidth <= 0 || dstHeight <= 0) {
            throw new IllegalArgumentException("width and height must be > 0");
        }
        if (!src.mMutable && dstWidth == src.mWidth && dstHeight == src.mHeight) {
            return src;
        }
        long h;
        src.syncPending();
        synchronized (DisplayList.HANDLE_LOCK) {
            src.checkRecycled("Can't call createScaledBitmap on a recycled bitmap");
            h = nCopy(src.mReleaser.handle, dstWidth, dstHeight, filter);
        }
        return wrapNew(h, dstWidth, dstHeight, Config.ARGB_8888, src.mHasAlpha, src.mDensity);
    }

    /** Copies to ARGB_8888 whatever {@code config} asks (HARDWARE included). */
    public Bitmap copy(Config config, boolean isMutable) {
        long h;
        syncPending();
        synchronized (DisplayList.HANDLE_LOCK) {
            checkRecycled("Can't copy a recycled bitmap");
            h = nCopy(mReleaser.handle, mWidth, mHeight, false);
        }
        if (h == 0) {
            return null;
        }
        return new Bitmap(h, mWidth, mHeight, Config.ARGB_8888, isMutable, mHasAlpha, mDensity, 0);
    }

    // ---- properties ----

    public int getWidth() {
        return mWidth;
    }

    public int getHeight() {
        return mHeight;
    }

    public Config getConfig() {
        return mConfig;
    }

    public int getDensity() {
        return mDensity;
    }

    public void setDensity(int density) {
        mDensity = density;
    }

    public int getGenerationId() {
        return mGenerationId;
    }

    public boolean isMutable() {
        return mMutable;
    }

    public boolean isPremultiplied() {
        return mConfig != Config.RGB_565 && mHasAlpha;
    }

    public void setPremultiplied(boolean premultiplied) {
        // Pixels are always stored premultiplied.
    }

    public boolean hasAlpha() {
        return mHasAlpha;
    }

    public void setHasAlpha(boolean hasAlpha) {
        mHasAlpha = hasAlpha;
    }

    public boolean hasMipMap() {
        return mHasMipMap;
    }

    public void setHasMipMap(boolean hasMipMap) {
        mHasMipMap = hasMipMap;
    }

    public boolean isRecycled() {
        return mReleaser.handle == 0;
    }

    public void recycle() {
        synchronized (this) {
            if (mWriter != null) {
                mWriter.discard();
                mWriter = null;
            }
        }
        mReleaser.run();
        mChunk = null;
    }

    public void prepareToDraw() {
    }

    private int bytesPerPixel() {
        switch (mConfig) {
            case ALPHA_8:
                return 1;
            case RGB_565:
            case ARGB_4444:
                return 2;
            case RGBA_F16:
                return 8;
            default:
                return 4;
        }
    }

    public int getRowBytes() {
        return mWidth * bytesPerPixel();
    }

    public int getByteCount() {
        return getRowBytes() * mHeight;
    }

    public int getAllocationByteCount() {
        return getByteCount();
    }

    public byte[] getNinePatchChunk() {
        if (!mChunkLoaded) {
            synchronized (DisplayList.HANDLE_LOCK) {
                if (mReleaser.handle != 0) {
                    mChunk = nNinePatchChunk(mReleaser.handle);
                }
            }
            mChunkLoaded = true;
        }
        return mChunk;
    }

    /** AOSP {@code Bitmap.scaleFromDensity}. */
    static int scaleFromDensity(int size, int sdensity, int tdensity) {
        if (sdensity == DENSITY_NONE || tdensity == DENSITY_NONE || sdensity == tdensity) {
            return size;
        }
        return ((size * tdensity) + (sdensity >> 1)) / sdensity;
    }

    public int getScaledWidth(Canvas canvas) {
        return scaleFromDensity(mWidth, mDensity, canvas.getDensity());
    }

    public int getScaledHeight(Canvas canvas) {
        return scaleFromDensity(mHeight, mDensity, canvas.getDensity());
    }

    public int getScaledWidth(android.util.DisplayMetrics metrics) {
        return scaleFromDensity(mWidth, mDensity, metrics.densityDpi);
    }

    public int getScaledHeight(android.util.DisplayMetrics metrics) {
        return scaleFromDensity(mHeight, mDensity, metrics.densityDpi);
    }

    public int getScaledWidth(int targetDensity) {
        return scaleFromDensity(mWidth, mDensity, targetDensity);
    }

    public int getScaledHeight(int targetDensity) {
        return scaleFromDensity(mHeight, mDensity, targetDensity);
    }

    public int describeContents() {
        return 0;
    }

    // ---- pixels ----

    private void checkXY(int x, int y) {
        if (x < 0 || x >= mWidth) {
            throw new IllegalArgumentException("x must be >= 0 and < bitmap.width()");
        }
        if (y < 0 || y >= mHeight) {
            throw new IllegalArgumentException("y must be >= 0 and < bitmap.height()");
        }
    }

    /** AOSP {@code checkPixelsAccess}. */
    private void checkPixelsAccess(int x, int y, int width, int height, int offset, int stride,
            int[] pixels) {
        if (x < 0 || y < 0 || width < 0 || height < 0) {
            throw new IllegalArgumentException("x, y, width and height must be >= 0");
        }
        if (x + width > mWidth) {
            throw new IllegalArgumentException("x + width must be <= bitmap.width()");
        }
        if (y + height > mHeight) {
            throw new IllegalArgumentException("y + height must be <= bitmap.height()");
        }
        if (Math.abs(stride) < width) {
            throw new IllegalArgumentException("abs(stride) must be >= width");
        }
        int lastScanline = offset + (height - 1) * stride;
        int length = pixels.length;
        if (offset < 0 || (offset + width > length) || lastScanline < 0
                || (lastScanline + width > length)) {
            throw new ArrayIndexOutOfBoundsException();
        }
    }

    public int getPixel(int x, int y) {
        syncPending();
        synchronized (DisplayList.HANDLE_LOCK) {
            checkRecycled("Can't call getPixel() on a recycled bitmap");
            checkXY(x, y);
            return nGetPixel(mReleaser.handle, x, y);
        }
    }

    public void getPixels(int[] pixels, int offset, int stride, int x, int y, int width,
            int height) {
        syncPending();
        synchronized (DisplayList.HANDLE_LOCK) {
            checkRecycled("Can't call getPixels() on a recycled bitmap");
            if (width == 0 || height == 0) {
                return;
            }
            checkPixelsAccess(x, y, width, height, offset, stride, pixels);
            nGetPixels(mReleaser.handle, pixels, offset, stride, x, y, width, height);
        }
    }

    public void setPixel(int x, int y, int color) {
        syncPending();
        synchronized (DisplayList.HANDLE_LOCK) {
            checkRecycled("Can't call setPixel() on a recycled bitmap");
            checkMutable();
            checkXY(x, y);
            nSetPixel(mReleaser.handle, x, y, color);
        }
        touched();
    }

    public void setPixels(int[] pixels, int offset, int stride, int x, int y, int width,
            int height) {
        checkRecycled("Can't call setPixels() on a recycled bitmap");
        checkMutable();
        if (width == 0 || height == 0) {
            return;
        }
        checkPixelsAccess(x, y, width, height, offset, stride, pixels);
        setPixelsUnchecked(pixels, offset, stride, x, y, width, height);
    }

    private void setPixelsUnchecked(int[] pixels, int offset, int stride, int x, int y,
            int width, int height) {
        syncPending();
        synchronized (DisplayList.HANDLE_LOCK) {
            nSetPixels(mReleaser.handle, pixels, offset, stride, x, y, width, height);
        }
        touched();
    }

    public void eraseColor(int c) {
        syncPending();
        synchronized (DisplayList.HANDLE_LOCK) {
            checkRecycled("Can't erase a recycled bitmap");
            checkMutable();
            nErase(mReleaser.handle, c);
        }
        touched();
    }

    public boolean sameAs(Bitmap other) {
        if (this == other) {
            return true;
        }
        if (other == null || other.mWidth != mWidth || other.mHeight != mHeight
                || other.mConfig != mConfig || isRecycled() || other.isRecycled()) {
            return false;
        }
        int[] a = new int[mWidth];
        int[] b = new int[mWidth];
        for (int y = 0; y < mHeight; y++) {
            getPixels(a, 0, mWidth, 0, y, mWidth, 1);
            other.getPixels(b, 0, mWidth, 0, y, mWidth, 1);
            if (!java.util.Arrays.equals(a, b)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String toString() {
        return "Bitmap{" + mWidth + "x" + mHeight + " " + mConfig + "}";
    }

    public enum CompressFormat {
        JPEG, PNG, @Deprecated WEBP, WEBP_LOSSY, WEBP_LOSSLESS;
    }

    /** Ordinals are the native config table's (AOSP order). */
    public enum Config {
        ALPHA_8, RGB_565, @Deprecated ARGB_4444, ARGB_8888, RGBA_F16, HARDWARE, RGBA_1010102;
    }

    private static native long nCreate(int width, int height, int config, boolean hasAlpha);

    private static native void nFree(long handle);

    private static native long nCopy(long handle, int width, int height, boolean filter);

    private static native int nGetPixel(long handle, int x, int y);

    private static native void nSetPixel(long handle, int x, int y, int color);

    private static native void nGetPixels(long handle, int[] out, int offset, int stride, int x,
            int y, int width, int height);

    private static native void nSetPixels(long handle, int[] colors, int offset, int stride,
            int x, int y, int width, int height);

    private static native void nErase(long handle, int color);

    private static native byte[] nNinePatchChunk(long handle);

    private static native byte[] nCompress(long handle, int format, int quality);

    /**
     * A bitmap safe to share across processes: this one when it is immutable, else an
     * immutable copy. Every bitmap here lives in process memory, so nothing is moved to
     * shared memory; the immutability is what callers rely on.
     */
    public android.graphics.Bitmap asShared() {
        if (!mMutable) {
            checkRecycled("Can't share a recycled bitmap");
            return this;
        }
        final Bitmap copy = copy(getConfig(), false);
        if (copy == null) {
            throw new RuntimeException("Failed to create shared Bitmap!");
        }
        return copy;
    }
    /** Encodes through Skia's PNG, JPEG and WebP encoders. */
    public boolean compress(CompressFormat format, int quality, java.io.OutputStream stream) {
        if (stream == null) throw new NullPointerException();
        if (quality < 0 || quality > 100) {
            throw new IllegalArgumentException("quality must be 0..100");
        }
        syncPending();
        byte[] data;
        synchronized (DisplayList.HANDLE_LOCK) {
            checkRecycled("Can't compress a recycled bitmap");
            data = nCompress(mReleaser.handle, format.ordinal(), quality);
        }
        if (data == null) return false;
        try {
            stream.write(data);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }
    public void copyPixelsFromBuffer(java.nio.Buffer p0) {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#copyPixelsFromBuffer(java.nio.Buffer)");
    }
    public void copyPixelsToBuffer(java.nio.Buffer p0) {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#copyPixelsToBuffer(java.nio.Buffer)");
    }
    public static android.graphics.Bitmap createBitmap(android.graphics.Picture p0) {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#createBitmap(android.graphics.Picture)");
    }
    public static android.graphics.Bitmap createBitmap(android.graphics.Picture p0, int p1, int p2, android.graphics.Bitmap.Config p3) {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#createBitmap(android.graphics.Picture,int,int,android.graphics.Bitmap.Config)");
    }
    public void eraseColor(long p0) {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#eraseColor(long)");
    }
    /** An ALPHA_8 copy of this bitmap's alpha channel. */
    public android.graphics.Bitmap extractAlpha() {
        return extractAlpha(null, null);
    }
    // ponytail: the paint's mask filter (AOSP blurs the alpha and grows the bitmap, reporting
    // the shift in offsetXY) is ignored: the alpha comes back unblurred at offset 0,0.
    public android.graphics.Bitmap extractAlpha(android.graphics.Paint p0, int[] p1) {
        int w = getWidth();
        int h = getHeight();
        int[] px = new int[w * h];
        getPixels(px, 0, w, 0, 0, w, h);
        Bitmap out = createBitmap(w, h, Config.ALPHA_8);
        out.setPixels(px, 0, w, 0, 0, w, h);
        out.setDensity(getDensity());
        if (p1 != null) {
            p1[0] = 0;
            p1[1] = 0;
        }
        return out;
    }
    public android.graphics.Color getColor(int p0, int p1) {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#getColor(int,int)");
    }
    public android.graphics.ColorSpace getColorSpace() {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#getColorSpace()");
    }
    public android.graphics.Gainmap getGainmap() {
        return mGainmap;
    }
    public android.hardware.HardwareBuffer getHardwareBuffer() {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#getHardwareBuffer()");
    }
    public boolean hasGainmap() {
        return mGainmap != null;
    }
    public void reconfigure(int p0, int p1, android.graphics.Bitmap.Config p2) {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#reconfigure(int,int,android.graphics.Bitmap.Config)");
    }
    public void setColorSpace(android.graphics.ColorSpace p0) {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#setColorSpace(android.graphics.ColorSpace)");
    }
    public void setConfig(android.graphics.Bitmap.Config p0) {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#setConfig(android.graphics.Bitmap.Config)");
    }
    public void setGainmap(android.graphics.Gainmap p0) {
        mGainmap = p0;
    }
    public void setHeight(int p0) {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#setHeight(int)");
    }
    public void setWidth(int p0) {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#setWidth(int)");
    }
    public static android.graphics.Bitmap wrapHardwareBuffer(android.hardware.HardwareBuffer p0, android.graphics.ColorSpace p1) {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#wrapHardwareBuffer(android.hardware.HardwareBuffer,android.graphics.ColorSpace)");
    }
    public void writeToParcel(android.os.Parcel p0, int p1) {
        throw new droiduin.NotImplemented("android.graphics.Bitmap#writeToParcel(android.os.Parcel,int)");
    }
}
