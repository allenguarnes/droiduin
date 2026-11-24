/*
 * Copyright (C) 2023 The Android Open Source Project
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
// Derived from AOSP frameworks/base/graphics/java/android/graphics/Gainmap.java @ android-15.0.0_r36

package android.graphics;

/**
 * An HDR gain map: its image and the parameters of Skia's {@code SkGainmapInfo}, with
 * SkGainmapInfo's defaults, held in Java. Nothing applies it: the display is SDR, where Android
 * also shows the base image unchanged. Decoders here produce no gain maps, so
 * {@link Bitmap#hasGainmap} is only true for one an app set.
 */
public final class Gainmap implements android.os.Parcelable {
    public static final int GAINMAP_DIRECTION_SDR_TO_HDR = 0;
    public static final int GAINMAP_DIRECTION_HDR_TO_SDR = 1;

    private Bitmap mGainmapContents;
    private float[] mRatioMin = {1, 1, 1};
    private float[] mRatioMax = {2, 2, 2};
    private float[] mGamma = {1, 1, 1};
    private float[] mEpsilonSdr = {0, 0, 0};
    private float[] mEpsilonHdr = {0, 0, 0};
    private float mDisplayRatioSdr = 1;
    private float mDisplayRatioHdr = 2;
    private ColorSpace mAlternativePrimaries;
    private int mDirection = GAINMAP_DIRECTION_SDR_TO_HDR;

    public Gainmap(Bitmap gainmapContents) {
        setGainmapContents(gainmapContents);
    }

    public Gainmap(Gainmap gainmap, Bitmap gainmapContents) {
        mRatioMin = gainmap.mRatioMin.clone();
        mRatioMax = gainmap.mRatioMax.clone();
        mGamma = gainmap.mGamma.clone();
        mEpsilonSdr = gainmap.mEpsilonSdr.clone();
        mEpsilonHdr = gainmap.mEpsilonHdr.clone();
        mDisplayRatioSdr = gainmap.mDisplayRatioSdr;
        mDisplayRatioHdr = gainmap.mDisplayRatioHdr;
        mAlternativePrimaries = gainmap.mAlternativePrimaries;
        mDirection = gainmap.mDirection;
        setGainmapContents(gainmapContents);
    }

    public Bitmap getGainmapContents() {
        return mGainmapContents;
    }

    public void setGainmapContents(Bitmap bitmap) {
        if (bitmap.isRecycled()) {
            throw new IllegalArgumentException("Bitmap is recycled");
        }
        mGainmapContents = bitmap;
    }

    public void setRatioMin(float r, float g, float b) {
        mRatioMin = new float[] {r, g, b};
    }

    public float[] getRatioMin() {
        return mRatioMin.clone();
    }

    public void setRatioMax(float r, float g, float b) {
        mRatioMax = new float[] {r, g, b};
    }

    public float[] getRatioMax() {
        return mRatioMax.clone();
    }

    public void setGamma(float r, float g, float b) {
        mGamma = new float[] {r, g, b};
    }

    public float[] getGamma() {
        return mGamma.clone();
    }

    public void setEpsilonSdr(float r, float g, float b) {
        mEpsilonSdr = new float[] {r, g, b};
    }

    public float[] getEpsilonSdr() {
        return mEpsilonSdr.clone();
    }

    public void setEpsilonHdr(float r, float g, float b) {
        mEpsilonHdr = new float[] {r, g, b};
    }

    public float[] getEpsilonHdr() {
        return mEpsilonHdr.clone();
    }

    public void setDisplayRatioForFullHdr(float max) {
        if (!Float.isFinite(max) || max < 1f) {
            throw new IllegalArgumentException(
                    "setDisplayRatioForFullHdr must be >= 1.0f, got = " + max);
        }
        mDisplayRatioHdr = max;
    }

    public float getDisplayRatioForFullHdr() {
        return mDisplayRatioHdr;
    }

    public void setMinDisplayRatioForHdrTransition(float min) {
        if (!Float.isFinite(min) || min < 1f) {
            throw new IllegalArgumentException(
                    "setMinDisplayRatioForHdrTransition must be >= 1.0f, got = " + min);
        }
        mDisplayRatioSdr = min;
    }

    public float getMinDisplayRatioForHdrTransition() {
        return mDisplayRatioSdr;
    }

    public void setAlternativeImagePrimaries(ColorSpace colorSpace) {
        mAlternativePrimaries = colorSpace;
    }

    public ColorSpace getAlternativeImagePrimaries() {
        return mAlternativePrimaries;
    }

    public void setGainmapDirection(int direction) {
        if (direction != GAINMAP_DIRECTION_SDR_TO_HDR
                && direction != GAINMAP_DIRECTION_HDR_TO_SDR) {
            throw new IllegalArgumentException("Invalid gainmap direction: " + direction);
        }
        mDirection = direction;
    }

    public int getGainmapDirection() {
        return mDirection;
    }

    public int describeContents() {
        return 0;
    }

    /** The contents, then the parameters (the alternative primaries are not parceled). */
    public void writeToParcel(android.os.Parcel dest, int flags) {
        dest.writeTypedObject(mGainmapContents, flags);
        for (float[] v : new float[][] {mRatioMin, mRatioMax, mGamma, mEpsilonSdr, mEpsilonHdr}) {
            dest.writeFloatArray(v);
        }
        dest.writeFloat(mDisplayRatioSdr);
        dest.writeFloat(mDisplayRatioHdr);
        dest.writeInt(mDirection);
    }

    public static final android.os.Parcelable.Creator<Gainmap> CREATOR =
            new android.os.Parcelable.Creator<Gainmap>() {
                public Gainmap createFromParcel(android.os.Parcel in) {
                    Gainmap gm = new Gainmap(in.readTypedObject(Bitmap.CREATOR));
                    gm.mRatioMin = in.createFloatArray();
                    gm.mRatioMax = in.createFloatArray();
                    gm.mGamma = in.createFloatArray();
                    gm.mEpsilonSdr = in.createFloatArray();
                    gm.mEpsilonHdr = in.createFloatArray();
                    gm.mDisplayRatioSdr = in.readFloat();
                    gm.mDisplayRatioHdr = in.readFloat();
                    gm.mDirection = in.readInt();
                    return gm;
                }

                public Gainmap[] newArray(int size) {
                    return new Gainmap[size];
                }
            };
}
