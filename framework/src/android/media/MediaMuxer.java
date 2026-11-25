/*
 * Copyright (C) 2013 The Android Open Source Project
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
// Derived from AOSP frameworks/base/media/java/android/media/MediaMuxer.java @ android-15.0.0_r36

package android.media;

/**
 * Writes MP4, WebM, 3GP, HEIF (AVIF images: the only HEIF the system FFmpeg writes) and Ogg
 * files through the system FFmpeg's libavformat ({@link NativeMuxer}), with AOSP's state
 * machine and exceptions. The native muxer writes to its own duplicate of the descriptor.
 * Calls are serialized on the muxer, as AOSP's native muxer locks: apps write audio and video
 * samples from their own threads, and FFmpeg's muxers are not thread-safe.
 */
public final class MediaMuxer {
    public static final class OutputFormat {
        OutputFormat() {
        }
        public static final int MUXER_OUTPUT_MPEG_4 = 0;
        public static final int MUXER_OUTPUT_WEBM = 1;
        public static final int MUXER_OUTPUT_3GPP = 2;
        public static final int MUXER_OUTPUT_HEIF = 3;
        public static final int MUXER_OUTPUT_OGG = 4;
    }

    private static final int MUXER_OUTPUT_FIRST = OutputFormat.MUXER_OUTPUT_MPEG_4;
    private static final int MUXER_OUTPUT_LAST = OutputFormat.MUXER_OUTPUT_OGG;

    // Muxer internal states.
    private static final int MUXER_STATE_UNINITIALIZED = -1;
    private static final int MUXER_STATE_INITIALIZED = 0;
    private static final int MUXER_STATE_STARTED = 1;
    private static final int MUXER_STATE_STOPPED = 2;

    private int mState = MUXER_STATE_UNINITIALIZED;
    private int mLastTrackIndex = -1;
    private final NativeRef mRef = new NativeRef();

    /** Frees the native muxer once the MediaMuxer is unreachable or released. */
    private static final class NativeRef implements Runnable {
        volatile long handle;

        @Override
        public void run() {
            long h = handle;
            handle = 0;
            if (h != 0) {
                NativeMuxer.nFree(h);
            }
        }
    }

    private String convertMuxerStateCodeToString(int aState) {
        switch (aState) {
            case MUXER_STATE_UNINITIALIZED:
                return "UNINITIALIZED";
            case MUXER_STATE_INITIALIZED:
                return "INITIALIZED";
            case MUXER_STATE_STARTED:
                return "STARTED";
            case MUXER_STATE_STOPPED:
                return "STOPPED";
            default:
                return "UNKNOWN";
        }
    }

    public MediaMuxer(String path, int format) throws java.io.IOException {
        if (path == null) {
            throw new IllegalArgumentException("path must not be null");
        }
        // Droiduin: "rw", not AOSP's "rws": synchronous writes would sync every sample.
        java.io.RandomAccessFile file = null;
        try {
            file = new java.io.RandomAccessFile(path, "rw");
            file.setLength(0);
            setUpMediaMuxer(file.getFD(), format);
        } finally {
            if (file != null) {
                file.close();
            }
        }
    }

    public MediaMuxer(java.io.FileDescriptor fd, int format) throws java.io.IOException {
        setUpMediaMuxer(fd, format);
    }

    private void setUpMediaMuxer(java.io.FileDescriptor fd, int format)
            throws java.io.IOException {
        if (format < MUXER_OUTPUT_FIRST || format > MUXER_OUTPUT_LAST) {
            throw new IllegalArgumentException("format: " + format + " is invalid");
        }
        mRef.handle = NativeMuxer.nOpen(fd, format);
        NativeAudio.CLEANER.register(this, mRef);
        mState = MUXER_STATE_INITIALIZED;
    }

    public synchronized void setOrientationHint(int degrees) {
        if (degrees != 0 && degrees != 90 && degrees != 180 && degrees != 270) {
            throw new IllegalArgumentException("Unsupported angle: " + degrees);
        }
        if (mState == MUXER_STATE_INITIALIZED) {
            NativeMuxer.nSetOrientation(mRef.handle, degrees);
        } else {
            throw new IllegalStateException("Can't set rotation degrees due"
                    + " to wrong state(" + convertMuxerStateCodeToString(mState) + ")");
        }
    }

    public synchronized void setLocation(float latitude, float longitude) {
        int latitudex10000 = Math.round(latitude * 10000);
        int longitudex10000 = Math.round(longitude * 10000);

        if (latitudex10000 > 900000 || latitudex10000 < -900000) {
            String msg = "Latitude: " + latitude + " out of range.";
            throw new IllegalArgumentException(msg);
        }
        if (longitudex10000 > 1800000 || longitudex10000 < -1800000) {
            String msg = "Longitude: " + longitude + " out of range";
            throw new IllegalArgumentException(msg);
        }

        if (mState == MUXER_STATE_INITIALIZED && mRef.handle != 0) {
            NativeMuxer.nSetLocation(mRef.handle, latitudex10000, longitudex10000);
        } else {
            throw new IllegalStateException("Can't set location due to wrong state("
                    + convertMuxerStateCodeToString(mState) + ")");
        }
    }

