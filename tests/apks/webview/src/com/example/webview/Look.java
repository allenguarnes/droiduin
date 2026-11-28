package com.example.webview;

import android.app.Activity;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.Log;
import android.view.ContextThemeWrapper;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.LinearLayout;

/**
 * {@code webtest.mode=look}: how a page without styles of its own looks, as in Android's
 * WebView with its default settings. Two WebViews, one above the other:
 *
 * <ul>
 * <li>The top one (the app's light theme, the rest of the window) loads {@link #PAGE}, without
 * a viewport tag: unstyled text in each generic family, a default-size paragraph, a
 * {@code <pre>}, bold text, and enough of it to scroll. The page logs (console lines starting
 * {@code look}) each family's computed {@code font-family} and {@code font-size} and the CSS
 * width of {@link #SAMPLE} in it, {@code devicePixelRatio}, the viewport and how much of its
 * width a scrollbar takes, the background, and {@code prefers-color-scheme}. Before it, the
 * app logs the widths Android's own text measures for the sample in Roboto (16 px, bold too)
 * and Droid Sans Mono (13 px), the WebView's default settings, and the default user agent.
 * <li>The bottom one, 100 dp tall, has a dark theme ({@code Theme.DeviceDefault},
 * {@code isLightTheme} false) and algorithmic darkening allowed: its page logs
 * {@code look dark scheme} with whether it matches {@code prefers-color-scheme: dark}, and
 * its white page is drawn dark.
 * </ul>
 */
final class Look {
    private static final String TAG = "WebTest";
    static final String SAMPLE = "The quick brown fox jumps over the lazy dog 0123456789";

    /** The page; {@code m(family)} measures {@link #SAMPLE} in {@code family}. */
    private static final String PAGE = "<html><head><title>look</title></head><body>"
            + "<p id=standard>" + SAMPLE + "</p>"
            + "<p id=sans style='font-family:sans-serif'>" + SAMPLE + "</p>"
            + "<p id=serif style='font-family:serif'>" + SAMPLE + "</p>"
            + "<p id=mono style='font-family:monospace'>" + SAMPLE + "</p>"
            + "<p id=cursive style='font-family:cursive'>" + SAMPLE + "</p>"
            + "<p id=fantasy style='font-family:fantasy'>" + SAMPLE + "</p>"
            + "<p id=arial style='font-family:Arial'>" + SAMPLE + "</p>"
            + "<p><b id=bold>" + SAMPLE + "</b></p>"
            + "<pre id=pre>" + SAMPLE + "</pre>"
            + "<p style='height:2000px'>A default-size paragraph, then enough height to scroll.</p>"
            + "<script>"
            + "function r(s) { console.log('look ' + s) }"
            + "function width(el) {"
            + "  var s = document.createElement('span'); s.textContent = el.textContent; s.style.whiteSpace = 'nowrap';"
            + "  el.textContent = ''; el.appendChild(s);"
            + "  var w = s.getBoundingClientRect().width.toFixed(2);"
            + "  el.textContent = s.textContent; return w }"
            + "r('early dpr ' + devicePixelRatio);"
            + "function measure() {"
            + "['standard','sans','serif','mono','cursive','fantasy','arial','bold','pre']"
            + ".forEach(function(id) { var el = document.getElementById(id);"
            + "  var cs = getComputedStyle(el);"
            + "  r('font ' + id + ' family=' + cs.fontFamily + ' size=' + cs.fontSize"
            + "    + ' weight=' + cs.fontWeight + ' width=' + width(el)) });"
            + "r('dpr ' + devicePixelRatio + ' inner ' + innerWidth + 'x' + innerHeight"
            + "  + ' client ' + document.documentElement.clientWidth"
            + "  + ' scrollbar ' + (innerWidth - document.documentElement.clientWidth)"
            + "  + ' scroll ' + document.documentElement.scrollHeight);"
            + "r('background ' + getComputedStyle(document.body).backgroundColor"
            + "  + ' color ' + getComputedStyle(document.body).color"
            + "  + ' dark ' + matchMedia('(prefers-color-scheme: dark)').matches);"
            + "r('done') }"
            // Once the WebView has its size (the page may load before its first layout).
            + "(function wait() { if (innerWidth > 100) measure(); else setTimeout(wait, 50) })();"
            + "</script></body></html>";

    private static final String DARK = "<html><body><p>dark</p><script>"
            + "console.log('look dark scheme '"
            + " + matchMedia('(prefers-color-scheme: dark)').matches)</script></body></html>";

    private final Activity activity;

    Look(Activity activity) {
        this.activity = activity;
    }

    private static void log(String line) {
        Log.d(TAG, "look " + line);
    }

    /** The sample's unrounded advance (measureText rounds up to whole pixels, as Android's). */
    private static float advance(Paint paint) {
        return paint.getRunAdvance(SAMPLE, 0, SAMPLE.length(), 0, SAMPLE.length(), false,
                SAMPLE.length());
    }

    void start() {
        // Chromium lays out with the fonts' linear (unhinted, unrounded) advances, as a paint
        // with LINEAR_TEXT_FLAG measures; a default paint rounds each advance to whole pixels.
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG
                | Paint.LINEAR_TEXT_FLAG);
        paint.setTextSize(16);
        paint.setTypeface(Typeface.SANS_SERIF);
        log("android sans " + String.format("%.2f", advance(paint)));
        paint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        log("android bold " + String.format("%.2f", advance(paint)));
        paint.setTextSize(13);
        paint.setTypeface(Typeface.MONOSPACE);
        log("android mono " + String.format("%.2f", advance(paint)));
        log("ua " + WebSettings.getDefaultUserAgent(activity));

        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        WebView web = new WebView(activity);
        WebSettings s = web.getSettings();
        log("settings standard=" + s.getStandardFontFamily() + " sans=" + s.getSansSerifFontFamily()
                + " serif=" + s.getSerifFontFamily() + " fixed=" + s.getFixedFontFamily()
                + " cursive=" + s.getCursiveFontFamily() + " fantasy=" + s.getFantasyFontFamily()
                + " size=" + s.getDefaultFontSize() + " fixedSize=" + s.getDefaultFixedFontSize()
                + " min=" + s.getMinimumFontSize() + " minLogical=" + s.getMinimumLogicalFontSize()
                + " textZoom=" + s.getTextZoom() + " wideViewPort=" + s.getUseWideViewPort()
                + " overview=" + s.getLoadWithOverviewMode()
                + " algorithmicDarkening=" + s.isAlgorithmicDarkeningAllowed());
        s.setJavaScriptEnabled(true);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (m.message().startsWith("look ")) {
                    Log.d(TAG, m.message());
                }
                return true;
            }
        });
        column.addView(web, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        WebView dark = new WebView(
                new ContextThemeWrapper(activity, android.R.style.Theme_DeviceDefault));
        dark.getSettings().setJavaScriptEnabled(true);
        dark.getSettings().setAlgorithmicDarkeningAllowed(true);
        dark.setWebChromeClient(web.getWebChromeClient());
        int height = (int) (100 * activity.getResources().getDisplayMetrics().density);
        column.addView(dark, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, height));
        activity.setContentView(column);
        web.loadDataWithBaseURL("https://look.example/", PAGE, "text/html", "UTF-8", null);
        dark.loadDataWithBaseURL("https://look.example/", DARK, "text/html", "UTF-8", null);
    }
}
