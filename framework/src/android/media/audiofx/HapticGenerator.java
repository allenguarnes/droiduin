package android.media.audiofx;

/** Unavailable: no effect engine (see {@link AudioEffect}); construction fails as in AOSP. */
public class HapticGenerator extends android.media.audiofx.AudioEffect implements java.lang.AutoCloseable {
    private HapticGenerator(int session) {
        super(EFFECT_TYPE_HAPTIC_GENERATOR);
    }
    HapticGenerator() {
    }
    public void close() {
        release();
    }
    public static android.media.audiofx.HapticGenerator create(int p0) {
        return new HapticGenerator(p0);
    }
    public static boolean isAvailable() {
        return false;
    }
    public int setEnabled(boolean p0) {
        throw uninitialized();
    }
}
