package com.example.webview;

import android.app.Activity;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Message;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * {@code webtest.mode=signin}: a sign-in flow through a WebView set up the way Aurora Store
 * sets up its Google sign-in (JavaScript and DOM storage on, all cookies removed, third-party
 * cookies accepted, a {@code WebViewClient} that reads the token cookie in
 * {@code onPageFinished}; no {@code shouldOverrideUrlLoading}, no {@code onCreateWindow}, no
 * multiple windows), across two local sites: the TLS server ({@code webtest.tls}, at
 * 127.0.0.1) and the plain server ({@code webtest.consent}, the same server at
 * {@code localhost}).
 *
 * <ol>
 *   <li>{@code start} (TLS) probes the credential and permission APIs a sign-in page may wait
 *       on and logs how each settles ({@code signin probe <name> resolved|rejected|pending}),
 *       then {@code signin ready}. Its "I agree" button (y 0..100) calls {@code window.open}
 *       for {@code consent}, which without multiple windows loads in this WebView.
 *   <li>{@code consent} (plain, another site) shows the TLS server's {@code sframe} in an
 *       iframe (a cross-site frame reporting its user agent, {@code window.chrome} and
 *       whether it got the third-party cookie {@code start} set), fetches a same-origin URL
 *       that redirects cross-origin, then logs {@code signin consent ready}. Its "Continue"
 *       button (y 0..100) submits a POST form with {@code target=_blank} to {@code approve},
 *       which answers 302 to the TLS server's {@code signed}, which sets an HttpOnly cookie.
 *   <li>On {@code signed}'s {@code onPageFinished}, the cookie is read back with
 *       {@code getCookie}; then the page navigates to an unknown scheme, which must fail with
 *       {@code onReceivedError} as on Android.
 *   <li>Then multiple windows are turned on and {@code agreed} loads; once it logs
 *       {@code signin armed}, a click anywhere calls {@code window.open}, which reaches
 *       {@code onCreateWindow}, whose new WebView (it replaces the first one on screen) loads
 *       the window's URL ({@code signin popup finished /find}), and the run logs
 *       {@code signin done}.
 * </ol>
 */
final class SignIn {
    private static final String TAG = "WebTest";

    private final Activity activity;
    private final String tls;
    private final String consent;
    private boolean failed;

    SignIn(Activity activity, String tls, String consent) {
        this.activity = activity;
        this.tls = tls;
        this.consent = consent;
    }

    private static void log(String line) {
        Log.d(TAG, "signin " + line);
    }

    void start() {
        final CookieManager cookies = CookieManager.getInstance();
        cookies.removeAllCookies(null);
        final WebView web = new WebView(activity);
        cookies.setAcceptThirdPartyCookies(web, true);
        activity.setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                if (m.message().startsWith("signin ")) {
                    Log.d(TAG, m.message());
                }
                return true;
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean dialog, boolean gesture,
                    Message result) {
                log("create window dialog=" + dialog + " gesture=" + gesture);
                WebView popup = new WebView(activity);
                popup.setWebViewClient(new WebViewClient() {
                    @Override
                    public void onReceivedSslError(WebView v, SslErrorHandler h, SslError e) {
                        h.proceed();
                    }

                    @Override
                    public void onPageFinished(WebView v, String url) {
                        log("popup finished " + Uri.parse(url).getPath());
                        log("done");
                    }
                });
                activity.setContentView(popup);
                ((WebView.WebViewTransport) result.obj).setWebView(popup);
                result.sendToTarget();
                return true;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler h, SslError error) {
                h.proceed();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                String path = Uri.parse(url).getPath();
                log("finished " + Uri.parse(url).getHost() + path);
                if ("/agreed".equals(path)) {
                    view.evaluateJavascript("document.onclick = function() {"
                            + " window.open('/find', '_blank', 'popup') }", v -> log("armed"));
                    return;
                }
                if (failed && "droiduintest".equals(Uri.parse(url).getScheme())) {
                    view.getSettings().setSupportMultipleWindows(true);
                    view.loadUrl(tls + "agreed");
                    return;
                }
                if (!"/signed".equals(path)) {
                    return;
                }
                String all = cookies.getCookie(url);
                log("cookie " + (all != null && all.contains("oauth_token=tok-456")));
                view.evaluateJavascript(
                        "location.href = 'droiduintest://callback/done?secret=s3cr3t'", null);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                    WebResourceError error) {
                log("error " + error.getErrorCode() + " " + request.getUrl().getScheme()
                        + " main=" + request.isForMainFrame());
                failed |= "droiduintest".equals(request.getUrl().getScheme());
            }
        });
        web.loadUrl(tls + "start?consent=" + Uri.encode(consent));
    }
}
