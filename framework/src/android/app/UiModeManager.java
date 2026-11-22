package android.app;

import android.content.res.Configuration;
import droiduin.settings.SystemSettings;

/**
 * The {@code uimode} service. A desktop is never a car, desk dock, TV or watch, so the mode
 * type is always {@link Configuration#UI_MODE_TYPE_NORMAL}. Night mode follows droiduin's
 * dark-mode setting (the store, synced from the desktop); apps cannot change it, as on Android
 * without {@code MODIFY_DAY_NIGHT_MODE}. {@link #setApplicationNightMode} is stored for the
 * process; contrast is the standard 0.
 */
public class UiModeManager {
    public static String ACTION_ENTER_CAR_MODE = "android.app.action.ENTER_CAR_MODE";
    public static String ACTION_ENTER_DESK_MODE = "android.app.action.ENTER_DESK_MODE";
    public static String ACTION_EXIT_CAR_MODE = "android.app.action.EXIT_CAR_MODE";
    public static String ACTION_EXIT_DESK_MODE = "android.app.action.EXIT_DESK_MODE";
    public static final int DISABLE_CAR_MODE_GO_HOME = 1;
    public static final int ENABLE_CAR_MODE_ALLOW_SLEEP = 2;
    public static final int ENABLE_CAR_MODE_GO_CAR_HOME = 1;
    public static final int MODE_NIGHT_AUTO = 0;
    public static final int MODE_NIGHT_CUSTOM = 3;
    public static final int MODE_NIGHT_NO = 1;
    public static final int MODE_NIGHT_YES = 2;

    private static final UiModeManager INSTANCE = new UiModeManager();

    /** The app's own night mode ({@link #setApplicationNightMode}); AUTO follows the system. */
    private volatile int mApplicationNightMode = MODE_NIGHT_AUTO;

    UiModeManager() {
    }

    /** The process-wide instance behind {@code Context.UI_MODE_SERVICE}. */
    @droiduin.Internal
    public static UiModeManager get() {
        return INSTANCE;
    }

    /** No-op: contrast never changes. */
    public void addContrastChangeListener(java.util.concurrent.Executor p0, android.app.UiModeManager.ContrastChangeListener p1) {
        java.util.Objects.requireNonNull(p0, "executor cannot be null");
        java.util.Objects.requireNonNull(p1, "listener cannot be null");
    }

    public void disableCarMode(int p0) {
        throw new droiduin.NotImplemented("android.app.UiModeManager#disableCarMode(int)");
    }

    public void enableCarMode(int p0) {
        throw new droiduin.NotImplemented("android.app.UiModeManager#enableCarMode(int)");
    }

    public float getContrast() {
        return 0f;
    }

    public int getCurrentModeType() {
        return Configuration.UI_MODE_TYPE_NORMAL;
    }

    public java.time.LocalTime getCustomNightModeEnd() {
        throw new droiduin.NotImplemented("android.app.UiModeManager#getCustomNightModeEnd()");
    }

    public java.time.LocalTime getCustomNightModeStart() {
        throw new droiduin.NotImplemented("android.app.UiModeManager#getCustomNightModeStart()");
    }

    /** {@link #MODE_NIGHT_YES} or {@link #MODE_NIGHT_NO}, from droiduin's dark-mode setting. */
    public int getNightMode() {
        return SystemSettings.uiModeNight() == Configuration.UI_MODE_NIGHT_YES
                ? MODE_NIGHT_YES : MODE_NIGHT_NO;
    }

    public void removeContrastChangeListener(android.app.UiModeManager.ContrastChangeListener p0) {
        java.util.Objects.requireNonNull(p0, "listener cannot be null");
    }

    /** Stored for the process; the configuration keeps following the system setting. */
    public void setApplicationNightMode(int p0) {
        mApplicationNightMode = p0;
    }

    public void setCustomNightModeEnd(java.time.LocalTime p0) {
        throw new droiduin.NotImplemented("android.app.UiModeManager#setCustomNightModeEnd(java.time.LocalTime)");
    }

    public void setCustomNightModeStart(java.time.LocalTime p0) {
        throw new droiduin.NotImplemented("android.app.UiModeManager#setCustomNightModeStart(java.time.LocalTime)");
    }

    /**
     * Ignored, as Android ignores it from apps without {@code MODIFY_DAY_NIGHT_MODE} outside
     * car mode: night mode is the desktop's.
     */
    public void setNightMode(int p0) {
        android.util.Log.w("UiModeManager", "setNightMode(" + p0 + ") ignored: night mode follows"
                + " the desktop's dark-mode setting");
    }

    public static interface ContrastChangeListener {
        public void onContrastChanged(float p0);
    }
}
