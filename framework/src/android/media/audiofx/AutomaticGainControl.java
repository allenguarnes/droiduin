package android.media.audiofx;

/** Platform gain control: unavailable (see {@link AudioEffect}). */
public class AutomaticGainControl extends android.media.audiofx.AudioEffect {
    AutomaticGainControl() {
    }
    public static android.media.audiofx.AutomaticGainControl create(int p0) {
        // No platform gain control: AOSP returns null when the effect is unavailable.
        return null;
    }
    public static boolean isAvailable() {
        return false;
    }
}
