package android.media.audiofx;

/** Unavailable: no effect engine (see {@link AudioEffect}); construction fails as in AOSP. */
public class BassBoost extends android.media.audiofx.AudioEffect {
    public static final int PARAM_STRENGTH = 1;
    public static final int PARAM_STRENGTH_SUPPORTED = 0;
    public BassBoost(int p0, int p1) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.RuntimeException, java.lang.UnsupportedOperationException {
        super(EFFECT_TYPE_BASS_BOOST);
    }
    public android.media.audiofx.BassBoost.Settings getProperties() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public short getRoundedStrength() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public boolean getStrengthSupported() {
        throw uninitialized();
    }
    public void setParameterListener(android.media.audiofx.BassBoost.OnParameterChangeListener p0) {
        throw uninitialized();
    }
    public void setProperties(android.media.audiofx.BassBoost.Settings p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setStrength(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public static interface OnParameterChangeListener {
        public void onParameterChange(android.media.audiofx.BassBoost p0, int p1, int p2, short p3);
    }
    public static class Settings {
        public short strength;
        public Settings() {
            throw new droiduin.NotImplemented("android.media.audiofx.BassBoost.Settings#<init>()");
        }
        public Settings(String p0) {
            throw new droiduin.NotImplemented("android.media.audiofx.BassBoost.Settings#<init>(java.lang.String)");
        }
    }
}
