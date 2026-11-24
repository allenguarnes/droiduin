package android.media.audiofx;

/** Unavailable: no effect engine (see {@link AudioEffect}); construction fails as in AOSP. */
@Deprecated public class Virtualizer extends android.media.audiofx.AudioEffect {
    @Deprecated public static final int PARAM_STRENGTH = 1;
    @Deprecated public static final int PARAM_STRENGTH_SUPPORTED = 0;
    @Deprecated public static final int VIRTUALIZATION_MODE_AUTO = 1;
    @Deprecated public static final int VIRTUALIZATION_MODE_BINAURAL = 2;
    @Deprecated public static final int VIRTUALIZATION_MODE_OFF = 0;
    @Deprecated public static final int VIRTUALIZATION_MODE_TRANSAURAL = 3;
    @Deprecated public Virtualizer(int p0, int p1) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.RuntimeException, java.lang.UnsupportedOperationException {
        super(EFFECT_TYPE_VIRTUALIZER);
    }
    @Deprecated public boolean canVirtualize(int p0, int p1) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    @Deprecated public boolean forceVirtualizationMode(int p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    @Deprecated public android.media.audiofx.Virtualizer.Settings getProperties() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    @Deprecated public short getRoundedStrength() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    @Deprecated public boolean getSpeakerAngles(int p0, int p1, int[] p2) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    @Deprecated public boolean getStrengthSupported() {
        throw uninitialized();
    }
    @Deprecated public int getVirtualizationMode() throws java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    @Deprecated public void setParameterListener(android.media.audiofx.Virtualizer.OnParameterChangeListener p0) {
        throw uninitialized();
    }
    @Deprecated public void setProperties(android.media.audiofx.Virtualizer.Settings p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    @Deprecated public void setStrength(short p0) throws java.lang.IllegalArgumentException, java.lang.IllegalStateException, java.lang.UnsupportedOperationException {
        throw uninitialized();
    }
    @Deprecated public static interface OnParameterChangeListener {
        @Deprecated public void onParameterChange(android.media.audiofx.Virtualizer p0, int p1, int p2, short p3);
    }
    @Deprecated public static class Settings {
        @Deprecated public short strength;
        @Deprecated public Settings() {
            throw new droiduin.NotImplemented("android.media.audiofx.Virtualizer.Settings#<init>()");
        }
        @Deprecated public Settings(String p0) {
            throw new droiduin.NotImplemented("android.media.audiofx.Virtualizer.Settings#<init>(java.lang.String)");
        }
    }
}
