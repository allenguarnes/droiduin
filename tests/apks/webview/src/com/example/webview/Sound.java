package com.example.webview;

import android.app.Activity;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebView;

import java.util.Arrays;

/**
 * {@code webtest.mode=sound}: a page's sound out and in, through the app's own audio. One
 * WebView on a page of {@code https://sound.test/} (a secure context) whose client grants
 * what it is asked. Once loaded the page logs {@code sound ready}; a click on it starts a
 * 440 Hz sine (WebAudio, gain 0.5) for {@link #TONE_MS} ms ({@code sound tone playing
 * <state> <rate>}, then {@code sound tone stopped}); then the page asks for the microphone,
 * without Chromium's echo canceller, noise suppression or gain control, and reports the
 * loudest RMS an {@code AnalyserNode} saw over 2 s of it ({@code sound mic rms <value>}), or
 * why it got no microphone ({@code sound mic failed <error>}).
 *
 * <p>The page's lines start {@code sound }; the app's too.
 */
final class Sound {
    private static final String TAG = "WebTest";
    private static final int TONE_MS = 6000;

    private static final String PAGE = "<html><body style='margin:0;height:100vh;background:#fff'>"
            + "<script>"
            + "function r(s) { console.log('sound ' + s) }"
            + "var started = false;"
            + "document.body.onclick = function() {"
            + "  if (started) return; started = true;"
            + "  var ctx = new AudioContext(), o = ctx.createOscillator(), g = ctx.createGain();"
            + "  o.frequency.value = 440; g.gain.value = 0.5;"
            + "  o.connect(g); g.connect(ctx.destination); o.start();"
            + "  ctx.resume().then(function() { r('tone playing ' + ctx.state + ' ' + ctx.sampleRate) });"
            + "  setTimeout(function() { o.stop(); ctx.close(); r('tone stopped'); listen() }, " + TONE_MS + ");"
            + "};"
            + "function listen() {"
            + "  navigator.mediaDevices.getUserMedia({audio: {echoCancellation: false,"
            + "      noiseSuppression: false, autoGainControl: false}}).then(function(s) {"
            + "    var ctx = new AudioContext(), an = ctx.createAnalyser();"
            + "    an.fftSize = 2048; ctx.createMediaStreamSource(s).connect(an);"
            + "    var buf = new Float32Array(an.fftSize), loudest = 0, n = 0;"
            + "    var t = setInterval(function() {"
            + "      an.getFloatTimeDomainData(buf);"
            + "      var sum = 0; for (var i = 0; i < buf.length; i++) sum += buf[i] * buf[i];"
            + "      loudest = Math.max(loudest, Math.sqrt(sum / buf.length));"
            + "      if (++n < 20) return;"
            + "      clearInterval(t); s.getTracks().forEach(function(t) { t.stop() }); ctx.close();"
            + "      r('mic rms ' + loudest.toFixed(3));"
            + "    }, 100);"
            + "  }, function(e) { r('mic failed ' + e.name) });"
            + "}"
            + "r('ready');"
            + "</script></body></html>";

    private final Activity activity;

    Sound(Activity activity) {
        this.activity = activity;
    }

    void start() {
        WebView web = new WebView(activity);
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (m.message().startsWith("sound ")) {
                    Log.d(TAG, m.message());
                }
                return true;
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                Log.d(TAG, "sound request " + Arrays.toString(request.getResources()));
                request.grant(request.getResources());
            }
        });
        activity.setContentView(web);
        web.loadDataWithBaseURL("https://sound.test/", PAGE, "text/html", "UTF-8", null);
    }
}
