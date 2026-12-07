package com.example.webview;

import android.app.Activity;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebView;

/**
 * {@code webtest.mode=taps}: an H5 game's canvas, which must see a touchscreen as on a phone.
 * A WebView fills the window with a page that is one canvas whose input is set up as Cocos
 * Creator 2's input manager sets it up (Lazada's in-app games): under a mobile user agent it
 * ignores mouse events, and it listens for touches only when
 * {@code document.documentElement.ontouchstart} exists. The page logs (console lines
 * starting {@code taps}) what pages detect of the device ({@code detect}: touch events,
 * {@code navigator.maxTouchPoints}, the {@code pointer} and {@code hover} media features),
 * {@code ready}, {@code tap <x>,<y>} for each touch the engine gets (touchend), and
 * {@code pointer <type>} for each pointerdown in the page.
 */
final class Taps {
    private static final String TAG = "WebTest";

    private static final String PAGE = "<html><head><meta name=viewport"
            + " content='width=device-width,initial-scale=1,user-scalable=no'></head>"
            + "<body style='margin:0;overflow:hidden'>"
            + "<canvas id=c style='display:block;width:100vw;height:100vh;background:#204080'>"
            + "</canvas><script>"
            + "function r(s) { console.log('taps ' + s) }"
            + "function q(m) { return matchMedia(m).matches }"
            + "var root = document.documentElement;"
            + "r('detect touch=' + (root.ontouchstart !== undefined)"
            + "  + ' maxTouchPoints=' + navigator.maxTouchPoints"
            + "  + ' coarse=' + q('(pointer: coarse)') + ' anyCoarse=' + q('(any-pointer: coarse)')"
            + "  + ' hoverNone=' + q('(hover: none)') + ' anyHoverNone=' + q('(any-hover: none)'));"
            // Cocos Creator 2 (CCInputManager.registerSystemEvent, sys.capabilities).
            + "var c = document.getElementById('c');"
            + "var mobile = /mobile|android|iphone|ipad/.test(navigator.userAgent.toLowerCase());"
            + "if (root.ontouchstart !== undefined) {"
            + "  c.addEventListener('touchstart', function(e) { e.preventDefault() }, false);"
            + "  c.addEventListener('touchend', function(e) { e.preventDefault();"
            + "    var t = e.changedTouches[0];"
            + "    r('tap ' + Math.round(t.clientX) + ',' + Math.round(t.clientY)) }, false) }"
            + "if (!mobile) {"
            + "  c.addEventListener('mouseup', function(e) {"
            + "    r('tap ' + Math.round(e.clientX) + ',' + Math.round(e.clientY)) }, false) }"
            + "addEventListener('pointerdown', function(e) { r('pointer ' + e.pointerType) });"
            + "(function wait() { if (innerWidth > 100) r('ready'); else setTimeout(wait, 50) })();"
            + "</script></body></html>";

    private final Activity activity;

    Taps(Activity activity) {
        this.activity = activity;
    }

    void start() {
        WebView web = new WebView(activity);
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (m.message().startsWith("taps ")) {
                    Log.d(TAG, m.message());
                }
                return true;
            }
        });
        activity.setContentView(web);
        web.loadDataWithBaseURL("https://taps.example/", PAGE, "text/html", "UTF-8", null);
    }
}
