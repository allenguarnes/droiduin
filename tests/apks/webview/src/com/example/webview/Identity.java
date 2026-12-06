package com.example.webview;

import android.app.Activity;
import android.graphics.Bitmap;
import android.net.Uri;
import android.net.http.SslError;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code webtest.mode=identity}: what a page sees of the WebView, and an HttpOnly cookie read
 * back through {@code CookieManager}, the way apps that sign in through a WebView do it.
 *
 * <p>Like such apps it removes all cookies, accepts third-party cookies and loads the TLS
 * server's ({@code webtest.tls}) {@code id} page, passing its certificate error. The page
 * reports (console lines starting {@code identity}, logged as they come) the user agent,
 * {@code navigator.platform}, {@code navigator.userAgentData} with its high-entropy values,
 * a dedicated worker's user agent and platform (once its fetch of {@code worker} is
 * answered), {@code window.chrome} (in a subframe too), extension nodes in the document, and
 * a cross-origin fetch to the plain HTTP server (which answers preflights with an error, so a
 * non-safelisted header the WebView adds would fail it), a same-origin XHR, {@code fetch} and
 * image, a cross-origin image, and a sandboxed frame's fetch of its own server (from an opaque
 * origin: cross-origin). Its "I agree" button
 * (y 0..100, full width; the test clicks it) POSTs to {@code agree}, whose response sets an
 * HttpOnly Secure cookie, then changes its URL in place: {@code pushState} to {@code pushed},
 * then the fragment {@code #consent}. Each {@code onPageStarted} and
 * {@code doUpdateVisitedHistory} is logged ({@code identity started}, {@code identity visited}
 * with the path, fragment, reload flag and whether {@code getUrl} matches); the fragment's
 * {@code onPageFinished} logs {@code getUrl} and {@code canGoBack}, then sends the page to
 * {@code agreed}. Console messages from extensions'
 * scripts are logged too ({@code identity extension console}). Each {@code onPageFinished} logs what
 * {@code getCookie} returns; on {@code agreed} the cookie string is split into pairs and the
 * {@code oauth_token} pair logged ({@code identity found ...}), then the page's own
 * {@code document.cookie}, which must not show it, and {@code identity done}.
 */
final class Identity {
    private static final String TAG = "WebTest";
    /** Pairs of a {@code getCookie} string, {@code name=value; name2=value2}. */
    private static final Pattern PAIR = Pattern.compile("([^=;\\s]+)=([^;]*);?\\s?");

    private final Activity activity;
    private final String tls;

    Identity(Activity activity, String tls) {
        this.activity = activity;
        this.tls = tls;
    }

    private static void log(String line) {
        Log.d(TAG, "identity " + line);
    }

    void start() {
        log("default ua " + WebSettings.getDefaultUserAgent(activity));
        final CookieManager cookies = CookieManager.getInstance();
        cookies.removeAllCookies(null);
        WebView web = new WebView(activity);
        cookies.setAcceptThirdPartyCookies(web, true);
        activity.setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (m.message().startsWith("identity ")) {
                    Log.d(TAG, m.message());
                } else if (m.sourceId() != null && m.sourceId().contains("-extension:")) {
                    log("extension console " + m.sourceId() + " " + m.message());
                }
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler h, SslError error) {
                h.proceed();
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                log("started " + where(url));
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
                log("visited " + where(url) + " reload " + reload + " getUrl "
                        + (url.equals(view.getUrl()) ? "same" : view.getUrl()));
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                String path = where(url);
                String all = cookies.getCookie(url);
                log("finished " + path + " cookies " + all);
                if ("/pushed#consent".equals(path)) {
                    log("fragment getUrl " + (url.equals(view.getUrl()) ? "same" : view.getUrl())
                            + " back " + view.canGoBack());
                    view.evaluateJavascript("location.href = '/agreed'", null);
                    return;
                }
                if (!"/agreed".equals(path) || all == null) {
                    return;
                }
                Map<String, String> pairs = new HashMap<>();
                Matcher m = PAIR.matcher(all);
                while (m.find()) {
                    pairs.put(m.group(1), m.group(2));
                }
                log("found oauth_token=" + pairs.get("oauth_token") + " of " + pairs.size());
                view.evaluateJavascript("document.cookie", v -> {
                    log("document.cookie " + v);
                    log("done");
                });
            }
        });
        web.loadUrl(tls + "id");
    }

    /** The path of {@code url}, and its fragment if it has one. */
    private static String where(String url) {
        Uri uri = Uri.parse(url);
        return uri.getPath() + (uri.getFragment() != null ? "#" + uri.getFragment() : "");
    }
}
