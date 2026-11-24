package android.media.audiofx;

/** Unavailable: no effect engine (see {@link AudioEffect}); construction fails as in AOSP. */
public class PresetReverb extends android.media.audiofx.AudioEffect {
    public static final int PARAM_PRESET = 0;
    public static final short PRESET_LARGEHALL = 5;
    public static final short PRESET_LARGEROOM = 3;
    public static final short PRESET_MEDIUMHALL = 4;
    public static final short PRESET_MEDIUMROOM = 2;
    public static final short PRESET_NONE = 0;
    public static final short PRESET_PLATE = 6;
    public static final short PRESET_SMALLROOM = 1;
    public PresetReverb(int p0, int p1) throws java.lang.IllegalArgumentException, java.lang.RuntimeException, java.lang.UnsupportedOperationException {
        super(EFFECT_TYPE_PRESET_REVERB);
    }
    public short getPreset() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public android.media.audiofx.PresetReverb.Settings getProperties() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setParameterListener(android.media.audiofx.PresetReverb.OnParameterChangeListener p0) {
        throw uninitialized();
    }
    public void setPreset(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setProperties(android.media.audiofx.PresetReverb.Settings p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public static interface OnParameterChangeListener {
        public void onParameterChange(android.media.audiofx.PresetReverb p0, int p1, int p2, short p3);
    }
    public static class Settings {
        public short preset;
        public Settings() {
            throw new droiduin.NotImplemented("android.media.audiofx.PresetReverb.Settings#<init>()");
        }
        public Settings(String p0) {
            throw new droiduin.NotImplemented("android.media.audiofx.PresetReverb.Settings#<init>(java.lang.String)");
        }
    }
}
