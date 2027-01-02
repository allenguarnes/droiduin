package com.example.webview;

import android.os.Message;
import android.util.Log;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

/**
 * {@code webtest.mode=popups}: exercises native CEF popups ({@code setSupportMultipleWindows}):
 *
 * <ol>
 *   <li>A popup that messages {@code window.opener}, calls {@code addJavascriptInterface},
 *       checks {@code domStorageEnabled=false}, hits {@code shouldInterceptRequest} on the
 *       popup's own {@link WebViewClient}, and closes itself ({@code window.close()} ->
 *       {@code onCloseWindow}).
 *   <li>A declined popup ({@code onCreateWindow} returns {@code false}): the popup closes
 *       ({@code w.closed}) and the declined URL is never requested from the server.
 *   <li>A blank popup ({@code window.open('')}): claimed even with an empty URL; running script
 *       in the claimed {@link WebView} reaches {@code window.opener} and closes the popup.
 *   <li>An unrelated {@link WebView} created while a popup is pending: it must not steal the
 *       pending popup, which is still claimed by the {@link WebView} returned via
 *       {@link WebView.WebViewTransport}.
 *   <li>A blank popup the app claims only after 3 s (as after asking the user), with a WebView
 *       that already has the opener's size: what the popup painted before the claim shows, and
 *       its {@code alert()} from before the claim reaches the app.
 * </ol>
 */
final class Popups {
    private static final String TAG = "WebTest";

    private final MainActivity activity;
    private final String server;
    private LinearLayout root;
    private int stage;

    Popups(MainActivity activity, String server) {
        this.activity = activity;
        this.server = server;
    }

    static final class PopupBridge {
        @JavascriptInterface
        public String ping(String s) {
            return "pong:" + s;
        }
    }

    void start() {
        root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        WebView opener = new WebView(activity);
        root.addView(opener, new LinearLayout.LayoutParams(-1, 0, 1));
        activity.setContentView(root);
        opener.getSettings().setJavaScriptEnabled(true);
        opener.getSettings().setDomStorageEnabled(true);
        opener.getSettings().setSupportMultipleWindows(true);
        opener.getSettings().setJavaScriptCanOpenWindowsAutomatically(true);
        opener.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                Log.d(TAG, "popups " + message.message());
                return true;
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture,
                    Message resultMsg) {
                stage++;
                final int current = stage;
                Log.d(TAG, "popups create stage=" + current + " gesture=" + isUserGesture);
                if (current == 2) {
                    // Stage 2: decline the popup.
                    return false;
                }
                if (current == 4) {
                    // Stage 4: create an unrelated WebView before claiming the popup.
                    WebView bystander = new WebView(activity);
                    bystander.getSettings().setJavaScriptEnabled(true);
                    bystander.setWebViewClient(new WebViewClient() {
                        @Override
                        public void onPageFinished(WebView v, String url) {
                            Log.d(TAG, "popups bystander finished "
                                    + (url.startsWith("data:") ? "data" : url));
                        }
                    });
                    bystander.loadData("<html><body>bystander</body></html>", "text/html", null);
                }
                WebView popup = new WebView(activity);
                popup.getSettings().setJavaScriptEnabled(true);
                // Explicitly leave DOM storage off on the popup to verify it is not inherited.
                popup.getSettings().setDomStorageEnabled(false);
                popup.addJavascriptInterface(new PopupBridge(), "popupBridge");
                popup.setWebViewClient(new WebViewClient() {
                    @Override
                    public WebResourceResponse shouldInterceptRequest(WebView v,
                            WebResourceRequest request) {
                        String path = request.getUrl().getPath();
                        if ("/popup-sub.js".equals(path)) {
                            Log.d(TAG, "popups intercepted " + path);
                            byte[] js = "window.__intercepted='yes';".getBytes(
                                    StandardCharsets.UTF_8);
                            return new WebResourceResponse("application/javascript", "utf-8",
                                    new ByteArrayInputStream(js));
                        }
                        return null;
                    }
                });
                popup.setWebChromeClient(new WebChromeClient() {
                    @Override
                    public boolean onConsoleMessage(ConsoleMessage message) {
                        Log.d(TAG, "popups child " + current + " " + message.message());
                        return true;
                    }

                    @Override
                    public boolean onJsAlert(WebView v, String url, String message,
                            JsResult result) {
                        Log.d(TAG, "popups alert stage=" + current + " " + message);
                        result.confirm();
                        return true;
                    }

                    @Override
                    public void onCloseWindow(WebView window) {
                        Log.d(TAG, "popups closed stage=" + current);
                        root.removeView(window);
                        window.destroy();
                    }
                });
                if (current == 5) {
                    // Stage 5: a claim that comes late, by a view of the opener's size.
                    activity.addContentView(popup, new ViewGroup.LayoutParams(-1, -1));
                    ((WebView.WebViewTransport) resultMsg.obj).setWebView(popup);
                    root.postDelayed(resultMsg::sendToTarget, 3000);
                    return true;
                }
                root.addView(popup, new LinearLayout.LayoutParams(-1, 0, 1));
                ((WebView.WebViewTransport) resultMsg.obj).setWebView(popup);
                resultMsg.sendToTarget();
                if (current == 3) {
                    // Stage 3: blank popup — verify it adopted the empty-URL popup with
                    // window.opener, addJavascriptInterface, and domStorageEnabled=false.
                    popup.post(() -> popup.evaluateJavascript(
                            "var br = typeof window.popupBridge === 'object' ? popupBridge.ping('blank') : 'missing';"
                                    + "var st = window.localStorage === null;"
                                    + "window.opener.postMessage('blank bridge=' + br + ' storageOff=' + st, '*');"
                                    + "window.close();",
                            null));
                }
                return true;
            }
        });
        opener.loadUrl(server + "popups");
    }
}
