package com.example.webview;

import android.app.Activity;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.HttpAuthHandler;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.SslErrorHandler;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebMessage;
import android.webkit.WebResourceRequest;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * {@code webtest.mode=sweep}: one WebView through the features beyond loading, one step
 * after another, each logging one {@code sweep} line (tests/framework/webview.sh checks them):
 * {@code findAddress}; on the server's {@code find} page, find in page (three matches, the
 * next one), JavaScript dialogs answered by the chrome client, {@code WebStorage.deleteOrigin}
 * (the page's local storage is gone), {@code postWebMessage}, the page scale
 * ({@code zoomIn}: the page's visual viewport scale), the hit test of a click on the page's
 * {@code tel:} link (the test clicks once {@code sweep click} is logged),
 * {@code postVisualStateCallback}; then {@code postUrl} (the server logs the body), the session
 * history, HTTP authentication answered with credentials, and a certificate error on the TLS
 * server ({@code webtest.tls}) that the client lets the page past, then the page's certificate.
 */
final class Sweep {
    private static final String TAG = "WebTest";

    private final Activity activity;
    private final String server;
    private final String tls;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebView web;
    private final StringBuilder dialogs = new StringBuilder();
    private String found;

    Sweep(Activity activity, String server, String tls) {
        this.activity = activity;
        this.server = server;
        this.tls = tls;
    }

    private static void log(String line) {
        Log.d(TAG, "sweep " + line);
    }

    private void later(long ms, Runnable r) {
        handler.postDelayed(r, ms);
    }

    void start() {
        log("address " + WebView.findAddress(
                "Visit 1600 Amphitheatre Parkway, Mountain View, CA 94043 today"));
        web = new WebView(activity);
        activity.setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !request.getUrl().getScheme().startsWith("http");
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                String path = Uri.parse(url).getPath();
                if ("/find".equals(path)) {
                    later(300, Sweep.this::find);
                } else if ("/post".equals(path)) {
                    history();
                } else if ("/auth".equals(path)) {
                    web.loadUrl(tls + "secure");
                } else if ("/secure".equals(path)) {
                    log("certificate " + web.getCertificate().getIssuedTo().getCName());
                    web.clearSslPreferences();
                    log("done");
                }
            }

            @Override
            public void onReceivedHttpAuthRequest(WebView view, HttpAuthHandler h, String host,
                    String realm) {
                log("auth " + host + " " + realm + " first=" + h.useHttpAuthUsernamePassword());
                h.proceed("u", "p");
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler h, SslError error) {
                log("ssl error " + error.getPrimaryError() + " "
                        + error.getCertificate().getIssuedTo().getCName());
                h.proceed();
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult r) {
                dialogs.append("alert:").append(message).append(' ');
                r.confirm();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult r) {
                dialogs.append("confirm:").append(message).append(' ');
                r.cancel();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String value,
                    JsPromptResult r) {
                dialogs.append("prompt:").append(message).append('/').append(value).append(' ');
                r.confirm("typed");
                return true;
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                if (message.message().startsWith("message ")) {
                    log(message.message());
                    zoom();
                }
                return true;
            }
        });
        web.setFindListener((ordinal, count, done) -> {
            if (done) {
                found = ordinal + " " + count;
            }
        });
        web.loadUrl(server + "find");
    }

    /** Find in page: the listener's last final result after each step. */
    private void find() {
        web.findAllAsync("apple");
        later(500, () -> {
            log("find " + found);
            web.findNext(true);
            later(500, () -> {
                log("find " + found);
                web.clearMatches();
                dialogs();
            });
        });
    }

    private void dialogs() {
        web.evaluateJavascript("alert('hi'); confirm('sure?') + ',' + prompt('name?', 'x')",
                v -> {
                    log("dialogs " + dialogs.toString().trim() + " -> " + v);
                    storage();
                });
    }

    private void storage() {
        web.evaluateJavascript("localStorage.setItem('k', 'v'); localStorage.getItem('k')",
                before -> {
                    WebStorage.getInstance().deleteOrigin(server);
                    later(500, () -> web.evaluateJavascript("localStorage.getItem('k')",
                            after -> {
                                log("storage " + before + " -> " + after);
                                web.postWebMessage(new WebMessage("hello"), Uri.parse("*"));
                            }));
                });
    }

    private void zoom() {
        boolean zoomed = web.zoomIn();
        log("zoom " + zoomed + " " + web.getScale() + " out=" + web.canZoomOut());
        later(500, () -> web.evaluateJavascript("visualViewport.scale", v -> {
            log("page scale " + v);
            web.zoomOut();
            later(500, () -> log("click"));
            later(2500, this::hit);
        }));
    }

    private void hit() {
        WebView.HitTestResult hit = web.getHitTestResult();
        log("hit " + hit.getType() + " " + hit.getExtra());
        web.postVisualStateCallback(7, new WebView.VisualStateCallback() {
            @Override
            public void onComplete(long id) {
                log("visual " + id);
                web.postUrl(server + "post", "a=1&b=two".getBytes());
            }
        });
    }

    private void history() {
        WebBackForwardList list = web.copyBackForwardList();
        log("history " + list.getSize() + " " + list.getCurrentIndex() + " "
                + Uri.parse(list.getItemAtIndex(0).getUrl()).getPath() + " "
                + Uri.parse(list.getCurrentItem().getUrl()).getPath() + " "
                + list.getCurrentItem().getTitle() + " back2=" + web.canGoBackOrForward(-2));
        web.loadUrl(server + "auth");
    }
}
