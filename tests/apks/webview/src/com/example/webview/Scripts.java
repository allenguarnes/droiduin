package com.example.webview;

import android.app.Activity;
import android.util.Log;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * {@code webtest.mode=scripts}: {@code setJavaScriptEnabled} takes effect at the next page
 * load whenever it is called, as on Android.
 *
 * <p>As a real app does it, {@code evaluateJavascript} comes first, with JavaScript still off
 * (Android's default; it brings up the page's browser, and its callback gets {@code "null"}:
 * {@code scripts early <value>}), then {@code setJavaScriptEnabled(true)} and the load of
 * {@link #PAGE}, whose inline script sets its title ({@code scripts first title=script}).
 * Then JavaScript goes off and the page reloads: the script does not run, so the title stays
 * {@code noscript} ({@code scripts reload title=noscript}) and the {@code <noscript>} box fills
 * the view red, and {@code evaluateJavascript} answers {@code "null"} again
 * ({@code scripts late <value>}), then {@code scripts done}.
 */
final class Scripts {
    private static final String TAG = "WebTest";
    private static final String PAGE = "data:text/html,"
            + android.net.Uri.encode("<html><head><title>noscript</title></head>"
                    + "<body style=margin:0><script>document.title='script'</script>"
                    + "<noscript><div style='position:fixed;left:0;top:0;width:100%;"
                    + "height:100%;background:red'></div></noscript></body></html>");

    private final Activity activity;
    private int loads;

    Scripts(Activity activity) {
        this.activity = activity;
    }

    void start() {
        final WebView web = new WebView(activity);
        activity.setContentView(web);
        web.evaluateJavascript("6*7", value -> Log.d(TAG, "scripts early " + value));
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                // The title arrives with the page's own events: give it a moment.
                view.postDelayed(() -> finished(view), 300);
            }
        });
        web.loadUrl(PAGE);
    }

    private void finished(WebView web) {
        if (++loads == 1) {
            Log.d(TAG, "scripts first title=" + web.getTitle());
            web.getSettings().setJavaScriptEnabled(false);
            web.reload();
        } else if (loads == 2) {
            Log.d(TAG, "scripts reload title=" + web.getTitle());
            web.evaluateJavascript("6*7", value -> {
                Log.d(TAG, "scripts late " + value);
                Log.d(TAG, "scripts done");
            });
        }
    }
}
