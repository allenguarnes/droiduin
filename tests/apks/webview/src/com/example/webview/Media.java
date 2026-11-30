package com.example.webview;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.LinearLayout;

import java.util.Arrays;

/**
 * {@code webtest.mode=media}: pages asking for the camera and the microphone
 * ({@code getUserMedia}). Two WebViews, one above the other, each on a page of
 * {@code https://media.test/} (a secure context):
 *
 * <ul>
 * <li>The top one's {@link WebChromeClient} grants what it is asked, logging each request
 * ({@code media request <origin> <resources>}). Its page asks for the camera and shows the
 * stream in a 640x360 {@code <video>} at its top left, logs the track and, once the video
 * shows a picture that is not black, {@code media video shows}; then asks for the microphone
 * ({@code media audio ...}), stops both and logs {@code media stopped}. Then it asks for the
 * camera once more: the app holds that request, and its page navigates away, which withdraws
 * it ({@code media canceled}, the client's {@code onPermissionRequestCanceled}).
 * <li>The bottom one's client does not override {@code onPermissionRequest}, so it is denied:
 * its page logs the error of a camera and of a microphone request ({@code media denied}).
 * </ul>
 *
 * <p>The page's lines start {@code media }; the app's too.
 */
final class Media {
    private static final String TAG = "WebTest";

    private static final String PAGE = "<html><body style='margin:0;background:#fff'>"
            + "<video id=v autoplay muted playsinline"
            + " style='display:block;width:640px;height:360px;object-fit:fill;background:#fff'>"
            + "</video><canvas id=c width=64 height=36 style=display:none></canvas><script>"
            + "function r(s) { console.log('media ' + s) }"
            + "var v = document.getElementById('v');"
            + "function shows(done) {"
            + "  var g = document.getElementById('c').getContext('2d');"
            + "  (function poll() {"
            + "    if (v.readyState >= 2) { g.drawImage(v, 0, 0, 64, 36);"
            + "      var p = g.getImageData(32, 18, 1, 1).data;"
            + "      if (p[0] + p[1] + p[2] > 60) { done('rgb(' + p[0] + ',' + p[1] + ',' + p[2] + ')'); return } }"
            + "    setTimeout(poll, 100) })() }"
            + "function fail(what) { return function(e) { r(what + ' failed ' + e.name + ': ' + e.message) } }"
            + "var stream;"
            + "navigator.mediaDevices.getUserMedia({video: true}).then(function(s) {"
            + "  stream = s; var t = s.getVideoTracks()[0], st = t.getSettings();"
            + "  r('video track ' + t.readyState + ' ' + st.width + 'x' + st.height);"
            + "  v.srcObject = s;"
            + "  shows(function(c) { r('video shows center ' + c) });"
            + "}, fail('video'));"
            // The app says when it has looked at the video (evaluateJavascript).
            + "function next() {"
            + "  navigator.mediaDevices.getUserMedia({audio: true}).then(function(s) {"
            + "    var t = s.getAudioTracks()[0];"
            + "    r('audio track ' + t.readyState + ' enabled=' + t.enabled);"
            + "    s.getTracks().concat(stream.getTracks()).forEach(function(t) { t.stop() });"
            + "    v.srcObject = null;"
            + "    r('stopped');"
            + "    setTimeout(function() {"
            + "      navigator.mediaDevices.getUserMedia({video: true}).then(function() { r('held answered') },"
            + "        function(e) { r('held ' + e.name) });"
            + "    }, 2000);"
            + "  }, fail('audio'));"
            + "}"
            + "</script></body></html>";

    private static final String DENIED = "<html><body><script>"
            + "function r(s) { console.log('media ' + s) }"
            + "function ask(what, c) { return navigator.mediaDevices.getUserMedia(c).then("
            + "  function() { r('denied ' + what + ' granted?!') },"
            + "  function(e) { r('denied ' + what + ' ' + e.name) }) }"
            + "ask('video', {video: true}).then(function() { return ask('audio', {audio: true}) });"
            + "</script></body></html>";

    private final Activity activity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int requests;

    Media(Activity activity) {
        this.activity = activity;
    }

    private static void log(String line) {
        Log.d(TAG, "media " + line);
    }

    /** Logs the page's console lines that start {@code media }. */
    private static class Console extends WebChromeClient {
        @Override
        public boolean onConsoleMessage(ConsoleMessage m) {
            if (m.message().startsWith("media ")) {
                Log.d(TAG, m.message());
            }
            return true;
        }
    }

    void start() {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        final WebView web = new WebView(activity);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.setWebChromeClient(new Console() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                super.onConsoleMessage(m);
                if (m.message().startsWith("media video shows")) {
                    // Long enough for the test to look at the picture.
                    main.postDelayed(() -> web.evaluateJavascript("next()", null), 3000);
                }
                if (m.message().startsWith("media held")) {
                    log("held request settled: " + m.message());
                }
                return true;
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                requests++;
                log("request " + request.getOrigin() + " "
                        + Arrays.toString(request.getResources()) + " on main="
                        + (Looper.myLooper() == Looper.getMainLooper()));
                if (requests == 3) {
                    // Held: the page navigates away instead.
                    web.loadDataWithBaseURL("https://media.test/", "<p>away</p>", "text/html",
                            "UTF-8", null);
                    return;
                }
                request.grant(request.getResources());
                try {
                    request.deny();
                    log("answered twice?!");
                } catch (IllegalStateException e) {
                    log("second answer refused");
                }
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                log("canceled " + Arrays.toString(request.getResources()));
            }
        });
        column.addView(web, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        WebView denied = new WebView(activity);
        denied.getSettings().setJavaScriptEnabled(true);
        denied.setWebChromeClient(new Console());
        column.addView(denied, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        activity.setContentView(column);
        web.loadDataWithBaseURL("https://media.test/", PAGE, "text/html", "UTF-8", null);
        denied.loadDataWithBaseURL("https://media.test/", DENIED, "text/html", "UTF-8", null);
    }
}
