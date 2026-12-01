package android.media;

/**
 * Natives behind AudioTrack, SoundPool and MediaPlayer (Rust `natives/audio.rs`).
 *
 * <p>Stream handles own a native output stream. Callers serialize calls per handle, wake any
 * blocked writer with {@link #nInterrupt} and wait it out before {@link #nRelease}.
 */
final class NativeAudio {
    static {
        droiduin.Native.bind(NativeAudio.class);
    }

    private NativeAudio() {
    }

    /** {@code nCreateTrack} encodings. */
    static final int S16 = 0;
    static final int F32 = 1;

    /** Native play states (the first three match AudioTrack's). */
    static final int STOPPED = 1;
    static final int PAUSED = 2;
    static final int PLAYING = 3;
    static final int STOPPING = 4;

    /** {@code nPoolCommand} operations. */
    static final int POOL_STOP = 0;
    static final int POOL_PAUSE = 1;
    static final int POOL_RESUME = 2;
    static final int POOL_VOLUME = 3;
    static final int POOL_RATE = 4;
    static final int POOL_LOOP = 5;
    static final int POOL_PRIORITY = 6;
    static final int POOL_AUTO_PAUSE = 7;
    static final int POOL_AUTO_RESUME = 8;

    /** The rate the SoundPool mixer and getNativeOutputSampleRate report. */
    static final int OUTPUT_RATE = 48000;

    /** A track of audio session {@code session}, whose effects it then runs. */
    static native long nCreateTrack(int encoding, int channels, int rate, int streamType,
            boolean isStatic, int bufferBytes, int latencyFrames, int session);
    static native long nCreatePool(int maxStreams, int streamType);
    static native void nInterrupt(long stream);
    static native void nRelease(long stream);
    static native int nWriteBytes(long stream, byte[] data, int off, int len, boolean blocking);
    static native int nWriteShorts(long stream, short[] data, int off, int len, boolean blocking);
    static native int nWriteFloats(long stream, float[] data, int off, int len, boolean blocking);
    static native int nWriteDirect(long stream, java.nio.ByteBuffer data, int pos, int len,
            boolean blocking);
    static native void nPlay(long stream);
    static native void nPause(long stream);
    static native void nStop(long stream);
    static native void nFlush(long stream);
    static native int nState(long stream);
    static native long nPosition(long stream);
    static native boolean nTimestamp(long stream, long[] out);
    static native int nQueued(long stream);
    static native int nCapacity(long stream);
    static native void nSetVolume(long stream, float left, float right);
    static native int nUnderruns(long stream);
    static native boolean nSetLoop(long stream, int start, int end, int count);
    static native boolean nSetHead(long stream, int frame);
    static native void nSetStreamGain(int streamType, float gain);

    /**
     * Opens a source now (path, else fd window, else {@code in}: a MediaDataSource, read with
     * random access, or an InputStream); length -1 = to the end.
     */
    static native long nMedia(String path, java.io.FileDescriptor fd, long offset, long length,
            Object in) throws java.io.IOException;
    static native void nMediaFree(long media);
    /** Decodes a whole source, consuming the media handle. */
    static native long nDecodeSample(long media) throws java.io.IOException;
    static native void nFreeSample(long sample);
    static native int nPoolPlay(long pool, long sample, float left, float right, int priority,
            int loop, float rate);
    static native void nPoolCommand(long pool, int op, int streamId, float a, float b);

    /** Opens a decoder, consuming the media handle. */
    static native long nOpen(long media) throws java.io.IOException;
    static native void nInfo(long decoder, long[] out);
    static native String nTitle(long decoder);
    static native int nPump(long decoder, long stream, int frames) throws java.io.IOException;
    static native void nSeek(long decoder, long ms) throws java.io.IOException;
    static native void nClose(long decoder);

    /** Frees a stream once its owner is unreachable (Cleaner action). */
    static final class StreamRef implements Runnable {
        volatile long handle;

        StreamRef(long handle) {
            this.handle = handle;
        }

        @Override
        public void run() {
            long h = handle;
            handle = 0;
            if (h != 0) {
                nInterrupt(h);
                nRelease(h);
            }
        }
    }

    static final java.lang.ref.Cleaner CLEANER = android.system.SystemCleaner.cleaner();

    private static final java.util.concurrent.atomic.AtomicInteger SESSION_IDS =
            new java.util.concurrent.atomic.AtomicInteger(1);

    /** A process-unique audio session id (AudioManager.generateAudioSessionId). */
    static int newSessionId() {
        return SESSION_IDS.getAndIncrement();
    }
}
