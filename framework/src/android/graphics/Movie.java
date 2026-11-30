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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/Movie.java @ android-15.0.0_r36

package android.graphics;

/**
 * An animated image (GIF, animated WebP): its frames decoded up front by Skia's codec
 * ({@code natives/graphics/movie.rs}) into immutable bitmaps. {@link #setTime} picks the frame
 * shown at a time (clamped to the duration, as Skia's movie), and {@link #draw} draws it as a
 * bitmap, unscaled by density as on Android.
 */
@Deprecated
public class Movie {
    static {
        droiduin.Native.bind(Movie.class);
    }

    private final Bitmap[] mFrames;
    /** Start time of each frame, ms. */
    private final int[] mStarts;
    private final int mDuration;
    private final int mWidth;
    private final int mHeight;
    private final boolean mOpaque;
    private int mTime;
    private int mIndex;

    private Movie(Bitmap[] frames, int[] starts, int duration, int[] info) {
        mFrames = frames;
        mStarts = starts;
        mDuration = duration;
        mWidth = info[0];
        mHeight = info[1];
        mOpaque = info[2] != 0;
    }

    public int width() {
        return mWidth;
    }

    public int height() {
        return mHeight;
    }

    public boolean isOpaque() {
        return mOpaque;
    }

    public int duration() {
        return mDuration;
    }

    /** True when the time selects another frame. */
    public boolean setTime(int relativeMilliseconds) {
        int time = Math.min(relativeMilliseconds, mDuration);
        if (time == mTime) {
            return false;
        }
        mTime = time;
        int i = mFrames.length - 1;
        while (i > 0 && mStarts[i] > time) {
            i--;
        }
        if (i == mIndex) {
            return false;
        }
        mIndex = i;
        return true;
    }

    public void draw(Canvas canvas, float x, float y, Paint paint) {
        canvas.drawBitmap(mFrames[mIndex], x, y, paint);
    }

    public void draw(Canvas canvas, float x, float y) {
        draw(canvas, x, y, null);
    }

    /** The whole stream, decoded; null if it is no image Skia decodes or cannot be read. */
    public static Movie decodeStream(java.io.InputStream is) {
        if (is == null) {
            return null;
        }
        try {
            byte[] data = is.readAllBytes();
            return decodeByteArray(data, 0, data.length);
        } catch (java.io.IOException e) {
            return null;
        }
    }

    public static Movie decodeByteArray(byte[] data, int offset, int length) {
        if ((offset | length) < 0 || offset + length > data.length) {
            throw new ArrayIndexOutOfBoundsException();
        }
        int[] info = new int[3];
        long[] r = nDecode(data, offset, length, info);
        if (r == null) {
            return null;
        }
        int n = r.length / 2;
        Bitmap[] frames = new Bitmap[n];
        int[] starts = new int[n];
        int t = 0;
        int[] bitmapInfo = {info[0], info[1], info[2], 0};
        for (int i = 0; i < n; i++) {
            frames[i] = Bitmap.fromDecode(r[i], bitmapInfo, false, Bitmap.DENSITY_NONE);
            starts[i] = t;
            t += (int) r[n + i];
        }
        return new Movie(frames, starts, t, info);
    }

    public static Movie decodeFile(String pathName) {
        java.io.InputStream is;
        try {
            is = new java.io.FileInputStream(pathName);
        } catch (java.io.FileNotFoundException e) {
            return null;
        }
        Movie moov = null;
        try {
            moov = decodeStream(is);
            is.close();
        } catch (java.io.IOException e) {
            // As AOSP: a failure to close keeps the movie.
        }
        return moov;
    }

    private static native long[] nDecode(byte[] data, int offset, int length, int[] info);
}
