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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/BitmapFactory.java @ android-15.0.0_r36

package android.graphics;

import android.content.res.Resources;
import android.util.DisplayMetrics;
import android.util.TypedValue;

/**
 * Decodes PNG, JPEG, WebP, BMP, GIF (first frame), ICO and WBMP through Skia's codecs. Density
 * scaling follows AOSP ({@code inDensity}, {@code inTargetDensity}, {@code inScreenDensity},
 * {@code inScaled}) and happens at decode time, like AOSP's. Resource images decode natively
 * from the APK and are shared process-wide, except with an {@code inSampleSize} above 1 or as
 * ALPHA_8, which decode the file's bytes like a stream. {@code inSampleSize} gives AOSP's sizes (JPEG
 * rounds up, PNG down, WebP to nearest), which image loaders size their pooled bitmaps by.
 * A mutable {@code inBitmap} is decoded into as AOSP: its allocation is laid out again at the
 * decoded size and config, and it is returned; a decode that fails with one set, or whose
 * pixels don't fit it, throws. Shared resource decodes ignore it. {@code inPreferredConfig} RGB_565
 * applies to opaque images and ALPHA_8 to grayscale ones, whose gray levels become the alpha;
 * other configs are ignored (ARGB_8888). Color spaces follow AOSP: the
 * pixels stay in the image's embedded ICC space (sRGB without one) unless
 * {@code inPreferredColorSpace} names another, which they are converted into; {@code outColorSpace}
 * reports it.
 */
public class BitmapFactory {
    public BitmapFactory() {
    }

    public static Bitmap decodeByteArray(byte[] data, int offset, int length, Options opts) {
        if ((offset | length) < 0 || data.length < offset + length) {
            throw new ArrayIndexOutOfBoundsException();
        }
        try {
            return decode(null, opts, (cs, reuse, info, out) ->
                    nDecode(data, offset, length, cs, reuse, info, out));
        } catch (java.io.IOException e) {
            throw new AssertionError(e); // arrays have no I/O
        }
    }

    public static Bitmap decodeByteArray(byte[] data, int offset, int length) {
        return decodeByteArray(data, offset, length, null);
    }

    public static Bitmap decodeFile(String pathName, Options opts) {
        validate(opts);
        try (java.io.InputStream in = new java.io.FileInputStream(pathName)) {
            return decodeStream(in, null, opts);
        } catch (Exception e) {
            // AOSP swallows every exception of the open and the decode (a null path's too).
            android.util.Log.e("BitmapFactory", "Unable to decode file: " + e);
            return null;
        }
    }

    public static Bitmap decodeFile(String pathName) {
        return decodeFile(pathName, null);
    }

    /**
     * Decodes from {@code fd}'s offset to its end, natively, and leaves the offset where it was
     * (AOSP {@code nativeDecodeFileDescriptor}); a descriptor that can't seek (a pipe) is read
     * to its end.
     */
    public static Bitmap decodeFileDescriptor(java.io.FileDescriptor fd, Rect outPadding,
            Options opts) {
        try {
            return decode(outPadding, opts, (cs, reuse, info, out) ->
                    nDecodeFd(fd, true, cs, reuse, info, out));
        } catch (java.io.IOException e) {
            return null;
        }
    }

    public static Bitmap decodeFileDescriptor(java.io.FileDescriptor fd) {
        return decodeFileDescriptor(fd, null, null);
    }

    /**
     * Decodes {@code fd}'s bytes {@code [offset, offset + length)} (to its end for a negative
     * {@code length}) natively, its offset untouched; null when they can't be read.
     */
    static Bitmap decodeFileDescriptor(java.io.FileDescriptor fd, long offset, long length,
            Options opts) {
        try {
            return decode(null, opts, (cs, reuse, info, out) ->
                    nDecodeFdRange(fd, offset, length, cs, reuse, info, out));
        } catch (java.io.IOException e) {
            return null;
        }
    }

    public static Bitmap decodeResource(Resources res, int id, Options opts) {
        validate(opts);
        Bitmap bm = null;
        try {
            bm = decodeResourceOrThrow(res, id, opts);
        } catch (Exception e) {
            // AOSP swallows every exception of the open and the decode: an unknown id (a
            // native caller that made one up would abort on the pending exception), a null
            // Resources, a resource that is no file.
        }
        if (bm == null && opts != null && opts.inBitmap != null) {
            throw new IllegalArgumentException("Problem decoding into existing bitmap");
        }
        return bm;
    }

