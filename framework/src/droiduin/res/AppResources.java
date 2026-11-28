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

    /**
     * framework-res alone ({@code Resources.getSystem()}) with these metrics and the system's
     * configuration for them ({@link #configuration}: never what the app set on its own
     * Resources, such as a locale of its choosing).
     */
    public static Resources loadSystem(String frameworkResPath, DisplayMetrics metrics)
            throws IOException {
        return new Resources(AssetManager.openApks(frameworkResPath), metrics,
                configuration(metrics));
    }

    /**
     * The device configuration of a desktop window with {@code metrics} and the user's
     * settings (night mode, font scale, locales), as an Android phone of the window's size and
     * density reports it: screen dp as AOSP's TaskFragment rounds them, AOSP's screen layout
     * reduction, and a touchscreen phone's input (no keys, a soft keyboard, no navigation).
     * The PC's keyboard still delivers key events; it just isn't reported, as a phone's
     * framework doesn't report the keyboard it has none of (menus then show no shortcuts).
     */
    public static Configuration configuration(DisplayMetrics metrics) {
        Configuration c = new Configuration();
        setWindowFields(c, metrics);
        c.touchscreen = Configuration.TOUCHSCREEN_FINGER;
        // AOSP DisplayContent + PhoneWindowManager.adjustConfigurationLw for a device without
        // a hardware keyboard or navigation but with soft input.
        c.keyboard = Configuration.KEYBOARD_NOKEYS;
        c.keyboardHidden = Configuration.KEYBOARDHIDDEN_NO;
        c.hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_YES;
        c.navigation = Configuration.NAVIGATION_NONAV;
        c.navigationHidden = Configuration.NAVIGATIONHIDDEN_YES;
        c.uiMode = Configuration.UI_MODE_TYPE_NORMAL | SystemSettings.uiModeNight();
        c.fontScale = SystemSettings.fontScale();
        c.screenLayout = c.screenLayout | Configuration.SCREENLAYOUT_ROUND_NO;
        c.setLocales(SystemSettings.locales());
        return c;
    }

    /**
     * {@code base} with the window's fields for {@code metrics} (density, screen size,
     * orientation, the screen layout's size, long and compatibility bits). A window's size or
     * scale change is not a change of the system's configuration (as an Android window's
     * resize changes only its own), so what the app set itself, a locale through
     * {@code Resources.updateConfiguration} among it, stays.
     */
    public static Configuration windowConfiguration(Configuration base, DisplayMetrics metrics) {
        Configuration c = new Configuration(base);
        setWindowFields(c, metrics);
        return c;
    }

    /** Hidden in Android: {@code Configuration.SCREENLAYOUT_COMPAT_NEEDED}. */
    private static final int SCREENLAYOUT_COMPAT_NEEDED = 0x10000000;

    /**
     * Sets {@code c}'s density, screen dp, orientation and screen layout size bits for a window
     * of {@code metrics}, as AOSP TaskFragment.computeConfigResourceOverrides: dp are
     * {@code (int) (px / density + 0.5f)} with {@code density = densityDpi / 160}.
     */
    private static void setWindowFields(Configuration c, DisplayMetrics metrics) {
        c.densityDpi = metrics.densityDpi;
        final float density = metrics.densityDpi * DisplayMetrics.DENSITY_DEFAULT_SCALE;
        c.screenWidthDp = (int) (metrics.widthPixels / density + 0.5f);
        c.screenHeightDp = (int) (metrics.heightPixels / density + 0.5f);
        c.smallestScreenWidthDp = Math.min(c.screenWidthDp, c.screenHeightDp);
        c.orientation = c.screenWidthDp <= c.screenHeightDp
                ? Configuration.ORIENTATION_PORTRAIT : Configuration.ORIENTATION_LANDSCAPE;
        // WindowContainer.computeScreenLayout from the display's reset layout.
        final int sizeBits = Configuration.SCREENLAYOUT_SIZE_MASK
                | Configuration.SCREENLAYOUT_LONG_MASK | SCREENLAYOUT_COMPAT_NEEDED;
        final int reduced = Configuration.reduceScreenLayout(
                Configuration.resetScreenLayout(0) & sizeBits,
                Math.max(c.screenWidthDp, c.screenHeightDp),
                Math.min(c.screenWidthDp, c.screenHeightDp));
        final int base = c.screenLayout == Configuration.SCREENLAYOUT_UNDEFINED
                ? 0 : c.screenLayout & ~sizeBits;
        c.screenLayout = base | reduced;
    }
}
