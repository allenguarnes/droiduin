package com.example.webview;

import android.app.Activity;
import android.util.Log;
import android.webkit.CookieManager;

/**
 * {@code webtest.mode=cookies}: {@code CookieManager} calls apply in call order, each seen by
 * the next, while the helper is still starting (tests/framework/webview.sh starts it late).
 *
 * <p>On the main thread, before any WebView: 20 {@code setCookie}/{@code getCookie} pairs,
 * the first of which starts the helper ({@code cookies pairs <seen>/20}); then
 * {@code removeAllCookies(null)} and {@code hasCookies} ({@code cookies removed has=false}),
 * {@code setCookie} and {@code hasCookies} ({@code cookies set has=true}), {@code flush} and
 * {@code removeAllCookies} with a callback, which runs after the removal
 * ({@code cookies callback true has=false}); then the activity finishes.
 */
final class Cookies {
    private static final String TAG = "WebTest";
    private static final String URL = "http://127.0.0.1/";

    private final Activity activity;

    Cookies(Activity activity) {
        this.activity = activity;
    }

    void start() {
        CookieManager cookies = CookieManager.getInstance();
        int seen = 0;
        for (int i = 0; i < 20; i++) {
            cookies.setCookie(URL, "k" + i + "=" + i);
            String all = cookies.getCookie(URL);
            if (all != null && (" " + all + ";").contains(" k" + i + "=" + i + ";")) {
                seen++;
            }
        }
        Log.d(TAG, "cookies pairs " + seen + "/20");
        cookies.removeAllCookies(null);
        Log.d(TAG, "cookies removed has=" + cookies.hasCookies());
        cookies.setCookie(URL, "again=1");
        Log.d(TAG, "cookies set has=" + cookies.hasCookies());
        // As apps pass them (Roblox: "www.roblox.com/"): no scheme means http.
        cookies.setCookie("127.0.0.1/", "bare=1",
                set -> Log.d(TAG, "cookies bare callback " + set));
        Log.d(TAG, "cookies bare get=" + cookies.getCookie("127.0.0.1"));
        cookies.flush();
        cookies.removeAllCookies(any -> {
            Log.d(TAG, "cookies callback " + any + " has=" + cookies.hasCookies());
            activity.finish();
        });
    }
}
