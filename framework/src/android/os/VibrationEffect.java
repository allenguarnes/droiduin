package android.os;

/**
 * A vibration pattern. Nothing plays them (the host has no vibrator), so the factories check
 * their arguments as AOSP does and return an effect that keeps nothing. Compositions and
 * envelopes are not implemented.
 */
public abstract class VibrationEffect implements android.os.Parcelable {
    public static final android.os.Parcelable.Creator<android.os.VibrationEffect> CREATOR = null;
    public static final int DEFAULT_AMPLITUDE = -1;
    public static final int EFFECT_CLICK = 0;
    public static final int EFFECT_DOUBLE_CLICK = 1;
    public static final int EFFECT_HEAVY_CLICK = 5;
    public static final int EFFECT_TICK = 2;
    VibrationEffect() {
    }

    /** An effect that is never played. */
    private static final class Inert extends VibrationEffect {
        @Override
        public void writeToParcel(Parcel dest, int flags) {
        }
    }

    public static android.os.VibrationEffect createOneShot(long p0, int p1) {
        if (p0 <= 0 || (p1 != DEFAULT_AMPLITUDE && (p1 < 1 || p1 > 255))) {
            throw new IllegalArgumentException("Invalid one-shot: " + p0 + " ms, amplitude " + p1);
        }
        return new Inert();
    }
    public static android.os.VibrationEffect createPredefined(int p0) {
        return new Inert();
    }
    public static android.os.VibrationEffect createRepeatingEffect(android.os.VibrationEffect p0) {
        throw new droiduin.NotImplemented("android.os.VibrationEffect#createRepeatingEffect(android.os.VibrationEffect)");
    }
    public static android.os.VibrationEffect createRepeatingEffect(android.os.VibrationEffect p0, android.os.VibrationEffect p1) {
        throw new droiduin.NotImplemented("android.os.VibrationEffect#createRepeatingEffect(android.os.VibrationEffect,android.os.VibrationEffect)");
    }
    public static android.os.VibrationEffect createWaveform(long[] p0, int p1) {
        return createWaveform(p0, null, p1);
    }
    public static android.os.VibrationEffect createWaveform(long[] p0, int[] p1, int p2) {
        if (p0.length == 0 || (p1 != null && p1.length != p0.length) || p2 < -1 || p2 >= p0.length) {
            throw new IllegalArgumentException("Invalid waveform: " + p0.length + " timings, repeat "
                    + p2);
        }
        return new Inert();
    }
    public int describeContents() {
        return 0;
    }
    public static android.os.VibrationEffect.Composition startComposition() {
        throw new droiduin.NotImplemented("android.os.VibrationEffect#startComposition()");
    }
    public static final class BasicEnvelopeBuilder {
        public BasicEnvelopeBuilder() {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.BasicEnvelopeBuilder#<init>()");
        }
        public android.os.VibrationEffect.BasicEnvelopeBuilder addControlPoint(float p0, float p1, long p2) {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.BasicEnvelopeBuilder#addControlPoint(float,float,long)");
        }
        public android.os.VibrationEffect build() {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.BasicEnvelopeBuilder#build()");
        }
        public android.os.VibrationEffect.BasicEnvelopeBuilder setInitialSharpness(float p0) {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.BasicEnvelopeBuilder#setInitialSharpness(float)");
        }
    }
    public static final class Composition {
        public static final int DELAY_TYPE_PAUSE = 0;
        public static final int DELAY_TYPE_RELATIVE_START_OFFSET = 1;
        public static final int PRIMITIVE_CLICK = 1;
        public static final int PRIMITIVE_LOW_TICK = 8;
        public static final int PRIMITIVE_QUICK_FALL = 6;
        public static final int PRIMITIVE_QUICK_RISE = 4;
        public static final int PRIMITIVE_SLOW_RISE = 5;
        public static final int PRIMITIVE_SPIN = 3;
        public static final int PRIMITIVE_THUD = 2;
        public static final int PRIMITIVE_TICK = 7;
        Composition() {
        }
        public android.os.VibrationEffect.Composition addPrimitive(int p0) {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.Composition#addPrimitive(int)");
        }
        public android.os.VibrationEffect.Composition addPrimitive(int p0, float p1) {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.Composition#addPrimitive(int,float)");
        }
        public android.os.VibrationEffect.Composition addPrimitive(int p0, float p1, int p2) {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.Composition#addPrimitive(int,float,int)");
        }
        public android.os.VibrationEffect.Composition addPrimitive(int p0, float p1, int p2, int p3) {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.Composition#addPrimitive(int,float,int,int)");
        }
        public android.os.VibrationEffect compose() {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.Composition#compose()");
        }
    }
    public static final class WaveformEnvelopeBuilder {
        public WaveformEnvelopeBuilder() {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.WaveformEnvelopeBuilder#<init>()");
        }
        public android.os.VibrationEffect.WaveformEnvelopeBuilder addControlPoint(float p0, float p1, long p2) {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.WaveformEnvelopeBuilder#addControlPoint(float,float,long)");
        }
        public android.os.VibrationEffect build() {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.WaveformEnvelopeBuilder#build()");
        }
        public android.os.VibrationEffect.WaveformEnvelopeBuilder setInitialFrequencyHz(float p0) {
            throw new droiduin.NotImplemented("android.os.VibrationEffect.WaveformEnvelopeBuilder#setInitialFrequencyHz(float)");
        }
    }
}
