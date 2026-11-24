package android.media.audiofx;

/** Platform echo canceler: unavailable (see {@link AudioEffect}). */
public class AcousticEchoCanceler extends android.media.audiofx.AudioEffect {
    AcousticEchoCanceler() {
    }
    public static android.media.audiofx.AcousticEchoCanceler create(int p0) {
        // No platform echo canceler: AOSP returns null when the effect is unavailable.
        return null;
    }
    public static boolean isAvailable() {
        return false;
    }
}