    private static Bitmap decodeResourceOrThrow(Resources res, int id, Options opts)
            throws java.io.IOException {
        TypedValue value = new TypedValue();
        res.getValue(id, value, true);
        if (opts == null) {
            opts = new Options();
        }
        if (opts.inSampleSize > 1 || opts.inPreferredColorSpace != null
                || opts.inPreferredConfig == Bitmap.Config.ALPHA_8) {
            // Sampled or converted pixels, or an alpha mask, are not the shared ones: decode the file's bytes, as
            // AOSP.
            try (java.io.InputStream is = res.openRawResource(id, value)) {
                return decodeResourceStream(res, value, is, null, opts);
            }
        }
        resourceDensities(res, value, opts);
        boolean scales = scales(opts);
        int[] info = new int[5];
        long h = res.decodeImage(value, id, scales ? opts.inDensity : 0,
                scales ? opts.inTargetDensity : 0, info);
        opts.outWidth = info[0];
        opts.outHeight = info[1];
        opts.outConfig = Bitmap.Config.ARGB_8888;
        Bitmap bitmap = Bitmap.fromDecode(h, info, false, Bitmap.DENSITY_NONE);
        opts.outColorSpace = bitmap.getColorSpace();
        if (opts.inJustDecodeBounds) {
            bitmap.recycle();
            return null;
        }
        if (opts.inMutable) {
            Bitmap shared = bitmap;
            bitmap = shared.copy(Bitmap.Config.ARGB_8888, true);
            shared.recycle();
        }
        return finish(bitmap, null, opts);
    }

    public static Bitmap decodeResource(Resources res, int id) {
        return decodeResource(res, id, null);
    }

    public static Bitmap decodeResourceStream(Resources res, TypedValue value,
            java.io.InputStream is, Rect pad, Options opts) {
        if (opts == null) {
            opts = new Options();
        }
        resourceDensities(res, value, opts);
        return decodeStream(is, pad, opts);
    }

    /** AOSP {@code decodeResourceStream}: the resource's density and the display's. */
    private static void resourceDensities(Resources res, TypedValue value, Options opts) {
        if (opts.inDensity == 0 && value != null) {
            final int density = value.density;
            if (density == TypedValue.DENSITY_DEFAULT) {
                opts.inDensity = DisplayMetrics.DENSITY_DEFAULT;
            } else if (density != TypedValue.DENSITY_NONE) {
                opts.inDensity = density;
            }
        }
        if (opts.inTargetDensity == 0 && res != null) {
            opts.inTargetDensity = res.getDisplayMetrics().densityDpi;
        }
    }

    public static Bitmap decodeStream(java.io.InputStream is, Rect outPadding, Options opts) {
        if (is == null) {
            return null;
        }
        // The stream is read natively (only its header for inJustDecodeBounds), so the encoded
        // image is never copied into a Java array: an asset from its native asset (AOSP
        // nativeDecodeAsset), a plain file stream from its descriptor, any other through a
        // 16 KB buffer (AOSP's size, or inTempStorage).
        Class<?> c = is.getClass();
        try {
            if (is instanceof android.content.res.AssetManager.AssetInputStream) {
                android.content.res.AssetManager.AssetInputStream asset =
                        (android.content.res.AssetManager.AssetInputStream) is;
                return decode(outPadding, opts, (cs, reuse, info, out) -> {
                    synchronized (asset) {
                        long h = asset.getNativeAsset();
                        if (h == 0) {
                            throw new java.io.IOException("Stream Closed");
                        }
                        return nDecodeAsset(h, cs, reuse, info, out);
                    }
                });
            }
            if (c == java.io.FileInputStream.class
                    || c == android.os.ParcelFileDescriptor.AutoCloseInputStream.class) {
                java.io.FileDescriptor fd = ((java.io.FileInputStream) is).getFD();
                return decode(outPadding, opts, (cs, reuse, info, out) ->
                        nDecodeFd(fd, false, cs, reuse, info, out));
            }
            byte[] storage = opts != null && opts.inTempStorage != null
                    && opts.inTempStorage.length > 0 ? opts.inTempStorage : new byte[16 * 1024];
            return decode(outPadding, opts, (cs, reuse, info, out) ->
                    nDecodeStream(is, storage, cs, reuse, info, out));
        } catch (java.io.IOException e) {
            return null;
        }
    }

    public static Bitmap decodeStream(java.io.InputStream is) {
        return decodeStream(is, null, null);
    }

    /** One of the {@code nDecode*} natives, its source bound. */
    private interface Source {
        long decode(float[] colorSpace, long reuse, int[] info, float[] outColorSpace)
                throws java.io.IOException;
    }

    /** {@code outMimeType} by the code a decode writes to {@code info[6]}. */
    private static final String[] MIME_TYPES = {
        "image/png", "image/jpeg", "image/gif", "image/bmp", "image/x-ico", "image/webp",
    };

