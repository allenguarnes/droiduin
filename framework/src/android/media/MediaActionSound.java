package android.media;

/**
 * Camera action sounds. The system sound files AOSP plays (/product/media/audio/ui/*.ogg) are
 * not shipped, so loading fails and nothing plays, as AOSP does when a file is missing.
 */
public class MediaActionSound {
    public static final int FOCUS_COMPLETE = 1;
    public static final int SHUTTER_CLICK = 0;
    public static final int START_VIDEO_RECORDING = 2;
    public static final int STOP_VIDEO_RECORDING = 3;

    public MediaActionSound() {
    }

    private static void check(int soundName) {
        if (soundName < SHUTTER_CLICK || soundName > STOP_VIDEO_RECORDING) {
            throw new RuntimeException("Unknown sound requested: " + soundName);
        }
    }
    public void load(int p0) {
        check(p0);
    }
    public static boolean mustPlayShutterSound() {
        return false;
    }
    public void play(int p0) {
        check(p0);
    }
    public void release() {
    }
}
