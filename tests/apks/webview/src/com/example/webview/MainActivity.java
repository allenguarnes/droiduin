package com.example.webview;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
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
 * <p>System properties: {@code webtest.tap} taps the WebView beside, then on, the
 * placeholder's text once it is laid out (the placeholder check without a compositor). {@code webtest.server} (a local http URL) sets two
 * cookies with {@code Expires} before any WebView exists and logs what {@code getCookie}
 * returns; once an option is picked, DOM storage is turned on and the server's {@code page}
 * loads with an extra header. {@code webtest.mode=blocked} loads the server's page right after
 * the first page instead, once a WebSocket to the server, opened by an app page at a file: URL,
 * closed (the run without a renderer sandbox, which must refuse both), logging the
 * close code.
 *
 * <p>{@code webtest.mode=checks} ({@link Checks}) shows two WebViews, one above the other,
 * each with its own injected object, for bridge isolation, the cursor and the DevTools-based
 * features. {@code webtest.mode=sweep} ({@link Sweep}) walks one WebView through find in page,
 * dialogs, storage, messages, zoom, hit testing, {@code postUrl}, history, authentication and
 * certificate errors. {@code webtest.mode=recover} ({@link Recover}) checks responsiveness
 * with a hung helper and the recovery from a dead one. {@code webtest.mode=identity}
 * ({@link Identity}) reports what a page sees of the WebView and reads an HttpOnly cookie
 * back through {@code CookieManager}. {@code webtest.mode=signin} ({@link SignIn}) walks a
 * sign-in flow across two sites: a new window, a cross-site POST redirect setting a cookie,
 * credential API probes, a cross-site frame and an unknown scheme. {@code webtest.mode=cookies}
 * ({@link Cookies}) checks that {@code CookieManager} calls apply in call order.
 * {@code webtest.mode=intercept} ({@link Intercept}) serves pages through
 * {@code shouldInterceptRequest}.
 * {@code webtest.mode=restart} ({@link Restart}) ends the main process and starts it again.
 * {@code webtest.mode=scripts} ({@link Scripts}) turns JavaScript on and off on a live WebView.
 * {@code webtest.mode=look} ({@link Look}) reports how an unstyled page looks.
 * {@code webtest.mode=taps} ({@link Taps}) shows a canvas game that needs a touchscreen.
 * {@code webtest.mode=media} ({@link Media}) asks for the camera and the microphone.
 * {@code webtest.mode=bench} ({@link Bench}) times a page load and a scroll for the benchmarks.
 * {@code webtest.mode=sound} ({@link Sound}) plays a tone and measures the microphone.
 * {@code webtest.mode=gpu} ({@link Gpu}) draws with WebGL and reports what the page gets.
 * {@code webtest.mode=popups} ({@link Popups}) checks native CEF popups.
 *
 * <p>{@code webtest.mode=scroll} shows a 20000 px tall page filling the window; 2 s after its
 * first scroll it logs where it rests ({@code scroll rest <scrollY>}), so a touchpad swipe's
 * fling shows as a rest further than the fingers moved. With {@code webtest.stall=<ms>} the
 * main thread sleeps that long on the swipe's first move ({@code scroll stalled}), so the rest
 * of the swipe and the lift reach the app late, at once, as behind a busy main thread.
 *
 * <p>{@code webtest.mode=repaint} shows {@link #REPAINT} instead: three 100x100 boxes (top-left,
 * at (400, 300), bottom-right) over a full-window background. On load the page repaints one
 * box per animation frame, 180 times, so consecutive frames change different rectangles; the
 * last colors are blue, yellow and cyan. It then logs {@code repaint burst done}. A click
 * starts the timed run: {@value #PERF_FRAMES} script changes of the whole background, each
 * sent after the previous change was drawn, then one {@code perf} line (sizes, frames, the
 * script change to {@code onDraw} latency, and the main and render threads' CPU time per
 * frame from {@code /proc/.../schedstat}).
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
            // Typing also loads a hidden frame, as a third-party script's iframe does: a
            // subframe's http(s) load never reaches shouldOverrideUrlLoading.
            + "<iframe id=f style=display:none></iframe>"
            + "<input id=in oninput=\"document.title='typed:'+this.value;"
            + "document.getElementById('f').src='https://example.invalid/frame'\">"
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

    private static final int PERF_FRAMES = 240;
    private static final String REPAINT = "<html><head><title>repaint</title><style>"
            + "body{margin:0}"
            + "#bg{position:fixed;left:0;top:0;right:0;bottom:0;background:#fff}"
            + ".b{position:fixed;width:100px;height:100px;background:#000}"
            + "#b0{left:0;top:0}#b1{left:400px;top:300px}#b2{right:0;bottom:0}"
            + "</style></head><body onclick=\"document.title='go'\"><div id=bg></div>"
            + "<div class=b id=b0></div><div class=b id=b1></div><div class=b id=b2></div>"
            + "<script>var C=['#f00','#0f0','#00f','#ff0','#0ff','#f0f','#800'];"
            + "function step(i,full){"
            + "document.getElementById('b'+(i%3)).style.background=C[i%7];"
            + "if(full)document.getElementById('bg').style.background=i%2?'#eee':'#ddd';}"
            + "var n=0;function burst(){step(n,false);n++;"
            + "if(n<180)requestAnimationFrame(burst);"
            + "else requestAnimationFrame(function(){console.log('repaint burst done')});}"
            + "requestAnimationFrame(burst);"
            + "</script></body></html>";

    /** A WebView that tells {@link #onDrawn} when it draws. */
    static final class TimedWebView extends WebView {
        Runnable onDrawn;
        int draws;

        TimedWebView(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            draws++;
            Runnable r = onDrawn;
            if (r != null) {
                onDrawn = null;
                r.run();
            }
        }
    }

    /** The timed run (see the class comment). */
    static final class Perf {
        final TimedWebView web;
        final long[] latency = new long[PERF_FRAMES];
        int step;
        long sent;
        long mainCpu;
        long renderCpu;
        int draws;

        Perf(TimedWebView web) {
            this.web = web;
        }

        void start() {
            mainCpu = cpu("thread-self");
            renderCpu = renderCpu();
            draws = web.draws;
            next();
        }

        void next() {
            if (step > 0) {
                latency[step - 1] = System.nanoTime() - sent;
            }
            if (step == PERF_FRAMES) {
                report();
                return;
            }
            web.onDrawn = this::next;
            sent = System.nanoTime();
            web.evaluateJavascript("step(" + step + ",true)", null);
            step++;
        }

        void report() {
            long main = cpu("thread-self") - mainCpu;
            long render = renderCpu() - renderCpu;
            int frames = web.draws - draws;
            long[] l = latency.clone();
            Arrays.sort(l);
            Log.d(TAG, "perf " + web.getWidth() + "x" + web.getHeight() + " frames=" + frames
                    + " latency median=" + us(l[l.length / 2]) + " p95="
                    + us(l[l.length * 95 / 100]) + " us; cpu per frame main=" + us(main / frames)
                    + " render=" + (render < 0 ? "n/a" : us(render / frames)) + " us");
        }

        static long us(long ns) {
            return ns / 1000;
        }

        /** CPU time (ns) of the render thread, or -1 if there is none. */
        static long renderCpu() {
            File[] tasks = new File("/proc/self/task").listFiles();
            if (tasks != null) {
                for (File t : tasks) {
                    try {
                        String comm = new String(Files.readAllBytes(new File(t, "comm").toPath()));
                        if (comm.trim().equals("droiduin-render")) {
                            return cpu("self/task/" + t.getName());
                        }
                    } catch (java.io.IOException e) {
                        // The thread ended.
                    }
                }
            }
            return -1;
        }

        /** CPU time (ns) of the thread at /proc/{@code path}. */
        static long cpu(String path) {
            try {
                String s = new String(Files.readAllBytes(new File("/proc/" + path + "/schedstat")
                        .toPath()));
                return Long.parseLong(s.substring(0, s.indexOf(' ')));
            } catch (java.io.IOException | RuntimeException e) {
                return -1;
            }
        }
    }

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
        if ("repaint".equals(System.getProperty("webtest.mode"))) {
            repaint();
            return;
        }
        if ("gpu".equals(System.getProperty("webtest.mode"))) {
            new Gpu(this).start();
            return;
        }
        if ("bench".equals(System.getProperty("webtest.mode"))) {
            new Bench(this).start();
            return;
        }
        if ("scroll".equals(System.getProperty("webtest.mode"))) {
            scroll();
            return;
        }
        if ("wrap".equals(System.getProperty("webtest.mode"))) {
            wrap(server);
            return;
        }
        if ("checks".equals(System.getProperty("webtest.mode"))) {
            new Checks(this, server).start();
            return;
        }
        if ("scripts".equals(System.getProperty("webtest.mode"))) {
            new Scripts(this).start();
            return;
        }
        if ("intercept".equals(System.getProperty("webtest.mode"))) {
            new Intercept(this, server).start();
            return;
        }
        if ("cookies".equals(System.getProperty("webtest.mode"))) {
            new Cookies(this).start();
            return;
        }
        if ("restart".equals(System.getProperty("webtest.mode"))) {
            new Restart(this).start();
            return;
        }
        if ("recover".equals(System.getProperty("webtest.mode"))) {
            new Recover(this).start();
            return;
        }
        if ("sweep".equals(System.getProperty("webtest.mode"))) {
            new Sweep(this, server, System.getProperty("webtest.tls")).start();
            return;
        }
        if ("identity".equals(System.getProperty("webtest.mode"))) {
            new Identity(this, System.getProperty("webtest.tls")).start();
            return;
        }
        if ("look".equals(System.getProperty("webtest.mode"))) {
            new Look(this).start();
            return;
        }
        if ("taps".equals(System.getProperty("webtest.mode"))) {
            new Taps(this).start();
            return;
        }
        if ("media".equals(System.getProperty("webtest.mode"))) {
            new Media(this).start();
            return;
        }
        if ("sound".equals(System.getProperty("webtest.mode"))) {
            new Sound(this).start();
            return;
        }
        if ("listeners".equals(System.getProperty("webtest.mode"))) {
            new Listeners(this, server).start();
            return;
        }
        if ("signin".equals(System.getProperty("webtest.mode"))) {
            new SignIn(this, System.getProperty("webtest.tls"),
                    System.getProperty("webtest.consent")).start();
            return;
        }
        if ("popups".equals(System.getProperty("webtest.mode"))) {
            new Popups(this, server).start();
            return;
        }
        if (server != null) {
            CookieManager cookies = CookieManager.getInstance();
            cookies.setCookie(server, "exp=1; Expires=Wed, 21 Oct 2037 07:28:00 GMT");
            cookies.setCookie(server, "old=1; Expires=Thu, 01 Jan 1970 00:00:00 GMT");
            // The Facebook SDK syncs cookies through the deprecated CookieSyncManager.
            android.webkit.CookieSyncManager sync =
                    android.webkit.CookieSyncManager.createInstance(this);
            sync.sync();
            Log.d(TAG, "cookie " + cookies.getCookie(server) + " sync="
                    + (sync == android.webkit.CookieSyncManager.getInstance()));
        }
        final WebView web = new WebView(this);
        setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.addJavascriptInterface(new Bridge(), "droid");
        Log.d(TAG, "user agent " + web.getSettings().getUserAgentString());
        try {
            Log.d(TAG, "support library " + SupportLib.darkening(web.getSettings()));
        } catch (ReflectiveOperationException e) {
            Log.d(TAG, "support library " + e);
        }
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
                    view.evaluateJavascript("6*7", value -> Log.d(TAG, "js " + value
                            + " contentHeight>0=" + (view.getContentHeight() > 0)));
                    print(view);
                    if (blocked && server != null) {
                        // An app page at a file: URL (Chromium lets only pages it considers
                        // local, as file: ones, reach 127.0.0.1) opens a WebSocket to the
                        // server; once it closed, the server's page loads. The base has an extra
                        // slash, as apps build them: Chromium requests it as file:///android_asset/.
                        view.loadDataWithBaseURL("file:////android_asset/ws.html", "<script>"
                                + "var w = new WebSocket('ws" + server.substring(4) + "ws');"
                                + "w.onclose = function(e) { console.log('ws closed ' + e.code) }"
                                + "</script>", "text/html", null, null);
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
                if (blocked && server != null && message.message().startsWith("ws closed")) {
                    web.loadUrl(server + "page");
                }
                return true;
            }
        });
        web.loadData(PAGE, "text/html", null);
        if (System.getProperty("webtest.tap") != null) {
            // A tap beside the placeholder's text does nothing; one on it opens the hub.
            web.post(() -> {
                tap(web, 10, 10);
                tap(web, web.getWidth() / 2f, web.getHeight() / 2f);
                Log.d(TAG, "tapped");
            });
        }
    }

    private static void tap(WebView web, float x, float y) {
        long t = SystemClock.uptimeMillis();
        web.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0));
        web.dispatchTouchEvent(MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_UP, x, y, 0));
    }

    private void repaint() {
        final TimedWebView web = new TimedWebView(this);
        setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onReceivedTitle(WebView view, String title) {
                if (title.equals("go")) {
                    new Perf(web).start();
                }
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                Log.d(TAG, message.message());
                return true;
            }
        });
        web.loadData(REPAINT, "text/html", null);
    }

    /** {@code webtest.mode=scroll}, see the class comment. */
    private void scroll() {
        WebView web = new WebView(this);
        setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onReceivedTitle(WebView view, String title) {
                Log.d(TAG, "scroll " + title);
            }
        });
        final long stall = Long.getLong("webtest.stall", 0);
        if (stall > 0) {
            web.setOnTouchListener(new View.OnTouchListener() {
                private boolean mStalled;

                @Override
                public boolean onTouch(View v, MotionEvent event) {
                    if (event.getActionMasked() == MotionEvent.ACTION_MOVE && !mStalled) {
                        mStalled = true;
                        SystemClock.sleep(stall);
                        Log.d(TAG, "scroll stalled " + stall + " ms");
                    }
                    return false;
                }
            });
        }
        web.loadData("<html><head><title>ready</title></head>"
                + "<body style='margin:0;height:20000px;background:linear-gradient(red,blue)'>"
                + "<script>addEventListener('scroll', () => setTimeout(() =>"
                + " document.title = 'rest ' + Math.round(scrollY), 2000), {once: true});"
                + "</script></body></html>", "text/html", null);
    }

    /**
     * {@code webtest.mode=wrap}: a WebView of MATCH_PARENT x WRAP_CONTENT in a vertical
     * LinearLayout in a ScrollView, below a 50 px header, with the settings of a payment form
     * in a messenger. It loads the server's {@code redirect}, which redirects to {@code tall}
     * (a 1500 px tall page), and logs {@code wrap finished <url>}. Once the view's height
     * follows the page ({@code wrap height 1500 content 1500}), the page grows to 2000 px and
     * the height must follow again; then the activity finishes ({@code wrap done}).
     */
    private void wrap(String server) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        TextView header = new TextView(this);
        header.setText("header");
        column.addView(header, new LinearLayout.LayoutParams(-1, 50));
        final WebView web = new WebView(this);
        column.addView(web, new LinearLayout.LayoutParams(-1, -2));
        scroll.addView(column, new ScrollView.LayoutParams(-1, -2));
        setContentView(scroll);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setUseWideViewPort(true);
        web.getSettings().setSupportZoom(true);
        web.getSettings().setBuiltInZoomControls(true);
        web.getSettings().setDisplayZoomControls(false);
        web.getSettings().setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "droid");
        final Handler handler = new Handler(Looper.getMainLooper());
        final int[] want = {1500};
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                Log.d(TAG, "wrap finished " + url);
                if (url.endsWith("/tall")) {
                    handler.post(new Runnable() {
                        int tries;

                        @Override
                        public void run() {
                            if (web.getHeight() != want[0] && ++tries < 100) {
                                handler.postDelayed(this, 100);
                                return;
                            }
                            Log.d(TAG, "wrap height " + web.getHeight() + " content "
                                    + web.getContentHeight());
                            if (want[0] == 1500) {
                                want[0] = 2000;
                                tries = 0;
                                web.evaluateJavascript(
                                        "document.getElementById('t').style.height='2000px'",
                                        null);
                                handler.postDelayed(this, 100);
                            } else {
                                Log.d(TAG, "wrap done");
                                finish();
                            }
                        }
                    });
                }
            }
        });
        web.loadUrl(server + "redirect");
        // A WebView destroyed before its browser exists (the helper creates browsers
        // asynchronously): closing it must not crash the helper.
        WebView gone = new WebView(this);
        gone.loadUrl(server + "tall");
        gone.destroy();
    }

    /**
     * {@code webtest.mode=checks}: WebView A (top half) shows a data page with an input at
     * y 0..40 and a link at y 60..100 (CSS px) and gets object {@code a}; WebView B (bottom
     * half) loads the server's {@code b} page and gets object {@code b}. Each page logs which
     * of the two objects it sees ({@code bridge A sees a=object b=undefined}). B's page also
     * opens a WebSocket to the server (it must connect: renderers are sandboxed here).
     *
     * <p>Once B's page is clicked (after the cursor checks: {@code pauseTimers} freezes A
     * too), B runs the checks one after another, each logging one
     * {@code devtools} line: a live default font size (the body's computed size), the HTTP
     * cache (two fetches of a cacheable resource, {@code clearCache}, a third fetch: the
     * server counts them), {@code onPause}/{@code onResume} (the page's visibility changes),
     * {@code pauseTimers}/{@code resumeTimers} (the page's 50 ms interval stops, then runs
     * again) and {@code clearHistory} ({@code history.length} after a second page). Then
     * {@code checks done}.
     */
    static final class Checks {
        private static final String PAGE_A = "<html><body style=margin:0>"
                + "<input style=position:absolute;left:0;top:0;width:300px;height:40px>"
                + "<a href=#x style=position:absolute;left:0;top:60px;font-size:30px;"
                + "line-height:40px>link</a>"
                + "<script>a.log('A sees a=' + typeof window.a + ' b=' + typeof window.b)"
                + "</script></body></html>";

        private final MainActivity activity;
        private final String server;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private WebView b;
        private int ticks;
        private boolean started;
        private final StringBuilder visibility = new StringBuilder();

        Checks(MainActivity activity, String server) {
            this.activity = activity;
            this.server = server;
        }

        void start() {
            LinearLayout column = new LinearLayout(activity);
            column.setOrientation(LinearLayout.VERTICAL);
            WebView a = new WebView(activity);
            b = new WebView(activity);
            column.addView(a, new LinearLayout.LayoutParams(-1, 0, 1));
            column.addView(b, new LinearLayout.LayoutParams(-1, 0, 1));
            activity.setContentView(column);
            for (WebView v : new WebView[] {a, b}) {
                v.getSettings().setJavaScriptEnabled(true);
            }
            a.addJavascriptInterface(new Bridge(), "a");
            b.addJavascriptInterface(new Bridge(), "b");
            b.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageFinished(WebView view, String url) {
                    if (url.endsWith("/b2")) {
                        history();
                    }
                }
            });
            b.setWebChromeClient(new WebChromeClient() {
                @Override
                public boolean onConsoleMessage(ConsoleMessage message) {
                    String m = message.message();
                    if (m.equals("tick")) {
                        ticks++;
                    } else if (m.equals("go") && !started) {
                        started = true;
                        fontSize();
                    } else if (m.startsWith("visibility ")) {
                        visibility.append(m.substring(11)).append(' ');
                    } else if (m.startsWith("fetched ")) {
                        fetched(m);
                    }
                    return true;
                }
            });
            a.loadData(PAGE_A, "text/html", null);
            b.loadUrl(server + "b");
        }

        private void evaluate(String script, String label) {
            b.evaluateJavascript(script, v -> Log.d(TAG, "devtools " + label + " " + v));
        }

        private void later(long ms, Runnable r) {
            handler.postDelayed(r, ms);
        }

        private void fontSize() {
            b.getSettings().setDefaultFontSize(31);
            later(300, () -> {
                evaluate("getComputedStyle(document.body).fontSize", "font");
                cache();
            });
        }

        private void cache() {
            b.evaluateJavascript("fetch('/cached').then(r => r.text()).then(t => fetch('/cached')"
                    + ".then(r => r.text()).then(u => console.log('fetched ' + t + ' ' + u)))",
                    null);
        }

        private void fetched(String m) {
            if (m.split(" ").length == 3) {
                Log.d(TAG, "devtools cache before " + m.substring(8));
                b.clearCache(true);
                later(300, () -> b.evaluateJavascript("fetch('/cached').then(r => r.text())"
                        + ".then(t => console.log('fetched ' + t))", null));
            } else {
                Log.d(TAG, "devtools cache after " + m.substring(8));
                lifecycle();
            }
        }

        private void lifecycle() {
            b.onPause();
            later(500, () -> {
                b.onResume();
                later(500, () -> {
                    Log.d(TAG, "devtools visibility " + visibility.toString().trim());
                    timers();
                });
            });
        }

        private void timers() {
            b.pauseTimers();
            later(200, () -> {
                int before = ticks;
                later(800, () -> {
                    int paused = ticks - before;
                    b.resumeTimers();
                    later(600, () -> {
                        Log.d(TAG, "devtools timers paused=" + paused + " resumed="
                                + (ticks - before - paused > 0));
                        b.loadUrl(server + "b2");
                    });
                });
            });
        }

        private void history() {
            b.evaluateJavascript("history.length", before -> {
                b.clearHistory();
                later(300, () -> b.evaluateJavascript("history.length", after -> {
                    Log.d(TAG, "devtools history " + before + " -> " + after);
                    Log.d(TAG, "checks done");
                }));
            });
        }
    }
    /**
     * Prints the page through its print adapter into a file (A4, no margins) and logs the
     * PDF's pages and first MediaBox.
     */
    private void print(WebView view) {
        File file = new File(getCacheDir(), "page.pdf");
        android.print.PrintToFile.print(view.createPrintDocumentAdapter("page"), file, error -> {
            if (error != null) {
                Log.d(TAG, "print failed " + error);
                return;
            }
            try {
                String pdf = new String(Files.readAllBytes(file.toPath()), "ISO-8859-1");
                java.util.regex.Matcher box = java.util.regex.Pattern
                        .compile("/MediaBox \\[([^]]*)\\]").matcher(pdf);
                Log.d(TAG, "print magic=" + pdf.startsWith("%PDF-")
                        + " pages=" + (pdf.split("/Type /Page[^s]", -1).length - 1)
                        + " box=" + (box.find() ? box.group(1) : null));
            } catch (java.io.IOException e) {
                Log.d(TAG, "print read " + e);
            }
        });
    }
}
