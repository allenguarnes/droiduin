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
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * The connection to Chromium: WebViews run in the {@code droiduin-webview} helper process
 * (CEF), one per app process, started on first use when the CEF component is installed
 * (the hub's Components page installs it). Natives in {@code natives/webview.rs}.
 *
 * <p>Events arrive on a native thread through {@link #onEvent}; asset requests are answered
 * there, {@code shouldInterceptRequest} runs on a background pool ({@link #intercept}),
 * everything else is posted to the main Looper for the WebView it names. The browser
 * profile is {@code <app data>/app_webview} (with {@link WebView#setDataDirectorySuffix}'s
 * suffix), as on Android; one app process at a time uses it.
 *
 * <p>When the helper exits, its WebViews hear {@code onRenderProcessGone} (as when Android's
 * renderer dies) and, unless the app handles it, reload their page in a new helper, started
 * on their next request. Only when the helper stops {@link #RESTART_LIMIT} times within
 * {@link #RESTART_WINDOW_MS} does WebView stay unavailable (the "component stopped" view).
 *
 * <p>The JavaScript bridge ({@code addJavascriptInterface}) has its own thread, "JavaBridge"
 * as on Android: it runs {@link #nBridgeServe}, which calls {@link #bridgeContext} and
 * {@link #bridgeCall} for the pages' requests (see {@link JavascriptBridge}).
 *
 * <p>The constants below are the protocol's numbers ({@code webview::protocol}); a test in
 * {@code natives/webview.rs} checks them.
 */
final class WebViewHost {
    static {
        droiduin.Native.bind(WebViewHost.class);
    }

    private static final String TAG = "WebView";

    // Event kinds (webview::protocol::Event::kind).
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
    static final int EV_ASSET_REQUEST = 13;
    static final int EV_CURSOR = 16;
    static final int EV_FIND_RESULT = 17;
    static final int EV_JS_DIALOG = 18;
    static final int EV_HTTP_AUTH = 20;
    static final int EV_PDF = 22;
    static final int EV_COPIED = 23;
    static final int EV_CONTEXT_MENU = 24;
    static final int EV_CREATE_WINDOW = 25;
    static final int EV_VISITED_HISTORY = 26;
    static final int EV_PERMISSION_REQUEST = 27;
    static final int EV_PERMISSION_CANCELED = 28;
    static final int EV_MEDIA_ACCESS = 29;
    static final int EV_INTERCEPT_REQUEST = 30;
    static final int EV_WEB_MESSAGE = 31;
    static final int EV_CLOSE_WINDOW = 32;

    // Request constants (webview::protocol::{nav, mouse, touch, key}).
    static final int NAV_RELOAD = 0;
    static final int NAV_STOP = 1;
    static final int NAV_BACK = 2;
    static final int NAV_FORWARD = 3;
    static final int MOUSE_MOVE = 0;
    static final int MOUSE_DOWN = 1;
    static final int MOUSE_UP = 2;
    static final int MOUSE_LEAVE = 3;
    static final int MOUSE_WHEEL = 4;
    static final int MOUSE_SWIPE_BEGIN = 5;
    static final int MOUSE_SWIPE = 6;
    static final int MOUSE_SWIPE_END = 7;
    static final int TOUCH_RELEASED = 0;
    static final int TOUCH_PRESSED = 1;
    static final int TOUCH_MOVED = 2;
    static final int TOUCH_CANCELLED = 3;
    static final int BUTTON_LEFT = 0;
    static final int BUTTON_MIDDLE = 1;
    static final int BUTTON_RIGHT = 2;
    static final int KEY_DOWN = 0;
    static final int KEY_UP = 1;
    // Settings flags (webview::protocol::settings).
    static final int SET_JAVASCRIPT = 1;
    static final int SET_DOM_STORAGE = 2;
    static final int SET_LOAD_IMAGES = 4;
    static final int SET_BLOCK_NETWORK_IMAGE = 8;
    static final int SET_BLOCK_NETWORK_LOADS = 16;
    static final int SET_MULTIPLE_WINDOWS = 32;
    static final int SET_DARK = 64;
    static final int SET_FORCE_DARK = 128;
    static final int SET_ALLOW_FILE_ACCESS = 256;
    static final int SET_INTERCEPT = 512;
    // JavaScript dialog kinds (webview::protocol::dialog).
    static final int DIALOG_ALERT = 0;
    static final int DIALOG_CONFIRM = 1;
    static final int DIALOG_PROMPT = 2;
    static final int DIALOG_BEFORE_UNLOAD = 3;
    // Edit commands and context menu flags (webview::protocol::{edit, menu}).
    static final int EDIT_CUT = 0;
    static final int EDIT_COPY = 1;
    static final int EDIT_PASTE = 2;
    static final int EDIT_SELECT_ALL = 3;
    static final int MENU_EDITABLE = 1;
    static final int MENU_SELECTION = 2;
    // PermissionRequest resources (webview::protocol::resource).
    static final int RESOURCE_VIDEO_CAPTURE = 1;
    static final int RESOURCE_AUDIO_CAPTURE = 2;
    static final int RESOURCE_PROTECTED_MEDIA_ID = 4;

    /** JavaScript's {@code undefined} on the bridge (and what void methods return). */
    static final Object UNDEFINED = new Object();

    private static boolean sVersionKnown;
    private static String sVersion;
    private static Context sApp;
    private static boolean sStarted;
    /** {@link WebView#setDataDirectorySuffix}'s suffix, null for none. */
    private static String sSuffix;
    /** The profile directory was used: the suffix can no longer change. */
    private static boolean sProfileUsed;
    private static boolean sBridgeServed;
    private static final int RESTART_LIMIT = 3;
    private static final long RESTART_WINDOW_MS = 60_000;
    /** When the helper last stopped (uptime ms), newest last. */
    private static final java.util.ArrayDeque<Long> sExits = new java.util.ArrayDeque<>();
    /** Why the helper is unavailable, once it failed or exited. */
    private static String sError;
    private static Handler sMain;
    private static int sNextId = 1;
    private static final Map<Integer, WebView> sViews =
            Collections.synchronizedMap(new HashMap<>());
    /** The views whose pages capture the camera (main thread). */
    private static final java.util.Set<Integer> sCapturing = new java.util.HashSet<>();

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

    /**
     * Without a WebView yet (CookieManager first), the running app's context, from the
     * framework's bootstrap.
     */
    private static void attachRunningApp() {
        Context app = droiduin.app.Services.application();
        if (app != null) {
            attach(app);
        } else {
            Log.w(TAG, "No application context yet");
        }
    }

    /** Starts the helper unless it runs; false if it cannot. */
    static synchronized boolean start() {
        if (sStarted || sError != null) {
            return sError == null;
        }
        if (sApp == null) {
            attachRunningApp();
        }
        if (sApp == null || chromiumVersion() == null) {
            return false;
        }
        sStarted = true;
        File dir = profileDir();
        long started = System.nanoTime();
        String error = nStart(dir.getPath(), sApp.getPackageName());
        if (error != null) {
            sError = error;
            Log.w(TAG, "Chromium is unavailable: " + error);
            return false;
        }
        if (Log.DIAGNOSTICS) {
            Log.i(TAG, "Started droiduin-webview (Chromium " + chromiumVersion() + ") in "
                    + (System.nanoTime() - started) / 1_000_000 + " ms");
        }
        if (!sBridgeServed) {
            // One bridge socket for the process: restarted helpers use it too.
            sBridgeServed = true;
            Thread bridge = new Thread(WebViewHost::nBridgeServe, "JavaBridge");
            bridge.setDaemon(true);
            bridge.start();
        }
        return true;
    }

    /** {@code pauseTimers}/{@code resumeTimers}: every WebView of the app. */
    static synchronized void pauseTimers(boolean paused) {
        if (sStarted && sError == null) {
            nPauseTimers(paused);
        }
    }

    /**
     * What a new script context of {@code view} gets (JavaBridge thread): a line of two
     * flags, {@code 1} or {@code 0} for DOM storage then for multiple windows, a line of the
     * web message listeners for its {@code origin}, then a line per injected object, its name
     * and methods; names are separated by tabs.
     */
    static String bridgeContext(int view, String origin) {
        WebView v = sViews.get(view);
        return v != null ? v.bridgeContext(origin) : "00";
    }

    /**
     * {@code object.method(args)} from a page of {@code view} (JavaBridge thread). Arguments
     * and the result are null, Boolean, Double, String or {@link #UNDEFINED}; a thrown
     * exception becomes a JavaScript error with its message.
     */
    static Object bridgeCall(int view, String object, String method, Object[] args) {
        WebView v = sViews.get(view);
        if (v == null) {
            throw new IllegalStateException("The WebView is gone");
        }
        return v.bridgeCall(object, method, args);
    }

    static synchronized int register(WebView view) {
        int id = sNextId++;
        sViews.put(id, view);
        return id;
    }

    static void unregister(int id) {
        sViews.remove(id);
        capturing(id, false);
    }

    /**
     * The app's microphone answer when a page opens the microphone (any thread; called by
     * the helper's audio endpoint, {@code webview::pulse}): 2 the real microphone (Allow),
     * 1 silence (Allow privately), 0 none (no RECORD_AUDIO), as an AudioRecord gets.
     */
    static int microphone() {
        String answer = android.media.AudioRecord.recordAnswer(null);
        if (answer == null) {
            return 0;
        }
        return droiduin.app.Permissions.ALLOW.equals(answer) ? 2 : 1;
    }

    /**
     * Whether view {@code id}'s pages capture the camera (main thread): the pages' camera
     * runs while any does, from the camera the app's camera answer gives it (the webcam for
     * Allow, else the placeholder camera), as for the app's own camera use.
     */
    static void capturing(int id, boolean video) {
        boolean was = !sCapturing.isEmpty();
        if (video) {
            sCapturing.add(id);
        } else {
            sCapturing.remove(id);
        }
        boolean now = !sCapturing.isEmpty();
        if (now != was) {
            nCameraCapture(now, now && android.hardware.camera2.impl.Cameras.allowed());
        }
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
        if (kind == EV_ASSET_REQUEST) {
            serveAsset(a, s1);
            return;
        }
        if (kind == EV_INTERCEPT_REQUEST) {
            sIntercepts.execute(() -> intercept(view, a, (b & 1) != 0, s1, s2));
            return;
        }
        if (kind == EV_READY) {
            if (s1 != null) {
                stopped(s1);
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

    /**
     * The helper failed or exited (native reader thread): its WebViews lose their browsers
     * and, unless it keeps stopping, recover in a new one.
     */
    private static void stopped(String why) {
        boolean recover;
        synchronized (WebViewHost.class) {
            if (!sStarted || sError != null) {
                return;
            }
            sStarted = false;
            long now = android.os.SystemClock.uptimeMillis();
            while (!sExits.isEmpty() && now - sExits.peekFirst() > RESTART_WINDOW_MS) {
                sExits.pollFirst();
            }
            sExits.addLast(now);
            recover = sExits.size() < RESTART_LIMIT;
            if (!recover) {
                sError = why;
            }
        }
        Log.w(TAG, "Chromium stopped: " + why + (recover ? "; restarting it"
                : " (" + RESTART_LIMIT + " times within " + RESTART_WINDOW_MS / 1000 + " s)"));
        post(() -> {
            for (Integer id : sCapturing.toArray(new Integer[0])) {
                capturing(id, false);
            }
            for (WebView v : sViews.values().toArray(new WebView[0])) {
                v.onHelperGone(recover);
            }
        });
    }

    /** A certificate error (native reader thread): {@code cert} is DER, empty if unknown. */
    static void onSslError(int view, int id, String url, int error, byte[] cert) {
        post(() -> {
            WebView v = sViews.get(view);
            if (v != null) {
                v.onSslError(id, url, error, cert);
            } else {
                nSslReply(id, false);
            }
        });
    }

    /** The session history changed (native reader thread); see {@link WebView#onHistory}. */
    static void onHistory(int view, int current, String[] urls, String[] originals,
            String[] titles, byte[] cert) {
        post(() -> {
            WebView v = sViews.get(view);
            if (v != null) {
                v.onHistory(current, urls, originals, titles, cert);
            }
        });
    }

    /** Whether the helper runs (requests reach Chromium). */
    static synchronized boolean running() {
        return sStarted && sError == null;
    }

    /**
     * The browser profile's directory: {@code app_webview}, or {@code app_webview_<suffix>}
     * after {@link #setSuffix}, as on Android.
     */
    static synchronized File profileDir() {
        if (sApp == null) {
            attachRunningApp();
        }
        if (sApp == null) {
            return null;
        }
        sProfileUsed = true;
        String name = sSuffix == null ? "app_webview" : "app_webview_" + sSuffix;
        return new File(sApp.getDataDir(), name);
    }

    /**
     * {@link WebView#setDataDirectorySuffix}: each app process that uses WebView at the same
     * time as another needs its own profile (the helper refuses one that is in use).
     */
    static synchronized void setSuffix(String suffix) {
        if (sProfileUsed) {
            throw new IllegalStateException(
                    "Can't set data directory suffix: WebView already initialized");
        }
        if (suffix.indexOf(File.separatorChar) >= 0) {
            throw new IllegalArgumentException("Suffix " + suffix + " contains a path separator");
        }
        sSuffix = suffix;
    }

    /**
     * Where {@code shouldInterceptRequest} runs: background threads, never the main one, as
     * Chromium's thread pool on Android (each waits as long as the app's callback takes).
     */
    private static final java.util.concurrent.ExecutorService sIntercepts =
            java.util.concurrent.Executors.newCachedThreadPool(r -> {
                Thread t = new Thread(r, "WebViewIntercept");
                t.setDaemon(true);
                return t;
            });

    /**
     * Asks view {@code view}'s client about request {@code id} ({@code head}: the method, then
     * a {@code Name: value} line per header) and answers the helper; a response's body is
     * then copied into the socket the helper reads, as Chromium reads the app's stream.
     */
    private static void intercept(int view, int id, boolean mainFrame, String url, String head) {
        WebView v = sViews.get(view);
        WebResourceResponse response;
        try {
            response = v != null ? v.shouldIntercept(url, mainFrame, head) : null;
        } catch (Throwable e) {
            // As ShouldInterceptRequestMediator: the request fails and the app crashes.
            Log.e(TAG, "Client raised exception in shouldInterceptRequest. Re-throwing on UI thread.");
            post(() -> {
                Log.e(TAG, "The following exception was raised by shouldInterceptRequest:");
                if (e instanceof RuntimeException) {
                    throw (RuntimeException) e;
                }
                if (e instanceof Error) {
                    throw (Error) e;
                }
                throw new RuntimeException(e);
            });
            nInterceptReply(id, false, true, 0, "", "", "", "", -1);
            return;
        }
        if (response == null) {
            nInterceptReply(id, false, false, 0, "", "", "", "", -1);
            return;
        }
        InputStream data = response.getData();
        // As AndroidStreamReaderURLLoader: 200 with a stream, else 404 without type, unless
        // the app set a valid status.
        int status = response.getStatusCode();
        String reason = response.getReasonPhrase();
        if (status < 100 || status >= 600 || reason == null) {
            status = data != null ? 200 : 404;
            reason = data != null ? "OK" : "Not Found";
        }
        String mime = data != null && response.getMimeType() != null ? response.getMimeType() : "";
        String charset = data != null && response.getEncoding() != null
                ? response.getEncoding() : "";
        StringBuilder headers = new StringBuilder();
        Map<String, String> map = response.getResponseHeaders();
        if (map != null) {
            for (Map.Entry<String, String> h : map.entrySet()) {
                String name = h.getKey();
                String value = h.getValue();
                if (name != null && value != null && name.indexOf('\n') < 0
                        && name.indexOf(':') < 0 && value.indexOf('\n') < 0) {
                    headers.append(name).append(": ").append(value).append('\n');
                }
            }
        }
        android.os.ParcelFileDescriptor[] pair = null;
        if (data != null) {
            try {
                pair = android.os.ParcelFileDescriptor.createSocketPair();
            } catch (IOException e) {
                Log.w(TAG, "No socket for " + url + ": " + e);
            }
        }
        nInterceptReply(id, true, false, status, reason, mime, charset, headers.toString(),
                pair != null ? pair[0].detachFd() : -1);
        if (data == null) {
            return;
        }
        try (InputStream in = data;
                java.io.OutputStream out = pair != null
                        ? new android.os.ParcelFileDescriptor.AutoCloseOutputStream(pair[1])
                        : null) {
            if (out != null) {
                byte[] buf = new byte[64 << 10];
                for (int n; (n = in.read(buf)) != -1; ) {
                    out.write(buf, 0, n);
                }
            }
        } catch (IOException | RuntimeException e) {
            // The page stopped reading, or the app's stream failed: the body ends here.
            if (Log.DIAGNOSTICS) {
                Log.i(TAG, "Intercepted body of " + url + " ended early: " + e);
            }
        }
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
                mime = mimeFromExtension(path);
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
        String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                MimeTypeMap.getFileExtensionFromUrl(path));
        return type != null ? type : "application/octet-stream";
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
    static native String nStart(String dataDir, String packageName);
    static native void nCreate(int view, int width, int height, float scale, int flags,
            int[] fontSizes, String[] fontFamilies, String userAgent, int popup);
    static native void nResize(int view, int width, int height, float scale);
    static native void nClose(int view);
    static native void nClosePopup(int id);
    static native void nLoadUrl(int view, String url, String headers);
    static native void nLoadData(int view, byte[] data, String mime, String encoding,
            String baseUrl);
    static native void nNavigate(int view, int op);
    static native void nEvaluate(int view, int id, String script);
    static native void nConfigure(int view, int flags, int[] fontSizes, String[] fontFamilies,
            String userAgent);
    static native void nMouse(int view, int kind, int x, int y, int button, int clicks, int meta,
            int dx, int dy);
    static native void nTouch(int view, int kind, int id, float x, float y, int meta);
    static native void nKey(int view, int kind, int keyCode, int character, int meta,
            boolean repeat);
    static native void nFocus(int view, boolean focused);
    /**
     * Shows the view's newest frame in {@code bitmap} ({@code width} x {@code height}, from
     * {@link #nFrameBitmap}; 0 for none): 0 once shown, -1 if there is no new frame, else the
     * frame's size {@code width << 32 | height}, which {@code bitmap} does not fit.
     */
    static native long nShowFrame(int view, long bitmap, int width, int height);
    /** A bitmap handle for {@link #nShowFrame} ({@code Bitmap.fromDecode}); 0 on failure. */
    static native long nFrameBitmap(int width, int height);
    static native void nReply(int id, boolean cancel);
    static native void nAssetReply(int id, byte[] data, String mime);
    /** {@code fd}: the read end of the body's socket, handed over; -1 for no body. */
    static native void nInterceptReply(int id, boolean response, boolean failed, int status,
            String reason, String mime, String charset, String headers, int fd);
    static native boolean nSetCookie(String url, String value);
    static native String nGetCookies(String url);
    static native boolean nRemoveAllCookies();
    static native void nFlushCookies();
    static native boolean nHasCookies();
    static native void nClearCache(int view);
    static native void nClearHistory(int view);
    static native void nPause(int view, boolean paused);
    static native void nPauseTimers(boolean paused);
    /** The page as a PDF into {@code fd} (inches); answered by {@link #EV_PDF}. */
    static native void nPrintPdf(int view, int id, int fd, float width, float height,
            float top, float bottom, float left, float right);
    static native void nBridgeServe();
    static native void nPostUrl(int view, String url, byte[] data);
    static native void nEdit(int view, int op, String text);
    static native void nFind(int view, String text, boolean forward, boolean findNext);
    /** The app's answer to the document that sent an {@link #EV_WEB_MESSAGE}. */
    static native void nPostWebReply(int view, String frame, int document, String listener,
            String data);
    static native void nStopFinding(int view, boolean clear);
    static native void nZoom(int view, float pageScale);
    static native void nDialogReply(int id, boolean ok, String text);
    static native void nSslReply(int id, boolean proceed);
    static native void nPermissionReply(int id, boolean granted);
    static native void nCameraCapture(boolean on, boolean real);
    /** A null {@code username} cancels. */
    static native void nAuthReply(int id, String username, String password);
    static native void nClearSslPreferences();
    /** An empty origin: every origin pages used since the helper started. */
    static native void nDeleteStorage(String origin);
}