    public synchronized void start() {
        if (mRef.handle == 0) {
            throw new IllegalStateException("Muxer has been released!");
        }
        if (mState == MUXER_STATE_INITIALIZED) {
            NativeMuxer.nStart(mRef.handle);
            mState = MUXER_STATE_STARTED;
        } else {
            throw new IllegalStateException("Can't start due to wrong state("
                    + convertMuxerStateCodeToString(mState) + ")");
        }
    }

    public synchronized void stop() {
        if (mState == MUXER_STATE_STARTED) {
            try {
                NativeMuxer.nStop(mRef.handle);
            } finally {
                mState = MUXER_STATE_STOPPED;
            }
        } else {
            throw new IllegalStateException("Can't stop due to wrong state("
                    + convertMuxerStateCodeToString(mState) + ")");
        }
    }

    public synchronized int addTrack(android.media.MediaFormat format) {
        if (format == null) {
            throw new IllegalArgumentException("format must not be null.");
        }
        if (mState != MUXER_STATE_INITIALIZED) {
            throw new IllegalStateException("Muxer is not initialized.");
        }
        if (mRef.handle == 0) {
            throw new IllegalStateException("Muxer has been released!");
        }
        if (format.getMap().isEmpty()) {
            throw new IllegalArgumentException("format must not be empty.");
        }
        // Droiduin: the keys the native muxer takes, instead of the whole map.
        String mime = format.getString(MediaFormat.KEY_MIME);
        if (mime == null) {
            throw new IllegalArgumentException("ConvertKeyValueArraysToMessage got an error");
        }
        java.util.List<byte[]> csd = new java.util.ArrayList<>();
        for (int i = 0; format.containsKey("csd-" + i); i++) {
            java.nio.ByteBuffer b = format.getByteBuffer("csd-" + i);
            if (b != null) {
                byte[] bytes = new byte[b.remaining()];
                b.duplicate().get(bytes);
                csd.add(bytes);
            }
        }
        int[] ints = {
            format.getInteger(MediaFormat.KEY_WIDTH, 0),
            format.getInteger(MediaFormat.KEY_HEIGHT, 0),
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0),
            format.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 0),
            format.getInteger(MediaFormat.KEY_BIT_RATE, 0),
        };
        int trackIndex = NativeMuxer.nAddTrack(mRef.handle, mime,
                csd.toArray(new byte[0][]), ints, format.getString(MediaFormat.KEY_LANGUAGE));

        // Track index number is expected to incremented as addTrack succeed.
        // However, if format is invalid, it will get a negative trackIndex.
        if (mLastTrackIndex >= trackIndex) {
            throw new IllegalArgumentException("Invalid format.");
        }
        mLastTrackIndex = trackIndex;
        return trackIndex;
    }

    public synchronized void writeSampleData(int trackIndex, java.nio.ByteBuffer byteBuf,
            android.media.MediaCodec.BufferInfo bufferInfo) {
        if (trackIndex < 0 || trackIndex > mLastTrackIndex) {
            throw new IllegalArgumentException("trackIndex is invalid");
        }

        if (byteBuf == null) {
            throw new IllegalArgumentException("byteBuffer must not be null");
        }

        if (bufferInfo == null) {
            throw new IllegalArgumentException("bufferInfo must not be null");
        }
        if (bufferInfo.size < 0 || bufferInfo.offset < 0
                || (bufferInfo.offset + bufferInfo.size) > byteBuf.capacity()) {
            throw new IllegalArgumentException("bufferInfo must specify a"
                    + " valid buffer offset and size");
        }

        if (mRef.handle == 0) {
            throw new IllegalStateException("Muxer has been released!");
        }

        if (mState != MUXER_STATE_STARTED) {
            throw new IllegalStateException("Can't write, muxer is not started");
        }

        if (byteBuf.isDirect()) {
            NativeMuxer.nWrite(mRef.handle, trackIndex, byteBuf, bufferInfo.offset,
                    bufferInfo.size, bufferInfo.presentationTimeUs, bufferInfo.flags);
        } else if (byteBuf.hasArray()) {
            NativeMuxer.nWriteArray(mRef.handle, trackIndex, byteBuf.array(),
                    byteBuf.arrayOffset() + bufferInfo.offset, bufferInfo.size,
                    bufferInfo.presentationTimeUs, bufferInfo.flags);
        } else {
            // A read-only heap buffer: copy the sample out.
            byte[] copy = new byte[bufferInfo.size];
            java.nio.ByteBuffer d = byteBuf.duplicate();
            d.clear();
            d.position(bufferInfo.offset);
            d.get(copy);
            NativeMuxer.nWriteArray(mRef.handle, trackIndex, copy, 0, copy.length,
                    bufferInfo.presentationTimeUs, bufferInfo.flags);
        }
    }

    public synchronized void release() {
        if (mState == MUXER_STATE_STARTED) {
            stop();
        }
        mRef.run();
        mState = MUXER_STATE_UNINITIALIZED;
    }
}
