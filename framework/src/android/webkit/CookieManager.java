package android.webkit;

/** The WebView cookie store (Chromium's, in the helper process; see WebViewCookieManager). */
public abstract class CookieManager {
    private static boolean sAcceptFileSchemeCookies;

    @Deprecated
    public CookieManager() {}

    public static CookieManager getInstance() {
        return WebViewCookieManager.INSTANCE;
    }

    public static boolean allowFileSchemeCookies() {
        return sAcceptFileSchemeCookies;
    }

    @Deprecated
    public static void setAcceptFileSchemeCookies(boolean accept) {
        sAcceptFileSchemeCookies = accept;
    }

    public abstract boolean acceptCookie();

    public abstract boolean acceptThirdPartyCookies(WebView webview);

    public abstract void flush();

    public abstract String getCookie(String url);

    public abstract boolean hasCookies();

    @Deprecated
    public abstract void removeAllCookie();

    public abstract void removeAllCookies(ValueCallback<Boolean> callback);

    @Deprecated
    public abstract void removeExpiredCookie();

    @Deprecated
    public abstract void removeSessionCookie();

    public abstract void removeSessionCookies(ValueCallback<Boolean> callback);

    public abstract void setAcceptCookie(boolean accept);

    public abstract void setAcceptThirdPartyCookies(WebView webview, boolean accept);

    public abstract void setCookie(String url, String value);

    public abstract void setCookie(String url, String value, ValueCallback<Boolean> callback);
}
