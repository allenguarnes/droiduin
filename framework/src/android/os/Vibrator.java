package android.os;

/**
 * A device vibrator. The host has none: the default one ({@link #NONE}, AOSP's
 * {@code NullVibrator}) reports no vibrator, supports no effects and accepts and drops every
 * request. Subclasses implement only the abstract members; the requests here do nothing.
 */
public abstract class Vibrator {
    public static final int VIBRATION_EFFECT_SUPPORT_NO = 2;
    public static final int VIBRATION_EFFECT_SUPPORT_UNKNOWN = 0;
    public static final int VIBRATION_EFFECT_SUPPORT_YES = 1;
    /** The vibrator of a device without one. */
    static final Vibrator NONE = new Vibrator() {
        @Override
        public void cancel() {
        }

        @Override
        public boolean hasAmplitudeControl() {
            return false;
        }

        @Override
        public boolean hasVibrator() {
            return false;
        }
    };

    Vibrator() {
    }
    public final int areAllEffectsSupported(int... p0) {
        return VIBRATION_EFFECT_SUPPORT_NO;
    }
    public final boolean areAllPrimitivesSupported(int... p0) {
        return false;
    }
    public int[] areEffectsSupported(int... p0) {
        int[] out = new int[p0.length];
        java.util.Arrays.fill(out, VIBRATION_EFFECT_SUPPORT_NO);
        return out;
    }
    public boolean areEnvelopeEffectsSupported() {
        return false;
    }
    public boolean[] arePrimitivesSupported(int... p0) {
        return new boolean[p0.length];
    }
    public abstract void cancel();
    public android.os.vibrator.VibratorEnvelopeEffectInfo getEnvelopeEffectInfo() {
        throw new droiduin.NotImplemented("android.os.Vibrator#getEnvelopeEffectInfo()");
    }
    public android.os.vibrator.VibratorFrequencyProfile getFrequencyProfile() {
        return null;
    }
    public int getId() {
        return -1;
    }
    public int[] getPrimitiveDurations(int... p0) {
        return new int[p0.length];
    }
    public float getQFactor() {
        return Float.NaN;
    }
    public float getResonantFrequency() {
        return Float.NaN;
    }
    public abstract boolean hasAmplitudeControl();
    public abstract boolean hasVibrator();
    @Deprecated public void vibrate(long p0) {
    }
    @Deprecated public void vibrate(long p0, android.media.AudioAttributes p1) {
    }
    @Deprecated public void vibrate(long[] p0, int p1) {
    }
    @Deprecated public void vibrate(long[] p0, int p1, android.media.AudioAttributes p2) {
    }
    public void vibrate(android.os.VibrationEffect p0) {
    }
    @Deprecated public void vibrate(android.os.VibrationEffect p0, android.media.AudioAttributes p1) {
    }
    public void vibrate(android.os.VibrationEffect p0, android.os.VibrationAttributes p1) {
    }
}
