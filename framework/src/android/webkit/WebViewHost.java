package android.webkit;

import android.content.Context;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLConnection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * The connection to Chromium: WebViews run in the {@code droiduin-webview} helper process
 * (CEF), one per app process, started on first use when the CEF component is installed
 * (the hub's Components page installs it). Natives in {@code natives/webview.rs}.
 *
 * <p>Events arrive on a native thread through {@link #onEvent}; asset requests are answered
 * there, everything else is posted to the main Looper for the WebView it names. The browser
 * profile is {@code <app data>/app_webview}, as on Android.
 */
final class WebViewHost {
    private static final String TAG = "WebView";

    // Event kinds (the protocol's numbers; see natives/webview.rs).
    static final int EV_READY = 1;
    static final int EV_FRAME = 3;
    static final int EV_PAGE_STARTED = 4;
    static final int EV_PAGE_FINISHED = 5;
    static final int EV_PROGRESS = 6;
    static final int EV_TITLE = 7;
    static final int EV_STATE = 8;
    static final int EV_LOAD_ERROR = 9;
    static final int EV_SHOULD_OVERRIDE = 10;
    static final int EV_JS_RESULT = 11;
    static final int EV_CONSOLE = 12;
    static final int EV_ASSET = 13;

    // Request constants (webview::protocol::{nav, mouse, key}).
    static final int NAV_RELOAD = 0;
    static final int NAV_STOP = 1;
    static final int NAV_BACK = 2;
    static final int NAV_FORWARD = 3;
    static final int MOUSE_MOVE = 0;
    static final int MOUSE_DOWN = 1;
    static final int MOUSE_UP = 2;
    static final int MOUSE_LEAVE = 3;
    static final int MOUSE_WHEEL = 4;
    static final int BUTTON_LEFT = 0;
    static final int BUTTON_MIDDLE = 1;
    static final int BUTTON_RIGHT = 2;
    static final int KEY_DOWN = 0;
    static final int KEY_UP = 1;

    private static boolean sVersionKnown;
    private static String sVersion;
    private static Context sApp;
    private static boolean sStarted;
    /** Why the helper is unavailable, once it failed or exited. */
    private static String sError;
    private static Handler sMain;
    private static int sNextId = 1;
    private static final Map<Integer, WebView> sViews =
            Collections.synchronizedMap(new HashMap<>());

    private WebViewHost() {}

    /** The installed Chromium version, or null without the component. */
    static synchronized String chromiumVersion() {
        if (!sVersionKnown) {
            sVersion = nVersion();
            sVersionKnown = true;
        }
        return sVersion;
    }

    /** Whether WebViews can show content: the component is installed and nothing failed. */
    static synchronized boolean available() {
        return chromiumVersion() != null && sError == null;
    }

    static synchronized String error() {
        return sError;
    }

    /** Android WebView's user agent, with the installed Chromium's version. */
    static String defaultUserAgent() {
        String chromium = chromiumVersion();
        return "Mozilla/5.0 (Linux; Android " + Build.VERSION.RELEASE + "; " + Build.MODEL
                + "; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/"
                + (chromium != null ? chromium : "0.0.0.0") + " Mobile Safari/537.36";
    }

    /** Remembers the app (for the profile directory and assets) and the main Looper. */
    static synchronized void attach(Context context) {
        if (sApp == null) {
            Context app = context.getApplicationContext();
            sApp = app != null ? app : context;
            sMain = new Handler(Looper.getMainLooper());
        }
    }

    /** Starts the helper unless it runs; false if it cannot. */
    static synchronized boolean start() {
        if (sStarted) {
            return sError == null;
        }
        if (sApp == null || chromiumVersion() == null) {
            return false;
        }
        sStarted = true;
        File dir = new File(sApp.getDataDir(), "app_webview");
        long started = System.nanoTime();
        String error = nStart(dir.getPath());
        if (error != null) {
            sError = error;
            Log.w(TAG, "Chromium is unavailable: " + error);
            return false;
        }
        Log.i(TAG, "Started droiduin-webview (Chromium " + chromiumVersion() + ") in "
                + (System.nanoTime() - started) / 1_000_000 + " ms");
        return true;
    }

    static synchronized int register(WebView view) {
        int id = sNextId++;
        sViews.put(id, view);
        return id;
    }

    static void unregister(int id) {
        sViews.remove(id);
    }

    static void post(Runnable r) {
        Handler main;
        synchronized (WebViewHost.class) {
            main = sMain != null ? sMain : new Handler(Looper.getMainLooper());
        }
        main.post(r);
    }

    /** Called by the native reader thread for each event. */
    static void onEvent(int view, int kind, int a, int b, String s1, String s2) {
        if (kind == EV_ASSET) {
            serveAsset(a, s1);
            return;
        }
        if (kind == EV_READY) {
            if (s1 != null) {
                synchronized (WebViewHost.class) {
                    sError = s1;
                }
                Log.w(TAG, "Chromium stopped: " + s1);
                post(() -> {
                    for (WebView v : sViews.values().toArray(new WebView[0])) {
                        v.invalidate();
                    }
                });
            }
            return;
        }
        post(() -> {
            WebView v = sViews.get(view);
            if (v != null) {
                v.onHostEvent(kind, a, b, s1, s2);
            }
        });
    }

    /** Answers {@code file:///android_asset/} and {@code file:///android_res/} requests. */
    private static void serveAsset(int id, String url) {
        byte[] data = null;
        String mime = "";
        Context app;
        synchronized (WebViewHost.class) {
            app = sApp;
        }
        String path = Uri.parse(url).getPath();
        try (InputStream in = open(app, path)) {
            if (in != null) {
                data = readAll(in);
                String guessed = URLConnection.guessContentTypeFromName(path);
                mime = guessed != null ? guessed : mimeFromExtension(path);
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Cannot load " + url + ": " + e);
        }
        nAssetReply(id, data, mime);
    }

    private static InputStream open(Context app, String path) throws IOException {
        if (app == null || path == null) {
            return null;
        }
        if (path.startsWith("/android_asset/")) {
            return app.getAssets().open(path.substring("/android_asset/".length()));
        }
        if (path.startsWith("/android_res/")) {
            // android_res/<type>/<name>.<ext>
            String[] parts = path.substring("/android_res/".length()).split("/", 2);
            if (parts.length != 2) {
                return null;
            }
            String name = parts[1].contains(".")
                    ? parts[1].substring(0, parts[1].lastIndexOf('.')) : parts[1];
            String type = parts[0].contains("-") ? parts[0].substring(0, parts[0].indexOf('-'))
                    : parts[0];
            Resources res = app.getResources();
            int resId = res.getIdentifier(name, type, app.getPackageName());
            return resId != 0 ? res.openRawResource(resId) : null;
        }
        return null;
    }

    private static String mimeFromExtension(String path) {
        int dot = path.lastIndexOf('.');
        String ext = dot >= 0 ? path.substring(dot + 1).toLowerCase(java.util.Locale.ROOT) : "";
        switch (ext) {
            case "js":
            case "mjs":
                return "text/javascript";
            case "css":
                return "text/css";
            case "svg":
                return "image/svg+xml";
            case "webp":
                return "image/webp";
            case "json":
                return "application/json";
            case "woff":
                return "font/woff";
            case "woff2":
                return "font/woff2";
            case "ttf":
                return "font/ttf";
            case "wasm":
                return "application/wasm";
            default:
                return "application/octet-stream";
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static native String nVersion();
    static native String nStart(String dataDir);
    static native void nCreate(int view, int width, int height, float scale, boolean javascript,
            boolean domStorage, String userAgent);
    static native void nResize(int view, int width, int height, float scale);
    static native void nClose(int view);
    static native void nLoadUrl(int view, String url);
    static native void nLoadData(int view, byte[] data, String mime, String encoding,
            String baseUrl);
    static native void nNavigate(int view, int op);
    static native void nEvaluate(int view, int id, String script);
    static native void nConfigure(int view, boolean javascript, boolean domStorage,
            String userAgent);
    static native void nMouse(int view, int kind, int x, int y, int button, int clicks, int meta,
            int dx, int dy);
    static native void nKey(int view, int kind, int keyCode, int character, int meta,
            boolean repeat);
    static native void nFocus(int view, boolean focused);
    static native long nFrameSize(int view);
    static native boolean nCopyFrame(int view, long bitmap);
    static native void nReply(int id, boolean cancel);
    static native void nAssetReply(int id, byte[] data, String mime);
    static native void nSetCookie(String url, String value);
    static native String nGetCookies(String url);
    static native void nRemoveAllCookies();
    static native void nFlushCookies();
}
