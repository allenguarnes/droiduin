package android.os;

/**
 * Android's hidden system property API, which apps and libraries reach through reflection
 * ({@code ro.build.version.emui}, {@code ro.miui.ui.version.name}, {@code ro.product.model}).
 * Reads come from the runtime ({@code crates/droiduin/src/device.rs}): the app's device
 * identity, Droiduin's own or a phone profile chosen in the hub, then Droiduin's other
 * properties; native code reading {@code __system_property_get} sees the same values.
 * {@link Build} takes its fields from here, as Android's does. Properties are read-only for
 * apps: {@link #set} fails as it does for an app on Android.
 *
 * <p>Without the runtime's natives (a plain JVM) every property is unset.
 */
@droiduin.Internal
public final class SystemProperties {
    public static final int PROP_VALUE_MAX = 91;

    private SystemProperties() {
    }

    /** The value of {@code key}, or {@code ""}. */
    public static String get(String key) {
        return get(key, "");
    }

    /** The value of {@code key}, or {@code def} when it is unset or empty. */
    public static String get(String key, String def) {
        String v = read(key);
        return v == null || v.isEmpty() ? def : v;
    }

    public static int getInt(String key, int def) {
        try {
            return Integer.parseInt(get(key));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public static long getLong(String key, long def) {
        try {
            return Long.parseLong(get(key));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** As Android: {@code y yes 1 true on} and {@code n no 0 false off}, else {@code def}. */
    public static boolean getBoolean(String key, boolean def) {
        switch (get(key)) {
            case "y": case "yes": case "1": case "true": case "on":
                return true;
            case "n": case "no": case "0": case "false": case "off":
                return false;
            default:
                return def;
        }
    }

    public static void set(String key, String val) {
        throw new RuntimeException("failed to set system property (check logcat for reason)");
    }

    public static void addChangeCallback(Runnable callback) {
        // Properties never change while an app runs.
    }

    public static void removeChangeCallback(Runnable callback) {
    }

    public static void reportSyspropChanged() {
    }

    private static String read(String key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        try {
            return nativeGet(key);
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
    }

    /**
     * Every property set, as name, value, name, value, ..., sorted by name: what plain
     * {@code getprop} lists ({@code droiduin.runtime.Getprop}). Empty without the runtime's
     * natives.
     */
    public static String[] list() {
        try {
            return nativeList();
        } catch (UnsatisfiedLinkError e) {
            return new String[0];
        }
    }

    private static native String nativeGet(String key);

    private static native String[] nativeList();
}
