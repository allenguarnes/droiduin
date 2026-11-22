package com.example.webview;

import android.app.Activity;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.util.Collections;

/**
 * A WebView filling the window, showing a page with a red 100x100 px box at its top-left, a
 * link at y 120, a text input at y 200 and a {@code <select>} at y 260 (CSS px). Logs (tag
 * {@code WebTest}) the page finishing, {@code 6*7} evaluated after it, titles (typing into the
 * input sets the title to {@code typed:<value>}, choosing an option {@code picked:<value>}),
 * overridden navigations (all are cancelled) and errors.
 *
 * <p>The page calls the injected {@code droid} object ({@link Bridge}) while it loads: a
 * method returning a value, a method without {@code @JavascriptInterface}, DOM storage (off
 * here), the time of a call (2000 timed after 2000 to warm up), and a method that throws. Everything it logs starts with
 * {@code bridge}.
 *
 * <p>System properties: {@code webtest.tap} taps the WebView once it is laid out (the
 * placeholder check without a compositor). {@code webtest.server} (a local http URL) sets two
 * cookies with {@code Expires} before any WebView exists and logs what {@code getCookie}
 * returns; once an option is picked, DOM storage is turned on and the server's {@code page}
 * loads with an extra header. {@code webtest.mode=blocked} loads the server's page right after
 * the first page instead (the run without a renderer sandbox, which must refuse it).
 */
public class MainActivity extends Activity {
    private static final String TAG = "WebTest";
    private static final String PAGE = "<html><head><title>loaded</title><style>"
            + "body{margin:0;background:#fff}"
            + "#red{position:absolute;left:0;top:0;width:100px;height:100px;background:#f00}"
            + "#link{position:absolute;left:0;top:120px;font-size:30px;line-height:40px}"
            + "#in{position:absolute;left:0;top:200px;width:300px;height:40px;font-size:24px}"
            + "#sel{position:absolute;left:0;top:260px;width:200px;height:30px;font-size:20px}"
            + "</style></head><body><div id=red></div>"
            + "<a id=link href=\"https://example.invalid/next\">next page</a>"
            + "<input id=in oninput=\"document.title='typed:'+this.value\">"
            + "<select id=sel onchange=\"document.title='picked:'+this.value\">"
            + "<option value=a>alpha<option value=b>beta<option value=c>gamma</select>"
            + "<script>console.log('script ran');"
            + "droid.log('hello ' + droid.hello('js', 7));"
            + "droid.log('secret ' + typeof droid.secret);"
            + "droid.log('storage off ' + (window.localStorage === null));"
            + "for (var i = 0; i < 2000; i++) droid.add(i, 1);"
            + "var t = performance.now();"
            + "for (var i = 0; i < 2000; i++) droid.add(i, 1);"
            + "droid.log('rtt ' + ((performance.now() - t) / 2).toFixed(1) + ' us');"
            + "try { droid.fail(); } catch (e) { droid.log('threw ' + e.message); }"
            + "</script></body></html>";

    /** The injected object: pages call it on the JavaBridge thread. */
    static final class Bridge {
        @JavascriptInterface
        public String hello(String who, int n) {
            boolean main = Looper.myLooper() == Looper.getMainLooper();
            return "hi " + who + n + " on " + Thread.currentThread().getName()
                    + (main ? " main" : " background");
        }

        @JavascriptInterface
        public double add(double a, double b) {
            return a + b;
        }

        @JavascriptInterface
        public void log(String s) {
            Log.d(TAG, "bridge " + s);
        }

        @JavascriptInterface
        public void fail() {
            throw new IllegalStateException("boom");
        }

        /** Not annotated: pages must not see it. */
        public String secret() {
            return "leaked";
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final String server = System.getProperty("webtest.server");
        final boolean blocked = "blocked".equals(System.getProperty("webtest.mode"));
        if (server != null) {
            CookieManager cookies = CookieManager.getInstance();
            cookies.setCookie(server, "exp=1; Expires=Wed, 21 Oct 2037 07:28:00 GMT");
            cookies.setCookie(server, "old=1; Expires=Thu, 01 Jan 1970 00:00:00 GMT");
            Log.d(TAG, "cookie " + cookies.getCookie(server));
        }
        final WebView web = new WebView(this);
        setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.addJavascriptInterface(new Bridge(), "droid");
        Log.d(TAG, "user agent " + web.getSettings().getUserAgentString());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Log.d(TAG, "override " + request.getUrl() + " main=" + request.isForMainFrame()
                        + " gesture=" + request.hasGesture());
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                boolean data = url.startsWith("data:");
                Log.d(TAG, "finished " + (data ? "data" : url)
                        + " progress=" + view.getProgress());
                if (data) {
                    view.evaluateJavascript("6*7", value -> Log.d(TAG, "js " + value));
                    if (blocked && server != null) {
                        view.loadUrl(server + "page");
                    }
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                    WebResourceError error) {
                Log.d(TAG, "error " + error.getErrorCode() + " " + request.getUrl());
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onReceivedTitle(WebView view, String title) {
                Log.d(TAG, "title " + title);
                if (title.startsWith("picked:") && server != null) {
                    view.getSettings().setDomStorageEnabled(true);
                    view.loadUrl(server + "page",
                            Collections.singletonMap("X-Droiduin-Test", "yes"));
                }
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                Log.d(TAG, "console " + message.message());
                return true;
            }
        });
        web.loadData(PAGE, "text/html", null);
        if (System.getProperty("webtest.tap") != null) {
            web.post(() -> {
                long t = SystemClock.uptimeMillis();
                web.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 10, 10, 0));
                web.dispatchTouchEvent(MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_UP, 10, 10, 0));
                Log.d(TAG, "tapped");
            });
        }
    }
}
