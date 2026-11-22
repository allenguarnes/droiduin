package droiduin.settings;

import android.content.ContentResolver;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Handler;
import android.os.LocaleList;
import android.os.Looper;

import java.util.Locale;

/**
 * Droiduin's global settings as the framework sees them: the prefix's settings store resolved
 * against the host desktop, by the launcher's natives ({@code crates/settings}).
 *
 * <p>Read once at startup ({@link #init}), and again on the main thread after each change,
 * which the natives' watcher thread reports through {@link #onChanged}. A change then reaches:
 * the Resources configuration (through the {@link Listener}: night mode, font scale, locales,
 * and the Material You palette, which the natives already swapped in), the
 * {@code ValueAnimator} duration scale, the default locale, and the
 * {@code content://settings/<ns>/<key>} observers of each changed key.
 *
 * <p>On a plain JVM (no natives) every value is Android's default.
 */
public final class SystemSettings {
    /** Namespaces as the natives number them. */
    public static final int GLOBAL = 0;
    public static final int SECURE = 1;
    public static final int SYSTEM = 2;

    /** Hears setting changes that affect the configuration, on the main thread. */
    public interface Listener {
        /**
         * Rebuild the configuration from this class's values and apply it.
         * {@code assets}: the system palette changed too ({@code CONFIG_ASSETS_PATHS}).
         */
        void onSettingsChanged(boolean assets);
    }

    private static int sNight = Configuration.UI_MODE_NIGHT_NO;
    private static float sFontScale = 1f;
    private static String sLocaleTags = "";
    private static LocaleList sLocales;
    private static float sAnimatorScale = 1f;
    private static String sPalette = "";
    private static Listener sListener;
    /** Delivers {@code content://settings} changes to registered observers. */
    private static final ContentResolver sResolver = new ContentResolver(null) {};

    private SystemSettings() {}

    /**
     * Reads the settings; the launcher calls this before anything uses them. (Not a static
     * initializer: registering the natives initializes this class before they are bound.)
     */
    public static void init() {
        if (reload()) {
            LocaleList.setDefault(sLocales);
        }
    }

    /** {@code Configuration.UI_MODE_NIGHT_NO} or {@code UI_MODE_NIGHT_YES}. */
    public static int uiModeNight() {
        return sNight;
    }

    public static float fontScale() {
        return sFontScale;
    }

    /** The user's locales, never empty. */
    public static LocaleList locales() {
        return sLocales != null ? sLocales : new LocaleList(Locale.getDefault());
    }

    /** {@code Settings.Global.ANIMATOR_DURATION_SCALE}. */
    public static float animatorDurationScale() {
        return sAnimatorScale;
    }

    /** {@code Settings.<ns>.getString(key)}; null when unset. */
    public static String get(int ns, String key) {
        try {
            return nativeLookup(ns, key);
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
    }

    /**
     * {@code Settings.<ns>.putString(key, value)}: writes the store and notifies the key's
     * observers. False when the store could not be written.
     */
    public static boolean put(int ns, String key, String value) {
        boolean ok;
        try {
            ok = nativePut(ns, key, value);
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
        if (ok) {
            sResolver.notifyChange(uriFor(ns, key), null);
        }
        return ok;
    }

    /** {@code content://settings/<ns>}. */
    public static Uri contentUri(int ns) {
        return Uri.parse("content://settings/"
                + (ns == GLOBAL ? "global" : ns == SECURE ? "secure" : "system"));
    }

    private static Uri uriFor(int ns, String key) {
        return Uri.withAppendedPath(contentUri(ns), key);
    }

    /** The one listener (the launcher); replaces any earlier one. */
    public static void setListener(Listener listener) {
        sListener = listener;
    }

    /** Reads the effective values; false without natives or before they loaded. */
    private static boolean reload() {
        String[] v;
        try {
            v = nativeLoad();
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
        if (v == null) {
            return false;
        }
        sNight = Integer.parseInt(v[0]);
        sFontScale = Float.parseFloat(v[1]);
        if (!v[2].equals(sLocaleTags)) {
            sLocaleTags = v[2];
            sLocales = LocaleList.forLanguageTags(v[2]);
        }
        sAnimatorScale = Float.parseFloat(v[3]);
        sPalette = v[4];
        return true;
    }

    /**
     * Upcall from the natives' watcher thread: the settings changed; {@code keys} are the
     * {@code <ns>/<key>} Settings entries whose value changed.
     */
    static void onChanged(final String[] keys) {
        Looper main = Looper.getMainLooper();
        if (main == null) {
            return;
        }
        new Handler(main).post(new Runnable() {
            @Override
            public void run() {
                apply(keys);
            }
        });
    }

    private static void apply(String[] keys) {
        int night = sNight;
        float fontScale = sFontScale;
        String locales = sLocaleTags;
        float animatorScale = sAnimatorScale;
        String palette = sPalette;
        if (!reload()) {
            return;
        }
        if (!locales.equals(sLocaleTags)) {
            LocaleList.setDefault(sLocales);
        }
        if (animatorScale != sAnimatorScale
                && System.getProperty("droiduin.animator_duration_scale") == null) {
            android.animation.ValueAnimator.setDurationScale(sAnimatorScale);
        }
        boolean assets = !palette.equals(sPalette);
        if (sListener != null && (assets || night != sNight || fontScale != sFontScale
                || !locales.equals(sLocaleTags))) {
            sListener.onSettingsChanged(assets);
        }
        for (String key : keys) {
            sResolver.notifyChange(Uri.parse("content://settings/" + key), null);
        }
    }

    private static native String[] nativeLoad();

    private static native String nativeLookup(int ns, String key);

    private static native boolean nativePut(int ns, String key, String value);
}
