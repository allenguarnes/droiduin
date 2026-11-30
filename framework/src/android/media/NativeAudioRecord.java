package android.media;

/**
 * Natives behind AudioRecord (Rust {@code natives/audio_record.rs}).
 *
 * <p>A handle owns a native capture: the real default source through PipeWire, or silence
 * paced at the capture's rate. Callers serialize reads and {@link #nStart} per handle, wake a
 * blocked reader with {@link #nInterrupt} and wait it out before {@link #nRelease}.
 */
final class NativeAudioRecord {
    static {
        droiduin.Native.bind(NativeAudioRecord.class);
    }

    private NativeAudioRecord() {
    }

    /** {@code nCreate} encodings. */
    static final int S16 = 0;
    static final int F32 = 1;

    /**
     * A capture from audio {@code source} (MediaRecorder.AudioSource); {@code real} asks for the
     * real microphone (it records silence anyway when PipeWire is unreachable or audio is the
     * null sink).
     */
    static native long nCreate(int encoding, int channels, int rate, int bufferBytes,
            int latencyFrames, boolean real, int source);
    /** Whether the capture records the real microphone. */
    static native boolean nLive(long capture);
    static native void nStart(long capture);
    static native void nStop(long capture);
    static native void nInterrupt(long capture);
    static native void nRelease(long capture);
    static native int nReadBytes(long capture, byte[] data, int off, int len, boolean blocking);
    static native int nReadShorts(long capture, short[] data, int off, int len, boolean blocking);
    static native int nReadFloats(long capture, float[] data, int off, int len, boolean blocking);
    /** Reads into a direct buffer from its start; -2 when it is not direct. */
    static native int nReadDirect(long capture, java.nio.ByteBuffer data, int len,
            boolean blocking);
    /** {frames captured, CLOCK_MONOTONIC nanos}; false when not recording. */
    static native boolean nTimestamp(long capture, long[] out);
    /** AudioManager.setMicrophoneMute: live captures record silence while muted. */
    static native void nSetMute(boolean muted);

    /** {@link #access} answers. */
    static final int DENIED = 0;
    static final int PRIVATE = 1;
    static final int ALLOWED = 2;

    /**
     * What the app may record, for native recorders (OpenSL ES, called from Rust): the same
     * answer AudioRecord acts on.
     */
    static int access() {
        String answer = AudioRecord.recordAnswer(null);
        return answer == null ? DENIED
                : droiduin.app.Permissions.ALLOW.equals(answer) ? ALLOWED : PRIVATE;
    }

    /** A native recorder started recording the real microphone (called from Rust). */
    static void accessed() {
        droiduin.app.Permissions.recordAccess(droiduin.app.Permissions.MICROPHONE);
    }

    /** Frees a capture once its owner is unreachable (Cleaner action). */
    static final class Ref implements Runnable {
        volatile long handle;

        Ref(long handle) {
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
}
