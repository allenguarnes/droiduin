package android.media.audiofx;

/** Platform noise suppressor: unavailable (see {@link AudioEffect}). */
public class NoiseSuppressor extends android.media.audiofx.AudioEffect {
    NoiseSuppressor() {
    }
    public static android.media.audiofx.NoiseSuppressor create(int p0) {
        // No platform noise suppressor: AOSP returns null when the effect is unavailable.
        return null;
    }
    public static boolean isAvailable() {
        return false;
    }
}
