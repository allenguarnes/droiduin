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
// Derived from AOSP frameworks/base/core/java/android/hardware/HardwareBuffer.java @ android-15.0.0_r36

package android.hardware;

/**
 * Graphics buffers shared with the GPU and other processes: none can be allocated here (no
 * gralloc), which is AOSP's answer on a device that supports none of the requested
 * configurations: {@link #isSupported} is false and {@link #create} throws the
 * IllegalArgumentException AOSP throws when allocation fails. No instance is ever handed out,
 * so instance members act as on a closed buffer.
 */
public final class HardwareBuffer implements java.lang.AutoCloseable, android.os.Parcelable {
    public static final int BLOB = 33;
    public static final android.os.Parcelable.Creator<android.hardware.HardwareBuffer> CREATOR = null;
    public static final int DS_24UI8 = 50;
    public static final int DS_FP32UI8 = 52;
    public static final int D_16 = 48;
    public static final int D_24 = 49;
    public static final int D_FP32 = 51;
    public static final int RGBA_10101010 = 59;
    public static final int RGBA_1010102 = 43;
    public static final int RGBA_8888 = 1;
    public static final int RGBA_FP16 = 22;
    public static final int RGBX_8888 = 2;
    public static final int RGB_565 = 4;
    public static final int RGB_888 = 3;
    public static final int RG_1616 = 58;
    public static final int R_16 = 57;
    public static final int R_8 = 56;
    public static final int S_UI8 = 53;
    public static final long USAGE_COMPOSER_OVERLAY = 2048L;
    public static final long USAGE_CPU_READ_OFTEN = 3L;
    public static final long USAGE_CPU_READ_RARELY = 2L;
    public static final long USAGE_CPU_WRITE_OFTEN = 48L;
    public static final long USAGE_CPU_WRITE_RARELY = 32L;
    public static final long USAGE_FRONT_BUFFER = 4294967296L;
    public static final long USAGE_GPU_COLOR_OUTPUT = 512L;
    public static final long USAGE_GPU_CUBE_MAP = 33554432L;
    public static final long USAGE_GPU_DATA_BUFFER = 16777216L;
    public static final long USAGE_GPU_MIPMAP_COMPLETE = 67108864L;
    public static final long USAGE_GPU_SAMPLED_IMAGE = 256L;
    public static final long USAGE_PROTECTED_CONTENT = 16384L;
    public static final long USAGE_SENSOR_DIRECT_DATA = 8388608L;
    public static final long USAGE_VIDEO_ENCODE = 65536L;
    public static final int YCBCR_420_888 = 35;
    public static final int YCBCR_P010 = 54;
    public static final int YCBCR_P210 = 60;
    private HardwareBuffer() {
    }

    /** AOSP's argument checks, then its allocation-failure exception. */
    public static HardwareBuffer create(int width, int height, int format, int layers,
            long usage) {
        checkArgs(width, height, format, layers);
        throw new IllegalArgumentException("Unable to create a HardwareBuffer, either the "
                + "dimensions passed were too large, too many image layers were requested, "
                + "or an invalid set of usage flags or invalid format was passed");
    }

    public static boolean isSupported(int width, int height, int format, int layers,
            long usage) {
        checkArgs(width, height, format, layers);
        return false;
    }

    private static void checkArgs(int width, int height, int format, int layers) {
        if (width <= 0) {
            throw new IllegalArgumentException("Invalid width " + width);
        }
        if (height <= 0) {
            throw new IllegalArgumentException("Invalid height " + height);
        }
        if (layers <= 0) {
            throw new IllegalArgumentException("Invalid layer count " + layers);
        }
        if (format == BLOB && height != 1) {
            throw new IllegalArgumentException("Height must be 1 when using the BLOB format");
        }
    }

    private static IllegalStateException closed(String name) {
        return new IllegalStateException("This HardwareBuffer has been closed and its "
                + name + " cannot be obtained.");
    }

    public void close() {
    }

    public boolean isClosed() {
        return true;
    }

    public int describeContents() {
        return android.os.Parcelable.CONTENTS_FILE_DESCRIPTOR;
    }

    public int getFormat() {
        throw closed("format");
    }

    public int getHeight() {
        throw closed("height");
    }

    public long getId() {
        throw closed("id");
    }

    public int getLayers() {
        throw closed("layer count");
    }

    public long getUsage() {
        throw closed("usage");
    }

    public int getWidth() {
        throw closed("width");
    }

    public void writeToParcel(android.os.Parcel dest, int flags) {
        throw new IllegalStateException("This HardwareBuffer has been closed and cannot be "
                + "written to a parcel.");
    }
}
