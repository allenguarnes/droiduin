package droiduin.res;

import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.util.DisplayMetrics;

import droiduin.settings.SystemSettings;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;

/**
 * Builds an app's {@link Resources}: framework-res (package 0x01) plus the app APK (0x7f) and
 * its installed splits, whose tables join the app package as AOSP's ApkAssets do (config
 * splits add densities and languages, feature splits their own resources).
 */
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

    /** Loads framework-res, the APK and its splits, configured for {@code config}. */
    public static Resources load(String apkPath, String frameworkResPath, DisplayMetrics metrics,
            Configuration config) throws IOException {
        File[] splits = splitApks(apkPath);
        String[] paths = new String[2 + splits.length];
        paths[0] = frameworkResPath;
        paths[1] = apkPath;
        for (int i = 0; i < splits.length; i++) {
            paths[2 + i] = splits[i].getPath();
        }
        return new Resources(AssetManager.openApks(paths), metrics, config);
    }

    /**
     * The splits installed beside {@code apkPath} when it is an installed app's
     * {@code base.apk}: its directory's {@code split_<name>.apk}, sorted by name; none for
     * another APK file.
     */
    public static File[] splitApks(String apkPath) {
        File apk = new File(apkPath);
        File[] splits = apk.getName().equals("base.apk") && apk.getParentFile() != null
                ? apk.getParentFile().listFiles((dir, name) ->
                        name.startsWith(SPLIT_PREFIX) && name.endsWith(".apk"))
                : null;
        if (splits == null) {
            return new File[0];
        }
        Arrays.sort(splits);
        return splits;
    }

    /** The split name of installed split APK {@code apk} ({@code split_<name>.apk}). */
    public static String splitName(File apk) {
        String name = apk.getName();
        return name.substring(SPLIT_PREFIX.length(), name.length() - ".apk".length());
    }

    private static final String SPLIT_PREFIX = "split_";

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

    /**
     * {@code base} with the window's fields for {@code metrics} (density, screen size,
     * orientation, the screen layout's size and long bits). A window's size or scale change
     * is not a change of the system's configuration (as an Android window's resize changes
     * only its own), so what the app set itself, a locale through
     * {@code Resources.updateConfiguration} among it, stays.
     */
    public static Configuration windowConfiguration(Configuration base, DisplayMetrics metrics) {
        Configuration window = configuration(metrics);
        Configuration c = new Configuration(base);
        c.densityDpi = window.densityDpi;
        c.screenWidthDp = window.screenWidthDp;
        c.screenHeightDp = window.screenHeightDp;
        c.smallestScreenWidthDp = window.smallestScreenWidthDp;
        c.orientation = window.orientation;
        int sizeBits = Configuration.SCREENLAYOUT_SIZE_MASK | Configuration.SCREENLAYOUT_LONG_MASK;
        c.screenLayout = base.screenLayout == Configuration.SCREENLAYOUT_UNDEFINED
                ? window.screenLayout
                : base.screenLayout & ~sizeBits | window.screenLayout & sizeBits;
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
