package com.example.webview;

import android.app.Activity;
import android.os.SystemClock;
import android.util.Log;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * {@code webtest.mode=bench} (tests/bench/webview.sh): a WebView filling the window, with
 * JavaScript on, loads {@code webtest.url} and logs {@code bench loaded <ms>} from loadUrl to
 * the first onPageFinished (the helper's start included). The page measures the rest itself.
 */
final class Bench {
    private final Activity mActivity;

    Bench(Activity activity) {
        mActivity = activity;
    }

    void start() {
        WebView web = new WebView(mActivity);
        mActivity.setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        final long start = SystemClock.uptimeMillis();
        web.setWebViewClient(new WebViewClient() {
            private boolean mLoaded;

            @Override
            public void onPageFinished(WebView view, String url) {
                if (!mLoaded) {
                    mLoaded = true;
                    Log.d("WebTest", "bench loaded " + (SystemClock.uptimeMillis() - start));
                }
            }
        });
        web.loadUrl(System.getProperty("webtest.url"));
    }
}