    private static Bitmap decode(Rect outPadding, Options opts, Source source)
            throws java.io.IOException {
        validate(opts);
        int[] info = new int[7];
        float[] colorSpace = new float[17];
        boolean bounds = opts != null && opts.inJustDecodeBounds;
        boolean mutable = opts != null && opts.inMutable;
        // AOSP decodes into a mutable inBitmap and returns it; an immutable one is ignored.
        Bitmap reuse = opts != null && opts.inBitmap != null && opts.inBitmap.isMutable()
                ? opts.inBitmap : null;
        boolean scales = scales(opts);
        long retained = reuse != null ? reuse.retainForDecode() : 0;
        info[0] = opts != null ? opts.inSampleSize : 1;
        info[1] = scales ? opts.inDensity : 0;
        info[2] = scales ? opts.inTargetDensity : 0;
        info[3] = (bounds ? 1 : 0) | (reuse != null || mutable ? 2 : 0)
                | (opts != null && opts.inPreferredConfig == Bitmap.Config.RGB_565 ? 4 : 0)
                | (opts != null && opts.inPreferredConfig == Bitmap.Config.ALPHA_8 ? 8 : 0);
        info[6] = -1;
        long h = source.decode(opts != null && opts.inPreferredColorSpace != null
                        ? ((ColorSpace.Rgb) opts.inPreferredColorSpace).nativeForm() : null,
                retained, info, colorSpace);
        if (opts != null) {
            opts.outMimeType = info[6] >= 0 ? MIME_TYPES[info[6]] : null;
            if (opts.outMimeType != null) {
                opts.outWidth = info[0];
                opts.outHeight = info[1];
                // AOSP reports what the bitmap will be: HARDWARE when asked for.
                opts.outConfig = hardware(opts) ? Bitmap.Config.HARDWARE
                        : Bitmap.Config.values()[info[5]];
                opts.outColorSpace = Bitmap.fromNative(colorSpace, opts.outConfig);
                opts.origin = info[4];
            } else {
                opts.outWidth = -1;
                opts.outHeight = -1;
                opts.outColorSpace = null;
            }
        }
        if (h == 0) {
            // AOSP: no bitmap with inBitmap set, whatever the reason (too small an
            // allocation, undecodable data, inJustDecodeBounds).
            if (opts != null && opts.inBitmap != null) {
                throw new IllegalArgumentException("Problem decoding into existing bitmap");
            }
            return null;
        }
        if (h == retained) {
            reuse.reinit(info);
            return finish(reuse, outPadding, opts);
        }
        Bitmap bitmap = Bitmap.fromDecode(h, info, mutable, Bitmap.DENSITY_NONE);
        if (hardware(opts)) {
            // AOSP uploads the decoded pixels (Bitmap::allocateHardwareBitmap).
            bitmap.makeHardware();
        }
        return finish(bitmap, outPadding, opts);
    }

    /** {@code inPreferredConfig} is HARDWARE (never mutable: {@link #validate} checks). */
    private static boolean hardware(Options opts) {
        return opts != null && opts.inPreferredConfig == Bitmap.Config.HARDWARE;
    }

    /** AOSP {@code Options.validate}. */
    private static void validate(Options opts) {
        if (opts == null) {
            return;
        }
        if (opts.inBitmap != null) {
            if (opts.inBitmap.getConfig() == Bitmap.Config.HARDWARE) {
                throw new IllegalArgumentException(
                        "Bitmaps with Config.HARDWARE are always immutable");
            }
            if (opts.inBitmap.isRecycled()) {
                throw new IllegalArgumentException("Cannot reuse a recycled Bitmap");
            }
        }
        if (opts.inMutable && opts.inPreferredConfig == Bitmap.Config.HARDWARE) {
            throw new IllegalArgumentException("Bitmaps with Config.HARDWARE cannot be "
                    + "decoded into - they are immutable");
        }
        if (opts.inPreferredColorSpace != null) {
            if (!(opts.inPreferredColorSpace instanceof ColorSpace.Rgb)) {
                throw new IllegalArgumentException("The destination color space must use the "
                        + "RGB color model");
            }
            if (!opts.inPreferredColorSpace.equals(ColorSpace.get(ColorSpace.Named.BT2020_HLG))
                    && !opts.inPreferredColorSpace.equals(
                        ColorSpace.get(ColorSpace.Named.BT2020_PQ))
                    && ((ColorSpace.Rgb) opts.inPreferredColorSpace)
                        .getTransferParameters() == null) {
                throw new IllegalArgumentException("The destination color space must use an "
                        + "ICC parametric transfer function");
            }
        }
    }

