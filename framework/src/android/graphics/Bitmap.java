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
 * RGB_565, ARGB_4444, RGBA_F16 and RGBA_1010102 natively. A HARDWARE bitmap (a decode that
 * asks for it, a copy to it) is immutable N32 whose pixels move to a texture of the render
 * thread's GPU ({@code natives/graphics/hardware.rs}) and are freed on the CPU: as AOSP, its
 * pixels can't be read directly ({@link #getPixels} throws), {@link #copy} and
 * {@link #compress} read them back, and a software canvas can't draw it. Without a GPU
 * renderer its pixels stay on the CPU. The
 * pixels carry their color space natively, as AOSP's: a decode keeps the image's ICC space,
 * {@link #setColorSpace} retags, drawing converts to sRGB and {@link #getPixel} reads sRGB. No bitmap
 * is backed by a {@link android.hardware.HardwareBuffer}: {@link #getHardwareBuffer} throws, and
 * {@link #wrapHardwareBuffer} uploads a copy of the buffer's pixels. Gainmaps are kept, never
 * applied.
 */
public final class Bitmap implements android.os.Parcelable {
    /** Reads {@link #writeToParcel}'s layout: the pixels come back as ARGB_8888 ints. */
    public static final android.os.Parcelable.Creator<android.graphics.Bitmap> CREATOR =
            new android.os.Parcelable.Creator<Bitmap>() {
                @Override
                public Bitmap createFromParcel(android.os.Parcel in) {
                    boolean mutable = in.readBoolean();
                    Config config = Config.values()[in.readInt()];
                    int density = in.readInt();
                    boolean hasAlpha = in.readBoolean();
                    int w = in.readInt();
                    int h = in.readInt();
                    int[] px = in.createIntArray();
                    boolean hardware = config == Config.HARDWARE;
                    Bitmap b = create(null, w, h, hardware ? Config.ARGB_8888 : config,
                            hasAlpha);
                    b.setPixelsUnchecked(px, 0, w, 0, 0, w, h);
                    b.mDensity = density;
                    b.mMutable = mutable;
                    b.mGainmap = in.readTypedObject(Gainmap.CREATOR);
                    if (hardware) {
                        b.makeHardware();
                    }
                    return b;
                }

                @Override
                public Bitmap[] newArray(int size) {
                    return new Bitmap[size];
                }
            };
    public static final int DENSITY_NONE = 0;

    private static volatile int sDefaultDensity = 160;

    /**
     * Frees the native handle once: from {@link #recycle} or after the bitmap is collected.
     * Counts its pixel bytes as live native memory ({@link NativeBytes}) until then.
     */
    private static final class Releaser implements Runnable {
        long handle;
        /** Pixel bytes counted for the handle (its first allocation; later ones fit in it). */
        long bytes;

        Releaser(long handle) {
            this.handle = handle;
        }

        @Override
        public void run() {
            synchronized (DisplayList.HANDLE_LOCK) {
                if (handle != 0) {
                    nFree(handle);
                    handle = 0;
                    NativeBytes.freed(bytes);
                }
            }
        }
    }

    /**
     * Pixel memory of live native bitmaps, and a collection when it grows, as AOSP's Bitmap
     * registers its pixels with the runtime ({@code NativeAllocationRegistry}): the Java GC
     * sees only small Bitmap objects, so pixels of dropped bitmaps (old ones, or any in an app
     * that allocates little else on the Java heap) would otherwise wait for an unrelated
     * collection. When the live bytes grow past the level after the last collection by more
     * than that level, and at least {@link #MIN_GROWTH}, a collection is requested from a
     * daemon thread: {@code System.gc()} is a concurrent G1 cycle here
     * ({@code -XX:+ExplicitGCInvokesConcurrent}), so app threads only see its short young
     * pause, and its Cleaner frees the dead bitmaps' pixels. Past {@link #STOP_FACTOR} times
     * that growth (the collection lags: a starved CPU stretches a cycle to tens of
     * milliseconds while a loop allocates megabytes per millisecond), the allocating thread
     * runs a cycle itself and waits for the Cleaner, as ART blocks native allocations far past
     * its target ({@code Heap::CheckGCForNative}).
     */
    private static final class NativeBytes {
        static final long MIN_GROWTH = 64L << 20;
        static final int STOP_FACTOR = 2;
        static final java.util.concurrent.atomic.AtomicLong sLive =
                new java.util.concurrent.atomic.AtomicLong();
        /**
         * Live bytes after the last collection, less every free since: the Cleaner frees the
         * bitmaps a cycle found dead only after it, and later the more it is starved.
         */
        static final java.util.concurrent.atomic.AtomicLong sBaseline =
                new java.util.concurrent.atomic.AtomicLong();
        static final java.util.concurrent.atomic.AtomicBoolean sCollecting =
                new java.util.concurrent.atomic.AtomicBoolean();

        static void allocated(long bytes) {
            long live = sLive.addAndGet(bytes);
            long base = sBaseline.get();
            long growth = Math.max(MIN_GROWTH, base);
            if (live - base > STOP_FACTOR * growth) {
                System.gc();
                // Waits (bounded) for the Cleaner to free what the cycle found dead, as the
                // JDK's Bits.reserveMemory does for direct buffers.
                for (int ms = 1; ms <= 128 && sLive.get() > base + growth; ms <<= 1) {
                    try {
                        Thread.sleep(ms);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                sBaseline.set(sLive.get());
            } else if (live - base > growth && sCollecting.compareAndSet(false, true)) {
                Thread t = new Thread(() -> {
                    try {
                        System.gc();
                        sBaseline.set(sLive.get());
                    } finally {
                        sCollecting.set(false);
                    }
                }, "BitmapGC");
                t.setDaemon(true);
                t.start();
            }
        }

        static void freed(long bytes) {
            sLive.addAndGet(-bytes);
            sBaseline.accumulateAndGet(bytes, (base, b) -> Math.max(0, base - b));
        }
    }

    /** Pixel bytes held by live native bitmaps (not yet recycled or collected). */
    @Internal
    public static long nativeBytes() {
        return NativeBytes.sLive.get();
    }

    private final Releaser mReleaser;
    private int mWidth;
    private int mHeight;
    private Config mConfig;
    /** Bytes of the first allocation: {@link #reconfigure} may not grow past it, as AOSP. */
    private final int mAllocationByteCount;
    /** Null for ALPHA_8; computed from the config until set. */
    private ColorSpace mColorSpace;
    private boolean mMutable;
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
    /** Bitmaps with a {@link #mWriter}: while none has, frames skip {@link #syncPending}. */
    private static final java.util.concurrent.atomic.AtomicInteger sPendingWriters =
            new java.util.concurrent.atomic.AtomicInteger();
    /**
     * Bitmap canvases whose pending draws read these pixels (drawn, or as a shader); guarded by
     * {@code this}. They replay before the pixels change or are freed, as Android draws at once.
     * Weak: a canvas dropped with draws pending is never replayed anyway.
     */
    private java.lang.ref.WeakReference<Canvas>[] mReaders;
    private int mReaderCount;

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
        mAllocationByteCount = getByteCount();
        if (handle != 0) {
            mReleaser.bytes = mAllocationByteCount;
            NativeBytes.allocated(mAllocationByteCount);
        }
        android.system.SystemCleaner.cleaner().register(this, mReleaser);
    }

    /**
     * Wraps a new native handle from a decode (see {@code BitmapFactory.nDecode}):
     * {@code info} is {@code [width, height, opaque, chunk length]}, then optionally the EXIF
     * origin and the config's ordinal (ARGB_8888 without it).
     */
    @Internal
    public static Bitmap fromDecode(long handle, int[] info, boolean mutable, int density) {
        return new Bitmap(handle, info[0], info[1], decodedConfig(info), mutable, info[2] == 0,
                density, info[3]);
    }

    private static Config decodedConfig(int[] info) {
        return info.length > 5 ? Config.values()[info[5]] : Config.ARGB_8888;
    }

    /**
     * Before a decode into this bitmap ({@code BitmapFactory.Options.inBitmap}): flushes
     * pending draws and returns the native handle with one more reference, which the decode's
     * native call drops (so the decode runs outside the handle lock); 0 if recycled.
     */
    long retainForDecode() {
        syncForWrite();
        synchronized (DisplayList.HANDLE_LOCK) {
            long h = mReleaser.handle;
            if (h != 0) {
                nRetain(h);
            }
            return h;
        }
    }

    /**
     * After a decode wrote into this bitmap's allocation, laid out again at the decoded size
     * and config (AOSP {@code reinitBitmap}): {@code info} as {@link #fromDecode}.
     */
    void reinit(int[] info) {
        mWidth = info[0];
        mHeight = info[1];
        mConfig = decodedConfig(info);
        mHasAlpha = info[2] == 0;
        mColorSpace = null;
        mChunkLoaded = info[3] == 0;
        mChunk = null;
        touched();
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

    /** AOSP {@code checkHardware}: HARDWARE pixels can't be accessed directly. */
    private void checkHardware(String message) {
        if (mConfig == Config.HARDWARE) {
            throw new IllegalStateException(message);
        }
    }

    /**
     * Makes this bitmap HARDWARE (AOSP {@code Bitmap::allocateHardwareBitmap}): immutable, its
     * pixels moved to the GPU by the render thread. Callers own it alone (a new decode or copy).
     */
    void makeHardware() {
        synchronized (DisplayList.HANDLE_LOCK) {
            checkRecycled("Can't make a recycled bitmap HARDWARE");
            nSetHardware(mReleaser.handle);
        }
        mConfig = Config.HARDWARE;
        mMutable = false;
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
        setWriter(canvas);
    }

    private void setWriter(Canvas canvas) {
        if ((mWriter == null) != (canvas == null)) {
            sPendingWriters.addAndGet(canvas == null ? -1 : 1);
        }
        mWriter = canvas;
    }

    /**
     * Whether any bitmap has a canvas's draws not yet replayed into its pixels: when none has,
     * there is nothing for {@link #syncPending} to do.
     */
    @Internal
    public static boolean hasPendingWriters() {
        return sPendingWriters.get() > 0;
    }

    /** Called with {@code this} locked by a canvas about to replay its pending draws. */
    void dropWriter(Canvas canvas) {
        if (mWriter == canvas) {
            setWriter(null);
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

    /** {@code canvas}'s pending draws now read these pixels. */
    @Internal
    public synchronized void addReader(Canvas canvas) {
        int free = -1;
        for (int i = 0; i < mReaderCount; i++) {
            Canvas c = mReaders[i].get();
            if (c == canvas) {
                return;
            }
            if (c == null) {
                free = i;
            }
        }
        java.lang.ref.WeakReference<Canvas> ref = new java.lang.ref.WeakReference<>(canvas);
        if (free >= 0) {
            mReaders[free] = ref;
            return;
        }
        if (mReaders == null) {
            mReaders = newReaders(2);
        } else if (mReaderCount == mReaders.length) {
            mReaders = java.util.Arrays.copyOf(mReaders, mReaderCount * 2);
        }
        mReaders[mReaderCount++] = ref;
    }

    @SuppressWarnings("unchecked")
    private static java.lang.ref.WeakReference<Canvas>[] newReaders(int n) {
        return new java.lang.ref.WeakReference[n];
    }

    /** {@code canvas} replayed or dropped its pending draws. */
    @Internal
    public synchronized void removeReader(Canvas canvas) {
        for (int i = 0; i < mReaderCount; i++) {
            if (mReaders[i].get() == canvas) {
                mReaders[i] = mReaders[--mReaderCount];
                mReaders[mReaderCount] = null;
                return;
            }
        }
    }

    /**
     * Before these pixels change or are freed: replays the canvases whose pending draws read
     * them, then this bitmap's own pending draws. Called with no lock held (each reader locks
     * its own target, then this bitmap: the canvas lock order).
     */
    private void syncForWrite() {
        java.lang.ref.WeakReference<Canvas>[] readers = null;
        synchronized (this) {
            if (mReaderCount > 0) {
                readers = java.util.Arrays.copyOf(mReaders, mReaderCount);
            }
        }
        if (readers != null) {
            for (java.lang.ref.WeakReference<Canvas> r : readers) {
                Canvas c = r.get();
                if (c != null) {
                    c.flushPending();
                }
            }
        }
        syncPending();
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
        return createBitmap(null, width, height, config, hasAlpha, colorSpace);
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
        if (colorSpace == null && config != Config.ALPHA_8) {
            throw new IllegalArgumentException("can't create bitmap without a color space");
        }
        if (colorSpace != null && !(colorSpace instanceof ColorSpace.Rgb)) {
            throw new IllegalArgumentException("colorSpace must be an RGB color space");
        }
        Bitmap b = create(display, width, height, config, hasAlpha);
        if (config != Config.ALPHA_8) {
            b.mColorSpace = corrected(colorSpace, config);
            b.tagPixels(b.mColorSpace);
        }
        return b;
    }

    /**
     * Tags the native pixels with {@code cs}, unchanged (AOSP {@code Bitmap::setColorSpace});
     * IllegalArgumentException for a space without parametric transfer functions, as AOSP's
     * {@code getNativeInstance}.
     */
    private void tagPixels(ColorSpace cs) {
        float[] form = ((ColorSpace.Rgb) cs).nativeForm();
        if (form == null) {
            throw new IllegalArgumentException("ColorSpace must use an ICC parametric transfer "
                    + "function! used " + cs);
        }
        // Draws still pending into or from these pixels see them as they were.
        syncForWrite();
        synchronized (DisplayList.HANDLE_LOCK) {
            if (mReleaser.handle != 0) {
                nSetColorSpace(mReleaser.handle, form);
            }
        }
    }

    /**
     * A native color space report ({@code [kind, float form]}: 1 sRGB, 2 linear sRGB, 3 the
     * numbers) as a Java space, as AOSP's {@code GraphicsJNI::getColorSpace}: a named space
     * when one matches, else an "Unknown" one; null for ALPHA_8 or numbers Java refuses.
     */
    static ColorSpace fromNative(float[] v, Config config) {
        if (config == Config.ALPHA_8) {
            return null;
        }
        switch ((int) v[0]) {
            case 1:
                return corrected(ColorSpace.get(ColorSpace.Named.SRGB), config);
            case 2:
                return corrected(ColorSpace.get(ColorSpace.Named.LINEAR_SRGB), config);
            default:
                break;
        }
        float[] xyz = java.util.Arrays.copyOfRange(v, 8, 17);
        ColorSpace.Rgb.TransferParameters params;
        try {
            params = new ColorSpace.Rgb.TransferParameters(v[1], v[2], v[3], v[4], v[5], v[6],
                    v[7]);
        } catch (IllegalArgumentException e) {
            return null;
        }
        ColorSpace match = ColorSpace.match(xyz, params);
        return match != null ? match : new ColorSpace.Rgb("Unknown", xyz, params);
    }

    /** As hwui: an F16 bitmap's sRGB-family space is its extended (unclamped) variant. */
    private static ColorSpace corrected(ColorSpace cs, Config config) {
        if (config == Config.RGBA_F16) {
            if (cs.equals(ColorSpace.get(ColorSpace.Named.SRGB))) {
                return ColorSpace.get(ColorSpace.Named.EXTENDED_SRGB);
            }
            if (cs.equals(ColorSpace.get(ColorSpace.Named.LINEAR_SRGB))) {
                return ColorSpace.get(ColorSpace.Named.LINEAR_EXTENDED_SRGB);
            }
        }
        return cs;
    }

    private static Bitmap create(android.util.DisplayMetrics display, int width, int height,
            Config config, boolean hasAlpha) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("width and height must be > 0");
        }
        if (config == null) {
            throw new NullPointerException("config is null");
        }
        if (config == Config.HARDWARE) {
            throw new IllegalArgumentException("can't create mutable bitmap with Config.HARDWARE");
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
        boolean hardware = config == Config.HARDWARE;
        Bitmap b = create(display, width, height, hardware ? Config.ARGB_8888 : config, true);
        b.setPixelsUnchecked(colors, offset, stride, 0, 0, width, height);
        if (hardware) {
            // AOSP uploads it: an immutable HARDWARE bitmap.
            b.makeHardware();
        }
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

    /** As AOSP: the subset drawn through {@code m} into a new bitmap. */
    public static Bitmap createBitmap(Bitmap source, int x, int y, int width, int height,
            Matrix m, boolean filter) {
        if (x + width > source.getWidth()) {
            throw new IllegalArgumentException("x + width must be <= bitmap.width()");
        }
        if (y + height > source.getHeight()) {
            throw new IllegalArgumentException("y + height must be <= bitmap.height()");
        }
        if (x < 0 || y < 0) {
            throw new IllegalArgumentException("x and y must be >= 0");
        }
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("width and height must be > 0");
        }
        source.checkRecycled("Can't call createBitmap on a recycled bitmap");
        if (!source.isMutable() && x == 0 && y == 0 && width == source.getWidth()
                && height == source.getHeight() && (m == null || m.isIdentity())) {
            return source;
        }
        // As AOSP: a HARDWARE source is read back first, and the result is HARDWARE too.
        boolean isHardware = source.getConfig() == Config.HARDWARE;
        if (isHardware) {
            source = source.copy(Config.ARGB_8888, false);
        }
        int neww = width;
        int newh = height;
        Bitmap bitmap;
        Paint paint;
        Rect srcR = new Rect(x, y, x + width, y + height);
        RectF dstR = new RectF(0, 0, width, height);
        RectF deviceR = new RectF();
        Config newConfig = Config.ARGB_8888;
        switch (source.getConfig()) {
            case RGB_565:
                newConfig = Config.RGB_565;
                break;
            case ALPHA_8:
                newConfig = Config.ALPHA_8;
                break;
            case RGBA_F16:
                newConfig = Config.RGBA_F16;
                break;
            default:
                break;
        }
        ColorSpace cs = source.getColorSpace();
        if (m == null || m.isIdentity()) {
            bitmap = createBitmap(null, neww, newh, newConfig, source.hasAlpha(), cs);
            paint = null;
        } else {
            final boolean transformed = !m.rectStaysRect();
            m.mapRect(deviceR, dstR);
            neww = Math.round(deviceR.width());
            newh = Math.round(deviceR.height());
            Config transformedConfig = newConfig;
            if (transformed && transformedConfig != Config.ARGB_8888
                    && transformedConfig != Config.RGBA_F16) {
                transformedConfig = Config.ARGB_8888;
                if (cs == null) {
                    cs = ColorSpace.get(ColorSpace.Named.SRGB);
                }
            }
            bitmap = createBitmap(null, neww, newh, transformedConfig,
                    transformed || source.hasAlpha(), cs);
            paint = new Paint();
            paint.setFilterBitmap(filter);
            if (transformed) {
                paint.setAntiAlias(true);
            }
        }
        bitmap.mDensity = source.mDensity;
        bitmap.setHasAlpha(source.hasAlpha());
        bitmap.mGainmap = source.mGainmap;
        Canvas canvas = new Canvas(bitmap);
        canvas.translate(-deviceR.left, -deviceR.top);
        canvas.concat(m);
        canvas.drawBitmap(source, srcR, dstR, paint);
        canvas.setBitmap(null);
        if (isHardware) {
            bitmap.makeHardware();
        }
        return bitmap;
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
        Bitmap b = wrapNew(h, dstWidth, dstHeight, Config.ARGB_8888, src.mHasAlpha, src.mDensity);
        if (src.mConfig == Config.HARDWARE) {
            // AOSP scales through createBitmap, which keeps HARDWARE.
            b.makeHardware();
        }
        return b;
    }

    /**
     * Copies to ARGB_8888 whatever {@code config} asks, uploaded for HARDWARE; a HARDWARE
     * source is read back from the GPU.
     */
    public Bitmap copy(Config config, boolean isMutable) {
        if (config == Config.HARDWARE && isMutable) {
            throw new IllegalArgumentException("Hardware bitmaps are always immutable");
        }
        long h;
        syncPending();
        synchronized (DisplayList.HANDLE_LOCK) {
            checkRecycled("Can't copy a recycled bitmap");
            h = nCopy(mReleaser.handle, mWidth, mHeight, false);
        }
        if (h == 0) {
            return null;
        }
        Bitmap b = new Bitmap(h, mWidth, mHeight, Config.ARGB_8888, isMutable, mHasAlpha,
                mDensity, 0);
        if (mConfig != Config.ALPHA_8) {
            b.mColorSpace = mColorSpace;
        }
        if (config == Config.HARDWARE) {
            b.makeHardware();
        }
        return b;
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
        syncForWrite();
        synchronized (this) {
            if (mWriter != null) {
                mWriter.discard();
                setWriter(null);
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
        return mReleaser.handle == 0 ? 0 : mAllocationByteCount;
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
            checkHardware("unable to getPixel(), "
                    + "pixel access is not supported on Config#HARDWARE bitmaps");
            checkXY(x, y);
            return nGetPixel(mReleaser.handle, x, y);
        }
    }

    public void getPixels(int[] pixels, int offset, int stride, int x, int y, int width,
            int height) {
        checkRecycled("Can't call getPixels() on a recycled bitmap");
        checkHardware("unable to getPixels(), "
                + "pixel access is not supported on Config#HARDWARE bitmaps");
        readPixels(pixels, offset, stride, x, y, width, height);
    }

    /**
     * {@link #getPixels} of any bitmap, HARDWARE ones read back from the GPU: what AOSP's
     * parceling and native code can read where apps can't (a notification's or media
     * session's image, a cursor).
     */
    @Internal
    public void readPixels(int[] pixels, int offset, int stride, int x, int y, int width,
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
        syncForWrite();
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
        syncForWrite();
        synchronized (DisplayList.HANDLE_LOCK) {
            nSetPixels(mReleaser.handle, pixels, offset, stride, x, y, width, height);
        }
        touched();
    }

    public void eraseColor(int c) {
        syncForWrite();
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
            readPixels(a, 0, mWidth, 0, y, mWidth, 1);
            other.readPixels(b, 0, mWidth, 0, y, mWidth, 1);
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

    /** One more reference on {@code handle}, for a native decode into it to drop. */
    private static native void nRetain(long handle);

    /** Makes the bitmap HARDWARE natively: immutable, its pixels uploaded when a GPU is up. */
    private static native void nSetHardware(long handle);

    /**
     * Lays the first allocation out again as {@code width x height} of {@code config}, in
     * place, keeping its bytes; false if it is too small.
     */
    private static native boolean nReconfigure(long handle, int width, int height, int config,
            boolean hasAlpha);

    private static native long nCopy(long handle, int width, int height, boolean filter);

    /** Writes {@code [kind, float form]} of the pixels' color space (see {@link #fromNative}). */
    private static native void nColorSpace(long handle, float[] out);

    /** Tags the pixels with {@code form} ({@code ColorSpace.Rgb.nativeForm}). */
    private static native void nSetColorSpace(long handle, float[] form);

    private static native int nGetPixel(long handle, int x, int y);

    private static native void nSetPixel(long handle, int x, int y, int color);

    private static native void nGetPixels(long handle, int[] out, int offset, int stride, int x,
            int y, int width, int height);

    private static native void nSetPixels(long handle, int[] colors, int offset, int stride,
            int x, int y, int width, int height);

    private static native void nErase(long handle, int color);

    private static native byte[] nNinePatchChunk(long handle);

    private static native byte[] nCompress(long handle, int format, int quality);

    private static native void nCopyPixelsTo(long handle, byte[] out);

    private static native void nCopyPixelsFrom(long handle, byte[] src);

    private static native void nReadDirect(long handle, java.nio.ByteBuffer dst);

    private static native void nWriteDirect(long handle, java.nio.ByteBuffer src);

    /**
     * Copies the pixels in Android's memory layout (as {@link #copyPixelsToBuffer}) into the
     * direct buffer {@code dst}, which holds at least {@link #getByteCount()} bytes from its
     * start: RenderScript allocations over a bitmap.
     */
    @droiduin.Internal
    public void readPixelsDirect(java.nio.ByteBuffer dst) {
        if (!dst.isDirect() || dst.capacity() < getByteCount()) {
            throw new IllegalArgumentException("Buffer not large enough for pixels");
        }
        syncPending();
        synchronized (DisplayList.HANDLE_LOCK) {
            checkRecycled("Can't copy a recycled bitmap");
            nReadDirect(mReleaser.handle, dst);
        }
    }

    /**
     * Replaces the pixels with those of the direct buffer {@code src} (as
     * {@link #copyPixelsFromBuffer}), whether or not the bitmap is mutable: a RenderScript
     * allocation writes any bitmap it was copied to.
     */
    @droiduin.Internal
    public void writePixelsDirect(java.nio.ByteBuffer src) {
        if (!src.isDirect() || src.capacity() < getByteCount()) {
            throw new IllegalArgumentException("Buffer not large enough for pixels");
        }
        syncForWrite();
        synchronized (DisplayList.HANDLE_LOCK) {
            checkRecycled("Can't copy to a recycled bitmap");
            nWriteDirect(mReleaser.handle, src);
        }
        touched();
    }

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
    /** Buffer element size shift (AOSP): bytes, shorts or ints. */
    private static int shift(java.nio.Buffer b) {
        if (b instanceof java.nio.ByteBuffer) {
            return 0;
        } else if (b instanceof java.nio.ShortBuffer) {
            return 1;
        } else if (b instanceof java.nio.IntBuffer) {
            return 2;
        }
        throw new RuntimeException("unsupported Buffer subclass");
    }

    /** The pixels in Android's memory layout (ARGB_8888 as RGBA bytes), native byte order. */
    public void copyPixelsToBuffer(java.nio.Buffer p0) {
        checkHardware("unable to copyPixelsToBuffer, "
                + "pixel access is not supported on Config#HARDWARE bitmaps");
        int shift = shift(p0);
        int size = getByteCount();
        if (((long) p0.remaining() << shift) < size) {
            throw new RuntimeException("Buffer not large enough for pixels");
        }
        byte[] raw = new byte[size];
        syncPending();
        synchronized (DisplayList.HANDLE_LOCK) {
            checkRecycled("Can't copy a recycled bitmap");
            nCopyPixelsTo(mReleaser.handle, raw);
        }
        java.nio.ByteBuffer in = java.nio.ByteBuffer.wrap(raw)
                .order(java.nio.ByteOrder.nativeOrder());
        if (p0 instanceof java.nio.ByteBuffer b) {
            b.put(raw);
        } else if (p0 instanceof java.nio.ShortBuffer b) {
            b.put(in.asShortBuffer());
        } else {
            ((java.nio.IntBuffer) p0).put(in.asIntBuffer());
        }
    }
    public void copyPixelsFromBuffer(java.nio.Buffer p0) {
        checkRecycled("copyPixelsFromBuffer called on recycled bitmap");
        checkHardware("unable to copyPixelsFromBuffer, Config#HARDWARE bitmaps are immutable");
        int shift = shift(p0);
        int size = getByteCount();
        if (((long) p0.remaining() << shift) < size) {
            throw new RuntimeException("Buffer not large enough for pixels");
        }
        checkMutable();
        byte[] raw = new byte[size];
        java.nio.ByteBuffer out = java.nio.ByteBuffer.wrap(raw)
                .order(java.nio.ByteOrder.nativeOrder());
        if (p0 instanceof java.nio.ByteBuffer b) {
            b.get(raw);
        } else if (p0 instanceof java.nio.ShortBuffer b) {
            java.nio.ShortBuffer src = b.slice().limit(size >> 1);
            out.asShortBuffer().put(src);
            b.position(b.position() + (size >> 1));
        } else {
            java.nio.IntBuffer b = (java.nio.IntBuffer) p0;
            java.nio.IntBuffer src = b.slice().limit(size >> 2);
            out.asIntBuffer().put(src);
            b.position(b.position() + (size >> 2));
        }
        syncForWrite();
        synchronized (DisplayList.HANDLE_LOCK) {
            checkRecycled("copyPixelsFromBuffer called on recycled bitmap");
            nCopyPixelsFrom(mReleaser.handle, raw);
        }
        touched();
    }
    public static android.graphics.Bitmap createBitmap(android.graphics.Picture p0) {
        return createBitmap(p0, p0.getWidth(), p0.getHeight(), Config.ARGB_8888);
    }
    /** The picture scaled into a new immutable bitmap, uploaded for HARDWARE. */
    public static android.graphics.Bitmap createBitmap(android.graphics.Picture p0, int p1, int p2, android.graphics.Bitmap.Config p3) {
        if (p1 <= 0 || p2 <= 0) {
            throw new IllegalArgumentException("width & height must be > 0");
        }
        if (p3 == null) {
            throw new IllegalArgumentException("Config must not be null");
        }
        p0.endRecording();
        boolean hardware = p3 == Config.HARDWARE;
        Bitmap bitmap = createBitmap(p1, p2, hardware ? Config.ARGB_8888 : p3);
        Canvas canvas = new Canvas(bitmap);
        if (p0.getWidth() != p1 || p0.getHeight() != p2) {
            canvas.scale(p1 / (float) p0.getWidth(), p2 / (float) p0.getHeight());
        }
        canvas.drawPicture(p0);
        canvas.setBitmap(null);
        bitmap.mMutable = false;
        if (hardware) {
            bitmap.makeHardware();
        }
        return bitmap;
    }
    public void eraseColor(long p0) {
        eraseColor(Color.toArgb(p0));
    }
    /** An ALPHA_8 copy of this bitmap's alpha channel. */
    public android.graphics.Bitmap extractAlpha() {
        return extractAlpha(null, null);
    }
    /**
     * The alpha channel as an ALPHA_8 bitmap. With a paint, its mask filter (a blur) is applied,
     * grown by the blur's margin (3 sigma, as Skia) and {@code p1} gets the offset (-margin).
     */
    public android.graphics.Bitmap extractAlpha(android.graphics.Paint p0, int[] p1) {
        checkRecycled("Can't extractAlpha on a recycled bitmap");
        int[] px = new int[mWidth * mHeight];
        readPixels(px, 0, mWidth, 0, 0, mWidth, mHeight);
        for (int i = 0; i < px.length; i++) {
            px[i] &= 0xFF000000;
        }
        Bitmap alpha = create(null, mWidth, mHeight, Config.ALPHA_8, true);
        alpha.setPixelsUnchecked(px, 0, mWidth, 0, 0, mWidth, mHeight);
        int margin = 0;
        MaskFilter filter = p0 == null ? null : p0.getMaskFilter();
        if (filter instanceof BlurMaskFilter blur) {
            margin = (int) Math.ceil(3 * blur.sigma());
            Bitmap grown = create(null, mWidth + 2 * margin, mHeight + 2 * margin,
                    Config.ALPHA_8, true);
            Paint paint = new Paint();
            paint.setMaskFilter(filter);
            Canvas canvas = new Canvas(grown);
            canvas.drawBitmap(alpha, margin, margin, paint);
            canvas.setBitmap(null);
            alpha = grown;
        }
        if (p1 != null && p1.length >= 2) {
            p1[0] = -margin;
            p1[1] = -margin;
        }
        alpha.mDensity = mDensity;
        return alpha;
    }
    public android.graphics.Color getColor(int p0, int p1) {
        checkRecycled("Can't call getColor() on a recycled bitmap");
        checkHardware("unable to getColor(), "
                + "pixel access is not supported on Config#HARDWARE bitmaps");
        return Color.valueOf(getPixel(p0, p1));
    }
    public android.graphics.ColorSpace getColorSpace() {
        checkRecycled("getColorSpace called on a recycled bitmap");
        if (mConfig == Config.ALPHA_8) {
            return null;
        }
        if (mColorSpace == null) {
            float[] v = new float[17];
            synchronized (DisplayList.HANDLE_LOCK) {
                checkRecycled("getColorSpace called on a recycled bitmap");
                nColorSpace(mReleaser.handle, v);
            }
            mColorSpace = fromNative(v, mConfig);
        }
        return mColorSpace;
    }
    public android.graphics.Gainmap getGainmap() {
        return mGainmap;
    }
    /** No bitmap here has a hardware buffer: the IllegalStateException AOSP documents. */
    public android.hardware.HardwareBuffer getHardwareBuffer() {
        checkRecycled("Can't getHardwareBuffer from a recycled bitmap");
        throw new IllegalStateException("Bitmap has no HardwareBuffer: hardware buffers are not"
                + " supported");
    }
    public boolean hasGainmap() {
        return mGainmap != null;
    }
    /**
     * As AOSP: the same allocation laid out again, within its first size; ARGB_4444 becomes
     * ARGB_8888. The pixels are undefined afterwards (the memory is reinterpreted).
     */
    public void reconfigure(int p0, int p1, android.graphics.Bitmap.Config p2) {
        checkRecycled("Can't call reconfigure() on a recycled bitmap");
        if (p0 <= 0 || p1 <= 0) {
            throw new IllegalArgumentException("width and height must be > 0");
        }
        if (!isMutable()) {
            throw new IllegalStateException("only mutable bitmaps may be reconfigured");
        }
        Config config = p2 == Config.ARGB_4444 ? Config.ARGB_8888 : p2;
        Config old = mConfig;
        int oldW = mWidth, oldH = mHeight;
        mConfig = config;
        mWidth = p0;
        mHeight = p1;
        if ((long) getRowBytes() * p1 > mAllocationByteCount) {
            mConfig = old;
            mWidth = oldW;
            mHeight = oldH;
            throw new IllegalArgumentException(
                    "Bitmap not large enough to support new configuration");
        }
        boolean alpha = config == Config.RGB_565 ? false : mHasAlpha || config == Config.ALPHA_8;
        syncForWrite();
        boolean fits;
        synchronized (DisplayList.HANDLE_LOCK) {
            fits = nReconfigure(mReleaser.handle, p0, p1, config.ordinal(), alpha);
        }
        if (!fits) {
            mConfig = old;
            mWidth = oldW;
            mHeight = oldH;
            throw new IllegalArgumentException(
                    "Bitmap not large enough to support new configuration");
        }
        mHasAlpha = alpha;
        mColorSpace = null;
        touched();
    }
    /** Recorded only: the pixels keep drawing as sRGB. AOSP's range checks apply. */
    public void setColorSpace(android.graphics.ColorSpace p0) {
        checkRecycled("setColorSpace called on a recycled bitmap");
        if (p0 == null) {
            throw new IllegalArgumentException("The colorSpace cannot be set to null");
        }
        if (mConfig == Config.ALPHA_8) {
            throw new IllegalArgumentException("Cannot set a ColorSpace on ALPHA_8");
        }
        ColorSpace oldCs = getColorSpace();
        ColorSpace newCs = corrected(p0, mConfig);
        if (oldCs.getComponentCount() != newCs.getComponentCount()) {
            throw new IllegalArgumentException("The new ColorSpace must have the same "
                    + "component count as the current ColorSpace");
        }
        for (int i = 0; i < oldCs.getComponentCount(); i++) {
            if (oldCs.getMinValue(i) < newCs.getMinValue(i)) {
                throw new IllegalArgumentException("The new ColorSpace cannot increase the "
                        + "minimum value for any of the components compared to the current "
                        + "ColorSpace. To perform this type of conversion create a new "
                        + "Bitmap in the desired ColorSpace and draw this Bitmap into it.");
            }
            if (oldCs.getMaxValue(i) > newCs.getMaxValue(i)) {
                throw new IllegalArgumentException("The new ColorSpace cannot decrease the "
                        + "maximum value for any of the components compared to the current "
                        + "ColorSpace/ To perform this type of conversion create a new "
                        + "Bitmap in the desired ColorSpace and draw this Bitmap into it.");
            }
        }
        tagPixels(newCs);
        mColorSpace = newCs;
    }
    public void setConfig(android.graphics.Bitmap.Config p0) {
        reconfigure(getWidth(), getHeight(), p0);
    }
    public void setGainmap(android.graphics.Gainmap p0) {
        mGainmap = p0;
    }
    public void setHeight(int p0) {
        reconfigure(getWidth(), p0, getConfig());
    }
    public void setWidth(int p0) {
        reconfigure(p0, getHeight(), getConfig());
    }
    /**
     * AOSP's usage checks, then an immutable bitmap of the buffer's pixels; null (AOSP's answer
     * for a buffer it can't wrap) for formats no bitmap config has.
     */
    // ponytail: a copy at wrap time, where AOSP shares the memory, so later writes to the
    // buffer don't show; share it (a Skia image over the native memory) if an app needs that.
    public static android.graphics.Bitmap wrapHardwareBuffer(android.hardware.HardwareBuffer p0, android.graphics.ColorSpace p1) {
        final long usage = p0.getUsage();
        if ((usage & android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE) == 0) {
            throw new IllegalArgumentException("usage flags must contain USAGE_GPU_SAMPLED_IMAGE.");
        }
        if ((usage & android.hardware.HardwareBuffer.USAGE_PROTECTED_CONTENT) != 0) {
            throw new IllegalArgumentException("Bitmap is not compatible with protected buffers");
        }
        Config config;
        switch (p0.getFormat()) {
            case android.hardware.HardwareBuffer.RGBA_8888:
            case android.hardware.HardwareBuffer.RGBX_8888:
                config = Config.ARGB_8888;
                break;
            case android.hardware.HardwareBuffer.RGB_565:
                config = Config.RGB_565;
                break;
            case android.hardware.HardwareBuffer.RGBA_FP16:
                config = Config.RGBA_F16;
                break;
            case android.hardware.HardwareBuffer.RGBA_1010102:
                config = Config.RGBA_1010102;
                break;
            default:
                return null;
        }
        Bitmap b = createBitmap(p0.getWidth(), p0.getHeight(), config,
                p0.getFormat() != android.hardware.HardwareBuffer.RGBX_8888,
                p1 != null ? p1 : ColorSpace.get(ColorSpace.Named.SRGB));
        b.copyPixelsFromBuffer(p0.pixels());
        // As AOSP: a HARDWARE bitmap (here, of the buffer's pixels at wrap time).
        b.makeHardware();
        return b;
    }
    /** Mutability, config, density, alpha, size, ARGB pixels and gainmap: a copy, no sharing. */
    public void writeToParcel(android.os.Parcel p0, int p1) {
        checkRecycled("Can't parcel a recycled bitmap");
        int[] px = new int[mWidth * mHeight];
        readPixels(px, 0, mWidth, 0, 0, mWidth, mHeight);
        p0.writeBoolean(mMutable);
        p0.writeInt(mConfig.ordinal());
        p0.writeInt(mDensity);
        p0.writeBoolean(mHasAlpha);
        p0.writeInt(mWidth);
        p0.writeInt(mHeight);
        p0.writeIntArray(px);
        p0.writeTypedObject(mGainmap, p1);
    }
}
