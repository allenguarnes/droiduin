package com.example.webview;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * A WebView filling the window, showing a page with a red 100x100 px box at its top-left, a
 * link at y 120 and a text input at y 200 (CSS px). Logs (tag {@code WebTest}) the page
 * finishing, {@code 6*7} evaluated after it, titles (typing into the input sets the title to
 * {@code typed:<value>}), overridden navigations (all are cancelled) and errors. With the
 * system property {@code webtest.tap} set, the app taps its own WebView once it is laid out
 * (the placeholder check without a compositor).
 */
public class MainActivity extends Activity {
    private static final String TAG = "WebTest";
    private static final String PAGE = "<html><head><title>loaded</title><style>"
            + "body{margin:0;background:#fff}"
            + "#red{position:absolute;left:0;top:0;width:100px;height:100px;background:#f00}"
            + "#link{position:absolute;left:0;top:120px;font-size:30px;line-height:40px}"
            + "#in{position:absolute;left:0;top:200px;width:300px;height:40px;font-size:24px}"
            + "</style></head><body><div id=red></div>"
            + "<a id=link href=\"https://example.invalid/next\">next page</a>"
            + "<input id=in oninput=\"document.title='typed:'+this.value\">"
            + "<script>console.log('script ran')</script></body></html>";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final WebView web = new WebView(this);
        setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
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
                Log.d(TAG, "finished " + (url.startsWith("data:") ? "data" : url)
                        + " progress=" + view.getProgress());
                view.evaluateJavascript("6*7", value -> Log.d(TAG, "js " + value));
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
