package android.webkit;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The origins the app let use geolocation for good, stored as Chromium's WebView stores them:
 * in the app's preferences, keyed by origin ({@code scheme://host[:port]/}). Pages here never
 * get a location (the helper grants no geolocation), so the store only answers the app.
 * Callbacks run on the main thread, after the call returns.
 */
public class GeolocationPermissions {
    GeolocationPermissions() {
    }
    public void allow(String p0) {
        String origin = origin(p0);
        SharedPreferences prefs = prefs();
        if (origin != null && prefs != null) {
            prefs.edit().putBoolean(origin, true).apply();
        }
    }
    public void clear(String p0) {
        String origin = origin(p0);
        SharedPreferences prefs = prefs();
        if (origin != null && prefs != null) {
            prefs.edit().remove(origin).apply();
        }
    }
    public void clearAll() {
        SharedPreferences prefs = prefs();
        if (prefs != null) {
            prefs.edit().clear().apply();
        }
    }
    public void getAllowed(String p0, android.webkit.ValueCallback<java.lang.Boolean> p1) {
        if (p1 == null) {
            return;
        }
        String origin = origin(p0);
        SharedPreferences prefs = prefs();
        boolean allowed = origin != null && prefs != null && prefs.getBoolean(origin, false);
        WebViewHost.post(() -> p1.onReceiveValue(allowed));
    }
    public static android.webkit.GeolocationPermissions getInstance() {
        return INSTANCE;
    }
    public void getOrigins(android.webkit.ValueCallback<java.util.Set<java.lang.String>> p0) {
        if (p0 == null) {
            return;
        }
        SharedPreferences prefs = prefs();
        Set<String> origins = new HashSet<>();
        if (prefs != null) {
            origins.addAll(prefs.getAll().keySet());
        }
        WebViewHost.post(() -> p0.onReceiveValue(origins));
    }
    public static interface Callback {
        public void invoke(String p0, boolean p1, boolean p2);
    }

    private static final GeolocationPermissions INSTANCE = new GeolocationPermissions();

    private static SharedPreferences prefs() {
        Context app = droiduin.app.Services.application();
        return app != null
                ? app.getSharedPreferences("WebViewGeolocationPermissions", Context.MODE_PRIVATE)
                : null;
    }

    /** {@code scheme://host[:port]/} of a URL or origin; null if it has none. */
    static String origin(String url) {
        if (url == null) {
            return null;
        }
        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null || host.isEmpty()) {
            return null;
        }
        int port = uri.getPort();
        scheme = scheme.toLowerCase(Locale.ROOT);
        boolean defaultPort = port == -1 || (port == 80 && scheme.equals("http"))
                || (port == 443 && scheme.equals("https"));
        return scheme + "://" + host.toLowerCase(Locale.ROOT) + (defaultPort ? "" : ":" + port)
                + "/";
    }
}
