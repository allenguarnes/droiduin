package android.webkit;

import android.net.ParseException;
import android.net.WebAddress;
import android.util.Log;

/**
 * {@link CookieManager} over Chromium's cookie store in the {@code droiduin-webview} helper
 * (basic): set, get, remove all, flush and whether any exists go to the helper (started on
 * first use when the component is installed, even before any WebView exists; without it there
 * are no cookies). Each call returns once Chromium did it, and the helper does them in call
 * order, as Android's cookie task runner does: a {@code getCookie} or {@code hasCookies} sees
 * every earlier set and removal, also while the helper is still starting, and a
 * {@code ValueCallback} runs after its operation. URLs are normalized as Android's WebView
 * does ({@code CookieManagerAdapter.fixupUrl}: {@link WebAddress}, so {@code example.com/}
 * means {@code http://example.com/}); one that doesn't parse, or a null value, is logged and
 * ignored, with no callback. Session cookies and expiry
 * ({@code Max-Age}, {@code Expires}) are Chromium's own; removing only session cookies is not
 * supported and removes nothing.
 */
final class WebViewCookieManager extends CookieManager {
    static final WebViewCookieManager INSTANCE = new WebViewCookieManager();
    private static final String TAG = "CookieManager";

    private boolean mAccept = true;
    private boolean mAcceptThirdParty;

    private WebViewCookieManager() {}

    @Override
    public synchronized boolean acceptCookie() {
        return mAccept;
    }

    @Override
    public synchronized void setAcceptCookie(boolean accept) {
        mAccept = accept;
    }

    @Override
    public synchronized boolean acceptThirdPartyCookies(WebView webview) {
        return mAcceptThirdParty;
    }

    @Override
    public synchronized void setAcceptThirdPartyCookies(WebView webview, boolean accept) {
        mAcceptThirdParty = accept;
    }

    @Override
    public void flush() {
        if (WebViewHost.start()) {
            WebViewHost.nFlushCookies();
        }
    }

    @Override
    public String getCookie(String url) {
        url = fixupUrl(url);
        if (url == null || !WebViewHost.start()) {
            return null;
        }
        String cookies = WebViewHost.nGetCookies(url);
        return cookies == null || cookies.isEmpty() ? null : cookies;
    }

    @Override
    public boolean hasCookies() {
        return WebViewHost.start() && WebViewHost.nHasCookies();
    }

    @Override
    public void removeAllCookie() {
        removeAllCookies(null);
    }

    @Override
    public void removeAllCookies(ValueCallback<Boolean> callback) {
        boolean any = WebViewHost.start() && WebViewHost.nRemoveAllCookies();
        if (callback != null) {
            WebViewHost.post(() -> callback.onReceiveValue(any));
        }
    }

    @Override
    public void removeExpiredCookie() {}

    @Override
    public void removeSessionCookie() {
        removeSessionCookies(null);
    }

    @Override
    public void removeSessionCookies(ValueCallback<Boolean> callback) {
        if (callback != null) {
            WebViewHost.post(() -> callback.onReceiveValue(false));
        }
    }

    @Override
    public void setCookie(String url, String value) {
        setCookie(url, value, null);
    }

    @Override
    public void setCookie(String url, String value, ValueCallback<Boolean> callback) {
        if (value == null) {
            Log.e(TAG, "Not setting cookie with null value for URL: " + url);
            return;
        }
        url = fixupUrl(url);
        if (url == null) {
            return;
        }
        boolean set = acceptCookie() && WebViewHost.start() && WebViewHost.nSetCookie(url, value);
        if (callback != null) {
            WebViewHost.post(() -> callback.onReceiveValue(set));
        }
    }

    /**
     * Android's normalization ({@code WebAddress}, the old WebView's leniency: no scheme
     * means http, the default port dropped); null, logged, when the URL doesn't parse.
     */
    private static String fixupUrl(String url) {
        if (url == null) {
            return null;
        }
        try {
            return new WebAddress(url).toString();
        } catch (ParseException e) {
            Log.e(TAG, "Not using cookies due to error parsing URL: " + url, e);
            return null;
        }
    }
}
