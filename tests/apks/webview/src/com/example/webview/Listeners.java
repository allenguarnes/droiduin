package com.example.webview;

import android.app.Activity;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import org.chromium.support_lib_boundary.JsReplyProxyBoundaryInterface;

/**
 * {@code webtest.mode=listeners}: AndroidX WebKit's web message listeners, reached as that
 * library does ({@link SupportLib}).
 *
 * <p>Listener {@code app} is for the server's origin, {@code any} for every origin,
 * {@code other} for a site never loaded. The server's page {@code /wml} and its frames (from
 * another origin, sandboxed, srcdoc, and 40 that post from their first script) log which objects
 * they see and post to them; each message is logged with its origin ({@code listeners got ...})
 * and answered. Then {@code any} is removed and {@code /wml2} loads: the reply kept from the
 * first page is posted and must not reach it, a message of its own is answered, and the log says
 * {@code listeners done}.
 */
final class Listeners {
    private static final String TAG = "WebTest";
    private static final int EARLY = 40;

    private final Activity activity;
    private final String server;
    private WebView web;
    private JsReplyProxyBoundaryInterface first;
    private int early;

    Listeners(Activity activity, String server) {
        this.activity = activity;
        this.server = server;
    }

    void start() {
        web = new WebView(activity);
        activity.setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                Log.d(TAG, "listeners page " + message.message());
                if (message.message().equals("all answered")) {
                    next();
                }
                return true;
            }
        });
        try {
            Log.d(TAG, "listeners supported=" + SupportLib.supports("WEB_MESSAGE_LISTENER"));
            add("app", server.substring(0, server.length() - 1));
            add("any", "*");
            add("other", "https://*.example.com", "my-scheme://");
            refused("app", "*");
            for (String rule : new String[] {"example.com", "https://", "https://a.*.com", "http://*",
                    "https://example.com/path", "my-scheme://host", ""}) {
                refused("bad", rule);
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        web.loadUrl(server + "wml");
    }

    private void add(String name, String... rules) throws ReflectiveOperationException {
        SupportLib.addWebMessageListener(web, name, rules, (data, origin, mainFrame, reply) -> {
            if (data.startsWith("early ")) {
                if (++early == EARLY) {
                    Log.d(TAG, "listeners early " + early);
                }
            } else {
                Log.d(TAG, "listeners got " + name + " " + data + " from " + origin + " main="
                        + mainFrame);
            }
            if (data.equals("main")) {
                first = reply;
            }
            reply.postMessage("re " + data);
            if (data.equals("second")) {
                Log.d(TAG, "listeners done");
            }
        });
    }

    private void refused(String name, String rule) throws ReflectiveOperationException {
        try {
            add(name, rule);
            Log.d(TAG, "listeners accepted " + name + " '" + rule + "'");
        } catch (IllegalArgumentException e) {
            // As it should be.
        }
    }

    private void next() {
        try {
            SupportLib.removeWebMessageListener(web, "any");
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        web.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                first.postMessage("stale");
                view.evaluateJavascript("app.postMessage('second')", null);
            }
        });
        web.loadUrl(server + "wml2");
    }
}