    /**
     * Finishes a native decode: the density from the options (AOSP
     * {@code setDensityFromOptions}) and the nine-patch padding.
     */
    static Bitmap finish(Bitmap bitmap, Rect outPadding, Options opts) {
        int density = opts != null ? opts.inDensity : 0;
        if (density != 0) {
            bitmap.setDensity(density);
            int target = opts.inTargetDensity;
            if (target != 0 && density != target && density != opts.inScreenDensity
                    && (opts.inScaled || bitmap.getNinePatchChunk() != null)) {
                bitmap.setDensity(target);
            }
        } else {
            bitmap.setDensity(Bitmap.defaultDensity());
        }
        if (outPadding != null) {
            byte[] chunk = bitmap.getNinePatchChunk();
            if (chunk != null && NinePatch.isNinePatchChunk(chunk)) {
                NinePatch.readPadding(chunk, outPadding);
            } else {
                outPadding.set(-1, -1, -1, -1);
            }
        }
        return bitmap;
    }

    /** Whether the decode scales by the densities (AOSP {@code doDecode}). */
    private static boolean scales(Options opts) {
        return opts != null && opts.inScaled && opts.inDensity != 0 && opts.inTargetDensity != 0
                && opts.inDensity != opts.inScreenDensity;
    }

    public static class Options {
        public android.graphics.Bitmap inBitmap;
        public int inDensity;
        @Deprecated public boolean inDither;
        @Deprecated public boolean inInputShareable;
        public boolean inJustDecodeBounds;
        public boolean inMutable;
        @Deprecated public boolean inPreferQualityOverSpeed;
        public android.graphics.ColorSpace inPreferredColorSpace;
        public android.graphics.Bitmap.Config inPreferredConfig = Bitmap.Config.ARGB_8888;
        public boolean inPremultiplied = true;
        @Deprecated public boolean inPurgeable;
        public int inSampleSize;
        public boolean inScaled = true;
        public int inScreenDensity;
        public int inTargetDensity;
        public byte[] inTempStorage;
        @Deprecated public boolean mCancel;
        public android.graphics.ColorSpace outColorSpace;
        public android.graphics.Bitmap.Config outConfig;
        public int outHeight;
        public String outMimeType;
        public int outWidth;
        /** EXIF orientation of the image (1 = as stored): BitmapFactory ignores it, ImageDecoder applies it. */
        int origin = 1;

        public Options() {
        }

        @Deprecated public void requestCancelDecode() {
            mCancel = true;
        }
    }

    /**
     * Decodes {@code data[offset, offset + length)}. {@code info} holds the request
     * {@code [inSampleSize, inDensity, targetDensity, flags]} (flags: 1 bounds only, 2 mutable,
     * 4 RGB_565 for an opaque image, 8 ALPHA_8 for a grayscale one); the image is sampled, then scaled by
     * {@code targetDensity / inDensity} when both are non-zero. Returns a bitmap handle, or
     * 0 when the data is not an image or only bounds were asked; {@code info} then gets
     * {@code [width, height, opaque, nine-patch chunk length, EXIF origin, config ordinal]}
     * (if decoded), and {@code info[6]} the {@link #MIME_TYPES} index sniffed from the data
     * (-1 for none).
     * {@code reuse} is a handle from {@code Bitmap.retainForDecode} or 0: the pixels then go
     * into that bitmap's allocation and {@code reuse} is returned, or 0 if they don't fit.
     * {@code colorSpace} is the preferred space's {@code ColorSpace.Rgb.nativeForm} or null;
     * {@code outColorSpace} (17 floats) gets the decoded space for {@code Bitmap.fromNative}.
     */
    private static native long nDecode(byte[] data, int offset, int length, float[] colorSpace,
            long reuse, int[] info, float[] outColorSpace);

    /**
     * {@link #nDecode} of {@code fd} from its offset to its end, read natively (its offset
     * then kept with {@code keepOffset}, else moved to the end); bounds only read the header
     * of a regular file.
     */
    private static native long nDecodeFd(java.io.FileDescriptor fd, boolean keepOffset,
            float[] colorSpace, long reuse, int[] info, float[] outColorSpace)
            throws java.io.IOException;

    /**
     * {@link #nDecode} of {@code fd}'s bytes {@code [offset, offset + length)} (to its end for
     * a negative {@code length}), read natively without moving its offset; bounds only read
     * the header of a regular file.
     */
    private static native long nDecodeFdRange(java.io.FileDescriptor fd, long offset,
            long length, float[] colorSpace, long reuse, int[] info, float[] outColorSpace)
            throws java.io.IOException;

    /**
     * {@link #nDecode} of the rest of {@code is}, read through {@code storage}; bounds only
     * read what the header takes.
     */
    private static native long nDecodeStream(java.io.InputStream is, byte[] storage,
            float[] colorSpace, long reuse, int[] info, float[] outColorSpace)
            throws java.io.IOException;

    /**
     * {@link #nDecode} of the rest of the asset stream whose native asset is {@code asset}
     * (its lock held), read natively; bounds only read what the header takes.
     */
    private static native long nDecodeAsset(long asset, float[] colorSpace, long reuse,
            int[] info, float[] outColorSpace) throws java.io.IOException;
}
