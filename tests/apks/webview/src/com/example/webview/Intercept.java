package com.example.webview;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Looper;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/**
 * {@code webtest.mode=intercept}: {@code shouldInterceptRequest}, as WebViewAssetLoader and
 * ad blockers use it.
 *
 * <p>WebView A's client serves {@link #ASSETS} itself, as WebViewAssetLoader does: the page,
 * its script, a 2x3 PNG, a JSON {@code fetch} with status 201 and a header, a response
 * without data (404) and a 3 MiB body streamed from a generator. Each request it is asked
 * about logs {@code intercept asked <name> main=... method=... background=... referer=...};
 * the page logs {@code intercept page <result>}. Then A gets a client that overrides only the
 * deprecated {@code shouldInterceptRequest(WebView, String)} and loads the server's
 * {@code /icept}: its script {@code /icept.js} is served by the app ({@code intercept page sub
 * intercepted}), and {@code /plain} falls through to the server ({@code intercept page plain
 * plain}); {@link #BENCH} more {@code /plain} fetches time the round trip
 * ({@code intercept page bench <ms per fetch>}). Then WebView B, whose client does not
 * override it, loads the same page and runs the same bench ({@code intercept b bench ...}),
 * then {@code intercept done}.
 */
final class Intercept {
    private static final String TAG = "WebTest";
    private static final String ASSETS = "https://appassets.androidplatform.net/assets/";
    static final int BENCH = 100;
    private static final String SCRIPT = "function log(s) { console.log('page ' + s) }\n"
            + "log('script ran');\n"
            + "var img = new Image();\n"
            + "img.onload = function() { log('image ' + img.naturalWidth + 'x' + img.naturalHeight) };\n"
            + "img.onerror = function() { log('image failed') };\n"
            + "img.src = 'pixel.png';\n"
            + "fetch('data.json').then(function(r) { return r.text().then(function(t) {\n"
            + "  log('fetch ' + r.status + ' ' + r.statusText + ' x-test=' + r.headers.get('X-Test')"
            + " + ' type=' + r.headers.get('Content-Type') + ' body=' + t) }) },"
            + " function(e) { log('fetch failed ' + e) });\n"
            + "fetch('missing').then(function(r) { log('missing ' + r.status) },"
            + " function(e) { log('missing failed ' + e) });\n"
            + "fetch('big').then(function(r) { return r.arrayBuffer() })"
            + ".then(function(b) { log('big ' + b.byteLength) }, function(e) { log('big failed ' + e) });\n";

    private final Activity activity;
    private final String server;
    private WebView b;
    private int assetResults;

    Intercept(Activity activity, String server) {
        this.activity = activity;
        this.server = server;
    }

    void start() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        final WebView a = new WebView(activity);
        b = new WebView(activity);
        layout.addView(a, new LinearLayout.LayoutParams(-1, 0, 1));
        layout.addView(b, new LinearLayout.LayoutParams(-1, 0, 1));
        activity.setContentView(layout);
        a.getSettings().setJavaScriptEnabled(true);
        b.getSettings().setJavaScriptEnabled(true);
        a.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                String text = m.message();
                Log.d(TAG, "intercept " + text);
                if (text.startsWith("page ") && !text.startsWith("page bench")
                        && a.getUrl() != null && a.getUrl().startsWith(ASSETS)
                        && !text.equals("page script ran") && ++assetResults == 4) {
                    a.setWebViewClient(new DeprecatedClient());
                    a.loadUrl(server + "icept");
                } else if (text.startsWith("page bench")) {
                    b.loadUrl(server + "icept");
                }
                return true;
            }
        });
        b.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                Log.d(TAG, "intercept b " + m.message());
                if (m.message().startsWith("page bench")) {
                    Log.d(TAG, "intercept done");
                }
                return true;
            }
        });
        b.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
            }
        });
        a.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view,
                    WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (!url.startsWith(ASSETS)) {
                    return null;
                }
                String name = url.substring(ASSETS.length());
                Log.d(TAG, "intercept asked " + name + " main=" + request.isForMainFrame()
                        + " method=" + request.getMethod() + " background=" + background()
                        + " referer=" + request.getRequestHeaders().get("Referer"));
                return serve(name);
            }
        });
        a.loadUrl(ASSETS + "index.html");
    }

    private static boolean background() {
        return Looper.myLooper() != Looper.getMainLooper();
    }

    /** What WebViewAssetLoader would hand back for {@code name}. */
    private static WebResourceResponse serve(String name) {
        switch (name) {
            case "index.html":
                return text("text/html",
                        "<html><head><title>assets</title><script src=app.js></script></head>"
                        + "<body>assets</body></html>");
            case "app.js":
                return text("text/javascript", SCRIPT);
            case "pixel.png": {
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                Bitmap.createBitmap(2, 3, Bitmap.Config.ARGB_8888)
                        .compress(Bitmap.CompressFormat.PNG, 100, png);
                return new WebResourceResponse("image/png", null,
                        new ByteArrayInputStream(png.toByteArray()));
            }
            case "data.json":
                return new WebResourceResponse("application/json", "utf-8", 201, "Created",
                        Collections.singletonMap("X-Test", "yes"),
                        new ByteArrayInputStream("{\"ok\":true}".getBytes(StandardCharsets.UTF_8)));
            case "missing":
                return new WebResourceResponse("text/plain", null, null);
            case "big":
                return new WebResourceResponse("application/octet-stream", null,
                        new Generated(3 << 20));
            default:
                return null;
        }
    }

    private static WebResourceResponse text(String mime, String body) {
        return new WebResourceResponse(mime, "utf-8",
                new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
    }

    /** Overrides only the deprecated overload, which the new one's default reaches. */
    private static final class DeprecatedClient extends WebViewClient {
        private boolean logged;

        @Override
        @SuppressWarnings("deprecation")
        public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
            if (!url.endsWith("/icept.js")) {
                return null;
            }
            if (!logged) {
                logged = true;
                Log.d(TAG, "intercept deprecated background=" + background());
            }
            return text("text/javascript", "console.log('page sub intercepted')");
        }
    }

    /** {@code length} bytes made as they are read: the body never sits in memory whole. */
    private static final class Generated extends InputStream {
        private int left;

        Generated(int length) {
            left = length;
        }

        @Override
        public int read() {
            return left-- > 0 ? 'a' : -1;
        }

        @Override
        public int read(byte[] buf, int off, int len) {
            if (left <= 0) {
                return -1;
            }
            int n = Math.min(len, Math.min(left, 8192));
            java.util.Arrays.fill(buf, off, off + n, (byte) 'a');
            left -= n;
            return n;
        }
    }
}
