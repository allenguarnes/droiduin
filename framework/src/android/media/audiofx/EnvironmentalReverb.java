package android.media.audiofx;

/** Unavailable: no effect engine (see {@link AudioEffect}); construction fails as in AOSP. */
public class EnvironmentalReverb extends android.media.audiofx.AudioEffect {
    public static final int PARAM_DECAY_HF_RATIO = 3;
    public static final int PARAM_DECAY_TIME = 2;
    public static final int PARAM_DENSITY = 9;
    public static final int PARAM_DIFFUSION = 8;
    public static final int PARAM_REFLECTIONS_DELAY = 5;
    public static final int PARAM_REFLECTIONS_LEVEL = 4;
    public static final int PARAM_REVERB_DELAY = 7;
    public static final int PARAM_REVERB_LEVEL = 6;
    public static final int PARAM_ROOM_HF_LEVEL = 1;
    public static final int PARAM_ROOM_LEVEL = 0;
    public EnvironmentalReverb(int p0, int p1) throws java.lang.IllegalArgumentException, java.lang.RuntimeException, java.lang.UnsupportedOperationException {
        super(EFFECT_TYPE_ENV_REVERB);
    }
    public short getDecayHFRatio() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public int getDecayTime() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public short getDensity() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public short getDiffusion() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public android.media.audiofx.EnvironmentalReverb.Settings getProperties() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public int getReflectionsDelay() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public short getReflectionsLevel() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public int getReverbDelay() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public short getReverbLevel() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public short getRoomHFLevel() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public short getRoomLevel() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setDecayHFRatio(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setDecayTime(int p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setDensity(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setDiffusion(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setParameterListener(android.media.audiofx.EnvironmentalReverb.OnParameterChangeListener p0) {
        throw uninitialized();
    }
    public void setProperties(android.media.audiofx.EnvironmentalReverb.Settings p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setReflectionsDelay(int p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setReflectionsLevel(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setReverbDelay(int p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setReverbLevel(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setRoomHFLevel(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public void setRoomLevel(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    public static interface OnParameterChangeListener {
        public void onParameterChange(android.media.audiofx.EnvironmentalReverb p0, int p1, int p2, int p3);
    }
    public static class Settings {
        public short decayHFRatio;
        public int decayTime;
        public short density;
        public short diffusion;
        public int reflectionsDelay;
        public short reflectionsLevel;
        public int reverbDelay;
        public short reverbLevel;
        public short roomHFLevel;
        public short roomLevel;
        public Settings() {
            throw new droiduin.NotImplemented("android.media.audiofx.EnvironmentalReverb.Settings#<init>()");
        }
        public Settings(String p0) {
            throw new droiduin.NotImplemented("android.media.audiofx.EnvironmentalReverb.Settings#<init>(java.lang.String)");
        }
    }
}
