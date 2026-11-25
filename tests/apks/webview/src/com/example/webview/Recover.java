package com.example.webview;

import android.app.Activity;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * {@code webtest.mode=recover}: the app stays responsive while the helper hangs, and its
 * WebView recovers once the helper dies (tests/framework/webview.sh stops and kills it).
 *
 * <p>A short-lived thread starts the helper (through {@code CookieManager}) and ends; 2 s
 * later a 100 px tall native button (green) sits above a WebView whose page has a red box at
 * its top left. Once the page finished, {@code recover ready}. A click on the button then
 * floods the WebView with requests on the main thread (5000 scripts, about 1 MB, more than a
 * socket buffer holds) and logs {@code recover clicked <ms>}; a background thread's
 * {@code getCookie} follows ({@code recover cookie background <ms>}), then the main thread's
 * ({@code recover cookie main <ms>}). The client logs {@code recover gone crash=<didCrash>} and
 * lets the framework recover; every finished load logs {@code recover finished <n>}.
 */
final class Recover {
    private static final String TAG = "WebTest";
    private static final String PAGE = "<html><body style='margin:0;background:#fff'>"
            + "<div style='width:100px;height:100px;background:#f00'></div></body></html>";

    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int finished;

    Recover(Activity activity) {
        this.activity = activity;
    }

    void start() {
        Thread starter = new Thread(() -> {
            CookieManager.getInstance().setCookie("http://127.0.0.1/", "recover=1");
            Log.d(TAG, "recover helper started off the main thread");
        }, "recover-starter");
        starter.start();
        // The starting thread is gone well before the page shows.
        handler.postDelayed(this::show, 2000);
    }

    private void show() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        TextView button = new TextView(activity);
        button.setText("flood");
        button.setGravity(Gravity.CENTER);
        button.setBackgroundColor(Color.GREEN);
        layout.addView(button, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 100));
        final WebView web = new WebView(activity);
        layout.addView(web, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        activity.setContentView(layout);
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                finished++;
                Log.d(TAG, "recover finished " + finished);
                if (finished == 1) {
                    Log.d(TAG, "recover ready");
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                Log.d(TAG, "recover gone crash=" + detail.didCrash());
                return false;
            }
        });
        button.setOnClickListener(v -> {
            long started = SystemClock.uptimeMillis();
            StringBuilder script = new StringBuilder("void 0;");
            while (script.length() < 200) {
                script.append(" /* padding */");
            }
            for (int i = 0; i < 5000; i++) {
                web.evaluateJavascript(script.toString(), null);
            }
            web.getUrl();
            web.getTitle();
            web.canGoBack();
            Log.d(TAG, "recover clicked " + (SystemClock.uptimeMillis() - started));
            new Thread(() -> {
                long t = SystemClock.uptimeMillis();
                CookieManager.getInstance().getCookie("http://127.0.0.1/");
                Log.d(TAG, "recover cookie background " + (SystemClock.uptimeMillis() - t));
                handler.post(() -> {
                    long m = SystemClock.uptimeMillis();
                    CookieManager.getInstance().getCookie("http://127.0.0.1/");
                    Log.d(TAG, "recover cookie main " + (SystemClock.uptimeMillis() - m));
                });
            }, "recover-cookies").start();
        });
        web.loadData(PAGE, "text/html", null);
    }
}
