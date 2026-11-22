package droiduin.res;

import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.util.DisplayMetrics;

import droiduin.settings.SystemSettings;

import java.io.IOException;

/** Builds an app's {@link Resources}: framework-res (package 0x01) plus the app APK (0x7f). */
public final class AppResources {
    private AppResources() {}

    /**
     * Loads {@code frameworkResPath} and {@code apkPath} and configures them
     * for a display with {@code metrics} (density, size) and the user's settings.
     */
    public static Resources load(String apkPath, String frameworkResPath, DisplayMetrics metrics)
            throws IOException {
        return load(apkPath, frameworkResPath, metrics, configuration(metrics));
    }

    /** Loads the two APKs configured for {@code config}. */
    public static Resources load(String apkPath, String frameworkResPath, DisplayMetrics metrics,
            Configuration config) throws IOException {
        AssetManager assets = AssetManager.openApks(frameworkResPath, apkPath);
        return new Resources(assets, metrics, config);
    }

    /** framework-res alone ({@code Resources.getSystem()}), configured for {@code metrics}. */
    public static Resources loadSystem(String frameworkResPath, DisplayMetrics metrics)
            throws IOException {
        return new Resources(AssetManager.openApks(frameworkResPath), metrics,
                configuration(metrics));
    }

    /**
     * The device configuration of a desktop window with {@code metrics} and the user's
     * settings (night mode, font scale, locales).
     */
    public static Configuration configuration(DisplayMetrics metrics) {
        Configuration c = new Configuration();
        c.densityDpi = metrics.densityDpi;
        float density = metrics.densityDpi / (float) DisplayMetrics.DENSITY_DEFAULT;
        c.screenWidthDp = (int) (metrics.widthPixels / density + 0.5f);
        c.screenHeightDp = (int) (metrics.heightPixels / density + 0.5f);
        c.smallestScreenWidthDp = Math.min(c.screenWidthDp, c.screenHeightDp);
        c.orientation = metrics.widthPixels > metrics.heightPixels
                ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT;
        c.touchscreen = Configuration.TOUCHSCREEN_FINGER;
        c.keyboard = Configuration.KEYBOARD_QWERTY;
        c.keyboardHidden = Configuration.KEYBOARDHIDDEN_NO;
        c.hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_NO;
        c.navigation = Configuration.NAVIGATION_NONAV;
        c.navigationHidden = Configuration.NAVIGATIONHIDDEN_YES;
        c.uiMode = Configuration.UI_MODE_TYPE_NORMAL | SystemSettings.uiModeNight();
        c.fontScale = SystemSettings.fontScale();
        c.screenLayout = screenSize(c.screenWidthDp, c.screenHeightDp)
                | Configuration.SCREENLAYOUT_ROUND_NO;
        c.setLocales(SystemSettings.locales());
        return c;
    }

    /** SCREENLAYOUT size and long bits, as AOSP Configuration.reduceScreenLayout. */
    private static int screenSize(int widthDp, int heightDp) {
        int longSide = Math.max(widthDp, heightDp);
        int shortSide = Math.min(widthDp, heightDp);
        int size;
        if (longSide < 470) {
            size = Configuration.SCREENLAYOUT_SIZE_SMALL;
        } else if (longSide >= 960 && shortSide >= 720) {
            size = Configuration.SCREENLAYOUT_SIZE_XLARGE;
        } else if (longSide >= 640 && shortSide >= 480) {
            size = Configuration.SCREENLAYOUT_SIZE_LARGE;
        } else {
            size = Configuration.SCREENLAYOUT_SIZE_NORMAL;
        }
        boolean isLong = ((longSide * 3) / 5) >= (shortSide - 1);
        return size | (isLong ? Configuration.SCREENLAYOUT_LONG_YES
                : Configuration.SCREENLAYOUT_LONG_NO);
    }
}
