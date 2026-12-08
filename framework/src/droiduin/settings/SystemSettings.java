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
 * <p>The locales are the app's own ({@code LocaleManager.setApplicationLocales}, or the hub's
 * per-app Language) ahead of the system's, as AOSP's {@code LocaleOverlayHelper} combines
 * them; a change of the app's own arrives the same way, with no keys.
 *
 * <p>On a plain JVM (no natives) every value is Android's default.
 */
public final class SystemSettings {
    /** Namespaces as the natives number them. */
    public static final int GLOBAL = 0;
    public static final int SECURE = 1;
    public static final int SYSTEM = 2;
    /** Droiduin's own keys ({@code [droiduin]} in the store): {@link #get} only. */
    public static final int DROIDUIN = 3;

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
    /** The app's own locales; empty when it follows the system's. */
    private static String sAppLocaleTags = "";
    private static LocaleList sAppLocales = LocaleList.getEmptyLocaleList();
    private static float sAnimatorScale = 1f;
    private static String sPalette = "";
    private static Listener sListener;
    /** The app's data dir; null until {@link #init}. */
    private static java.io.File sDataDir;
    private static String sAndroidId;
    /** Delivers {@code content://settings} changes to registered observers. */
    private static final ContentResolver sResolver = new ContentResolver(null) {};

    private SystemSettings() {}

    /**
     * Reads the settings of app {@code packageName}, whose data lives in {@code dataDir}; the
     * launcher calls this before anything uses them. (Not a static initializer: registering
     * the natives initializes this class before they are bound.)
     */
    public static void init(String packageName, java.io.File dataDir) {
        synchronized (SystemSettings.class) {
            sDataDir = dataDir;
        }
        try {
            nativeInit(packageName);
        } catch (UnsatisfiedLinkError e) {
            return;
        }
        if (reload()) {
            LocaleList.setDefault(locales());
        }
    }

    /** {@code Configuration.UI_MODE_NIGHT_NO} or {@code UI_MODE_NIGHT_YES}. */
    public static int uiModeNight() {
        return sNight;
    }

    public static float fontScale() {
        return sFontScale;
    }

    /** The configuration's locales, never empty: the app's own, then the system's. */
    public static LocaleList locales() {
        LocaleList system = systemLocales();
        if (sAppLocales.isEmpty()) {
            return system;
        }
        java.util.LinkedHashSet<Locale> all = new java.util.LinkedHashSet<>();
        for (int i = 0; i < sAppLocales.size(); i++) {
            all.add(sAppLocales.get(i));
        }
        for (int i = 0; i < system.size(); i++) {
            all.add(system.get(i));
        }
        return new LocaleList(all.toArray(new Locale[0]));
    }

    /** The user's (desktop's) locales, never empty. */
    public static LocaleList systemLocales() {
        return sLocales != null ? sLocales : new LocaleList(Locale.getDefault());
    }

    /** The app's own locales; empty when it follows the system's. */
    public static LocaleList appLocales() {
        return sAppLocales;
    }

    /** The own locales of installed app {@code packageName}; empty when it has none. */
    public static LocaleList appLocalesOf(String packageName) {
        try {
            return LocaleList.forLanguageTags(nativeAppLocales(packageName));
        } catch (UnsatisfiedLinkError e) {
            return LocaleList.getEmptyLocaleList();
        }
    }

    /**
     * Stores the app's own locales (empty: the system's) and applies them on the main thread
     * as a configuration change. False when they could not be stored.
     */
    public static boolean setAppLocales(LocaleList locales) {
        boolean ok;
        try {
            ok = nativeSetAppLocales(locales.toLanguageTags());
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
        if (ok) {
            onChanged(new String[0]);
        }
        return ok;
    }

    /** The locales the app says it supports ({@code setOverrideLocaleConfig}), or null. */
    public static LocaleList localeConfig() {
        try {
            String tags = nativeLocaleConfig();
            return tags == null ? null : LocaleList.forLanguageTags(tags);
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
    }

    /** Stores (null: removes) the locales the app says it supports; false on failure. */
    public static boolean setLocaleConfig(LocaleList locales) {
        try {
            return nativeSetLocaleConfig(locales == null ? null : locales.toLanguageTags());
        } catch (UnsatisfiedLinkError e) {
            return false;
        }
    }

    /**
     * The HTTP proxy the user set in the hub's Networking page: {@code {host, port,
     * bypass}} (the bypass list comma-separated, possibly empty), or null for none, also on
     * a plain JVM.
     */
    public static String[] httpProxy() {
        try {
            return nativeHttpProxy();
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
    }

    /** {@code Settings.Global.ANIMATOR_DURATION_SCALE}. */
    public static float animatorDurationScale() {
        return sAnimatorScale;
    }

    /**
     * {@code Settings.Secure.ANDROID_ID}: 64 random bits as 16 hex digits, made on first use
     * and kept in the app's data dir. Apps store it without a null check (Spotify's metrics
     * crash on null). ponytail: per app and reset by uninstall or clear data; Android keys it
     * by signing key and keeps it across both. Without {@link #init}, one per process.
     */
    public static synchronized String androidId() {
        if (sAndroidId != null) {
            return sAndroidId;
        }
        java.nio.file.Path file = sDataDir == null ? null
                : sDataDir.toPath().resolve(".droiduin_android_id");
        String id = String.format("%016x", new java.security.SecureRandom().nextLong());
        if (file != null) {
            try {
                // CREATE_NEW: another process of the app may have written it first.
                java.nio.file.Files.writeString(file, id,
                        java.nio.file.StandardOpenOption.CREATE_NEW,
                        java.nio.file.StandardOpenOption.WRITE);
            } catch (java.io.IOException e) {
                try {
                    String stored = java.nio.file.Files.readString(file).trim();
                    if (stored.matches("[0-9a-f]{16}")) {
                        id = stored;
                    }
                } catch (java.io.IOException ignored) {
                    // Unreadable: this process keeps its own.
                }
            }
        }
        return sAndroidId = id;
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
        if (!v[5].equals(sAppLocaleTags)) {
            sAppLocaleTags = v[5];
            sAppLocales = LocaleList.forLanguageTags(v[5]);
        }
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
        String locales = sLocaleTags + ";" + sAppLocaleTags;
        float animatorScale = sAnimatorScale;
        String palette = sPalette;
        if (!reload()) {
            return;
        }
        boolean localesChanged = !locales.equals(sLocaleTags + ";" + sAppLocaleTags);
        if (localesChanged) {
            LocaleList.setDefault(locales());
        }
        if (animatorScale != sAnimatorScale
                && System.getProperty("droiduin.animator_duration_scale") == null) {
            android.animation.ValueAnimator.setDurationScale(sAnimatorScale);
        }
        boolean assets = !palette.equals(sPalette);
        if (sListener != null && (assets || night != sNight || fontScale != sFontScale
                || localesChanged)) {
            sListener.onSettingsChanged(assets);
        }
        for (String key : keys) {
            sResolver.notifyChange(Uri.parse("content://settings/" + key), null);
        }
    }

    private static native String[] nativeLoad();

    private static native String nativeLookup(int ns, String key);

    private static native boolean nativePut(int ns, String key, String value);

    private static native void nativeInit(String packageName);

    private static native String nativeAppLocales(String packageName);

    private static native boolean nativeSetAppLocales(String tags);

    private static native String nativeLocaleConfig();

    private static native boolean nativeSetLocaleConfig(String tags);

    private static native String[] nativeHttpProxy();
}
