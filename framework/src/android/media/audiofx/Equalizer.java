package android.media.audiofx;

/** Unavailable: no effect engine (see {@link AudioEffect}); construction fails as in AOSP. */
public class Equalizer extends android.media.audiofx.AudioEffect {
    public static final int PARAM_BAND_FREQ_RANGE = 4;
    public static final int PARAM_BAND_LEVEL = 2;
    public static final int PARAM_CENTER_FREQ = 3;
    public static final int PARAM_CURRENT_PRESET = 6;
    public static final int PARAM_GET_BAND = 5;
    public static final int PARAM_GET_NUM_OF_PRESETS = 7;
    public static final int PARAM_GET_PRESET_NAME = 8;
    public static final int PARAM_LEVEL_RANGE = 1;
    public static final int PARAM_NUM_BANDS = 0;
    public static final int PARAM_STRING_SIZE_MAX = 32;
    public Equalizer(int p0, int p1) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.RuntimeException, java.lang.UnsupportedOperationException {
        super(EFFECT_TYPE_EQUALIZER);
    }
    public short getBand(int p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public int[] getBandFreqRange(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public short getBandLevel(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public short[] getBandLevelRange() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public int getCenterFreq(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public short getCurrentPreset() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public short getNumberOfBands() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public short getNumberOfPresets() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public String getPresetName(short p0) {
        throw uninitialized();
    }
    public android.media.audiofx.Equalizer.Settings getProperties() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setBandLevel(short p0, short p1) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setParameterListener(android.media.audiofx.Equalizer.OnParameterChangeListener p0) {
        throw uninitialized();
    }
    public void setProperties(android.media.audiofx.Equalizer.Settings p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void usePreset(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public static interface OnParameterChangeListener {
        public void onParameterChange(android.media.audiofx.Equalizer p0, int p1, int p2, int p3, int p4);
    }
    public static class Settings {
        public short[] bandLevels;
        public short curPreset;
        public short numBands;
        public Settings() {
            throw new droiduin.NotImplemented("android.media.audiofx.Equalizer.Settings#<init>()");
        }
        public Settings(String p0) {
            throw new droiduin.NotImplemented("android.media.audiofx.Equalizer.Settings#<init>(java.lang.String)");
        }
    }
}
