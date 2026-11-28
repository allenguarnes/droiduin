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
 * from the APK and are shared process-wide, except with an {@code inSampleSize} above 1, which
 * decodes the file's bytes like a stream. {@code inSampleSize} gives AOSP's sizes (JPEG
 * rounds up, PNG down, WebP to nearest), which image loaders size their pooled bitmaps by.
 * A mutable {@code inBitmap} is decoded into as AOSP: its allocation is laid out again at the
 * decoded size and config, and it is returned; a decode that fails with one set, or whose
 * pixels don't fit it, throws. Shared resource decodes ignore it. {@code inPreferredConfig} RGB_565
 * applies to opaque images; other configs are ignored (ARGB_8888). Color spaces follow AOSP: the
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
        return decode(data, offset, length, null, opts);
    }

    public static Bitmap decodeByteArray(byte[] data, int offset, int length) {
        return decodeByteArray(data, offset, length, null);
    }

    public static Bitmap decodeFile(String pathName, Options opts) {
        try (java.io.InputStream in = new java.io.FileInputStream(pathName)) {
            return decodeStream(in, null, opts);
        } catch (java.io.IOException e) {
            android.util.Log.e("BitmapFactory", "Unable to decode file: " + e);
            return null;
        }
    }

    public static Bitmap decodeFile(String pathName) {
        return decodeFile(pathName, null);
    }

    public static Bitmap decodeFileDescriptor(java.io.FileDescriptor fd, Rect outPadding,
            Options opts) {
        return decodeStream(new java.io.FileInputStream(fd), outPadding, opts);
    }

    public static Bitmap decodeFileDescriptor(java.io.FileDescriptor fd) {
        return decodeFileDescriptor(fd, null, null);
    }

    public static Bitmap decodeResource(Resources res, int id, Options opts) {
        TypedValue value = new TypedValue();
        res.getValue(id, value, true);
        if (opts == null) {
            opts = new Options();
        }
        if (opts.inSampleSize > 1 || opts.inPreferredColorSpace != null) {
            // Sampled or converted pixels are not the shared ones: decode the file's bytes, as
            // AOSP.
            try (java.io.InputStream is = res.openRawResource(id, value)) {
                return decodeResourceStream(res, value, is, null, opts);
            } catch (Resources.NotFoundException | java.io.IOException e) {
                return null;
            }
        }
        resourceDensities(res, value, opts);
        boolean scales = scales(opts);
        int[] info = new int[5];
        long h;
        try {
            h = res.decodeImage(value, id, scales ? opts.inDensity : 0,
                    scales ? opts.inTargetDensity : 0, info);
        } catch (Resources.NotFoundException e) {
            return null;
        }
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
        byte[] data;
        try {
            data = is.readAllBytes();
        } catch (java.io.IOException e) {
            return null;
        }
        return decode(data, 0, data.length, outPadding, opts);
    }

    public static Bitmap decodeStream(java.io.InputStream is) {
        return decodeStream(is, null, null);
    }

    private static Bitmap decode(byte[] data, int offset, int length, Rect outPadding,
            Options opts) {
        validate(opts);
        int[] info = new int[6];
        float[] colorSpace = new float[17];
        boolean bounds = opts != null && opts.inJustDecodeBounds;
        boolean mutable = opts != null && opts.inMutable;
        // AOSP decodes into a mutable inBitmap and returns it; an immutable one is ignored.
        Bitmap reuse = opts != null && opts.inBitmap != null && opts.inBitmap.isMutable()
                ? opts.inBitmap : null;
        boolean scales = scales(opts);
        long retained = reuse != null ? reuse.retainForDecode() : 0;
        long h = nDecode(data, offset, length, opts != null ? opts.inSampleSize : 1,
                scales ? opts.inDensity : 0, scales ? opts.inTargetDensity : 0, bounds,
                reuse != null || mutable,
                opts != null && opts.inPreferredConfig == Bitmap.Config.RGB_565,
                opts != null && opts.inPreferredColorSpace != null
                        ? ((ColorSpace.Rgb) opts.inPreferredColorSpace).nativeForm() : null,
                retained, info, colorSpace);
        if (opts != null) {
            opts.outMimeType = mimeType(data, offset, length);
            if (opts.outMimeType != null) {
                opts.outWidth = info[0];
                opts.outHeight = info[1];
                opts.outConfig = Bitmap.Config.values()[info[5]];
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
        return finish(Bitmap.fromDecode(h, info, mutable, Bitmap.DENSITY_NONE), outPadding,
                opts);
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

    private static String mimeType(byte[] d, int off, int len) {
        if (len >= 8 && (d[off] & 0xFF) == 0x89 && d[off + 1] == 'P' && d[off + 2] == 'N') {
            return "image/png";
        }
        if (len >= 3 && (d[off] & 0xFF) == 0xFF && (d[off + 1] & 0xFF) == 0xD8) {
            return "image/jpeg";
        }
        if (len >= 6 && d[off] == 'G' && d[off + 1] == 'I' && d[off + 2] == 'F') {
            return "image/gif";
        }
        if (len >= 2 && d[off] == 'B' && d[off + 1] == 'M') {
            return "image/bmp";
        }
        if (len >= 4 && d[off] == 0 && d[off + 1] == 0 && d[off + 2] == 1 && d[off + 3] == 0) {
            return "image/x-ico";
        }
        if (len >= 12 && d[off] == 'R' && d[off + 1] == 'I' && d[off + 8] == 'W'
                && d[off + 9] == 'E') {
            return "image/webp";
        }
        return null;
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
     * Decodes {@code data[offset, offset + length)}, sampled by {@code sample}
     * ({@code inSampleSize}) and then scaled by {@code targetDensity / inDensity} when both are
     * non-zero; {@code rgb565} decodes an opaque image to RGB_565. Returns a bitmap handle, or
     * 0 when the data is not an image or only bounds were asked; {@code outInfo} gets
     * {@code [width, height, opaque, nine-patch chunk length, EXIF origin, config ordinal]}.
     * {@code reuse} is a handle from {@code Bitmap.retainForDecode} or 0: the pixels then go
     * into that bitmap's allocation and {@code reuse} is returned, or 0 if they don't fit.
     * {@code colorSpace} is the preferred space's {@code ColorSpace.Rgb.nativeForm} or null;
     * {@code outColorSpace} (17 floats) gets the decoded space for {@code Bitmap.fromNative}.
     */
    private static native long nDecode(byte[] data, int offset, int length, int sample,
            int inDensity, int targetDensity, boolean boundsOnly, boolean mutable,
            boolean rgb565, float[] colorSpace, long reuse, int[] outInfo,
            float[] outColorSpace);
}
