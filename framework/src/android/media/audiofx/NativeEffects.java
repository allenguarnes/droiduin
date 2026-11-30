package android.media.audiofx;

/**
 * Natives behind the audio effects (Rust {@code natives/audio_fx.rs} over {@code audio::fx}):
 * per-session settings that the output streams of that session (0 = every stream) apply as
 * they render, and the Visualizer capture.
 *
 * <p>A handle refers to one session's settings; its owner frees it once with {@link #nFree}.
 */
final class NativeEffects {
    static {
        droiduin.Native.bind(NativeEffects.class);
    }

    private NativeEffects() {
    }

    /** Effect kinds, in processing order (Rust {@code fx::EQUALIZER} and on). */
    static final int EQUALIZER = 0;
    static final int BASS_BOOST = 1;
    static final int VIRTUALIZER = 2;
    static final int LOUDNESS = 3;
    static final int REVERB = 4;
    static final int VISUALIZER = 5;

    static native long nSession(int session);
    static native void nFree(long handle);
    /** Replaces a kind's parameters (at most 10, in the effect's own units). */
    static native void nConfigure(long handle, int kind, int[] params);
    static native void nSetEnabled(long handle, int kind, boolean enabled);
    /** The latest capture, {@code out.length} unsigned 8-bit samples. */
    static native void nWaveform(long handle, byte[] out, boolean normalized);
    /** The FFT of the latest capture of {@code out.length} samples, as Visualizer.getFft. */
    static native void nFft(long handle, byte[] out, boolean normalized);
    /** Peak and RMS of the latest capture in millibels. */
    static native void nPeakRms(long handle, int[] out);
    /** The captured stream's rate in Hz, 0 before anything played. */
    static native int nSamplingRate(long handle);
}
