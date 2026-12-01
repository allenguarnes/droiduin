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
 * A graphics buffer in plain memory (natives: {@code ndk/shim/hardware_buffer.rs}), shared with
 * native code as the same {@code AHardwareBuffer}. Color formats, {@code BLOB} and
 * {@code YCBCR_420_888} allocate with any usage but protected content; depth and stencil
 * formats need a GPU allocator and fail as on a device without them. Each object holds one
 * reference to its native buffer, dropped by {@link #close} (or once unreachable).
 *
 * <p>ponytail: the host's EGL can't import these (no {@code EGLImage} from a HardwareBuffer),
 * so GL pipelines that render into one still fail at that step; the natives name the upgrade.
 */
public final class HardwareBuffer implements java.lang.AutoCloseable, android.os.Parcelable {
    static {
        droiduin.Native.bind(HardwareBuffer.class);
    }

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
    private static final class Holder {
        static final java.lang.ref.Cleaner CLEANER = android.system.SystemCleaner.cleaner();
    }

    /** Drops the object's native reference once, on close or when unreachable. */
    private static final class NativeRef implements Runnable {
        private long mHandle;

        NativeRef(long handle) {
            mHandle = handle;
        }

        @Override
        public synchronized void run() {
            if (mHandle != 0) {
                nRelease(mHandle);
                mHandle = 0;
            }
        }

        synchronized long handle() {
            return mHandle;
        }
    }

    private final NativeRef mRef;
    private final java.lang.ref.Cleaner.Cleanable mCleanable;
    private final int mWidth;
    private final int mHeight;
    private final int mFormat;
    private final int mLayers;
    private final long mUsage;
    private final long mId;

    /** Takes over one native reference. */
    private HardwareBuffer(long handle) {
        long[] d = new long[6];
        nDescribe(handle, d);
        mWidth = (int) d[0];
        mHeight = (int) d[1];
        mFormat = (int) d[2];
        mLayers = (int) d[3];
        mUsage = d[4];
        mId = d[5];
        mRef = new NativeRef(handle);
        mCleanable = Holder.CLEANER.register(this, mRef);
    }

    /** {@code AHardwareBuffer_toHardwareBuffer}: wraps a native buffer it already acquired. */
    private static HardwareBuffer fromNative(long handle) {
        return new HardwareBuffer(handle);
    }

    public static HardwareBuffer create(int width, int height, int format, int layers,
            long usage) {
        checkArgs(width, height, format, layers);
        long handle = nAllocate(width, height, format, layers, usage);
        if (handle == 0) {
            throw new IllegalArgumentException("Unable to create a HardwareBuffer, either the "
                    + "dimensions passed were too large, too many image layers were requested, "
                    + "or an invalid set of usage flags or invalid format was passed");
        }
        return new HardwareBuffer(handle);
    }

    public static boolean isSupported(int width, int height, int format, int layers,
            long usage) {
        checkArgs(width, height, format, layers);
        return nSupported(width, height, format, layers, usage);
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

    /** The native {@code AHardwareBuffer*} (not acquired), 0 once closed. */
    @droiduin.Internal
    public long nativeHandle() {
        return mRef.handle();
    }

    /**
     * The buffer's memory (Android's layout, stride = width), valid until {@link #close}:
     * callers keep this object open while they use it.
     */
    @droiduin.Internal
    public java.nio.ByteBuffer pixels() {
        long h = mRef.handle();
        if (h == 0) {
            throw closed("memory");
        }
        return nBuffer(h).order(java.nio.ByteOrder.nativeOrder());
    }

    private IllegalStateException closed(String name) {
        return new IllegalStateException("This HardwareBuffer has been closed and its "
                + name + " cannot be obtained.");
    }

    private void checkOpen(String name) {
        if (isClosed()) {
            throw closed(name);
        }
    }

    public void close() {
        mCleanable.clean();
    }

    public boolean isClosed() {
        return mRef.handle() == 0;
    }

    public int describeContents() {
        return android.os.Parcelable.CONTENTS_FILE_DESCRIPTOR;
    }

    public int getFormat() {
        checkOpen("format");
        return mFormat;
    }

    public int getHeight() {
        checkOpen("height");
        return mHeight;
    }

    public long getId() {
        checkOpen("id");
        return mId;
    }

    public int getLayers() {
        checkOpen("layer count");
        return mLayers;
    }

    public long getUsage() {
        checkOpen("usage");
        return mUsage;
    }

    public int getWidth() {
        checkOpen("width");
        return mWidth;
    }

    /** There are no other processes to hand the buffer to. */
    public void writeToParcel(android.os.Parcel dest, int flags) {
        throw new UnsupportedOperationException("HardwareBuffers are not parcelable here");
    }

    private static native long nAllocate(int width, int height, int format, int layers,
            long usage);
    private static native boolean nSupported(int width, int height, int format, int layers,
            long usage);
    private static native void nRelease(long handle);
    private static native void nDescribe(long handle, long[] out);
    private static native java.nio.ByteBuffer nBuffer(long handle);
}
