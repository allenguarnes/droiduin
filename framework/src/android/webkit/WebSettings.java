package android.webkit;

/**
 * WebView settings (abstract, as in Android; {@link WebViewSettings} is the implementation).
 * The default user agent is Android WebView's, with the installed Chromium version.
 */
public abstract class WebSettings {
    private int mForceDark = FORCE_DARK_AUTO;
    private boolean mAlgorithmicDarkening;

    @Deprecated public static final int FORCE_DARK_AUTO = 1;
    @Deprecated public static final int FORCE_DARK_OFF = 0;
    @Deprecated public static final int FORCE_DARK_ON = 2;
    public static final int LOAD_CACHE_ELSE_NETWORK = 1;
    public static final int LOAD_CACHE_ONLY = 3;
    public static final int LOAD_DEFAULT = -1;
    @Deprecated public static final int LOAD_NORMAL = 0;
    public static final int LOAD_NO_CACHE = 2;
    public static final int MENU_ITEM_NONE = 0;
    public static final int MENU_ITEM_PROCESS_TEXT = 4;
    public static final int MENU_ITEM_SHARE = 1;
    public static final int MENU_ITEM_WEB_SEARCH = 2;
    public static final int MIXED_CONTENT_ALWAYS_ALLOW = 0;
    public static final int MIXED_CONTENT_COMPATIBILITY_MODE = 2;
    public static final int MIXED_CONTENT_NEVER_ALLOW = 1;
    public WebSettings() {

    }
    @Deprecated public abstract boolean enableSmoothTransition();
    public abstract boolean getAllowContentAccess();
    public abstract boolean getAllowFileAccess();
    public abstract boolean getAllowFileAccessFromFileURLs();
    public abstract boolean getAllowUniversalAccessFromFileURLs();
    public abstract boolean getBlockNetworkImage();
    public abstract boolean getBlockNetworkLoads();
    public abstract boolean getBuiltInZoomControls();
    public abstract int getCacheMode();
    public abstract String getCursiveFontFamily();
    @Deprecated public abstract boolean getDatabaseEnabled();
    @Deprecated public abstract String getDatabasePath();
    public abstract int getDefaultFixedFontSize();
    public abstract int getDefaultFontSize();
    public abstract String getDefaultTextEncodingName();
    public static String getDefaultUserAgent(android.content.Context p0) {
        return WebViewHost.defaultUserAgent();
    }
    @Deprecated public abstract android.webkit.WebSettings.ZoomDensity getDefaultZoom();
    public abstract int getDisabledActionModeMenuItems();
    public abstract boolean getDisplayZoomControls();
    public abstract boolean getDomStorageEnabled();
    public abstract String getFantasyFontFamily();
    public abstract String getFixedFontFamily();
    @Deprecated public int getForceDark() {
        return mForceDark;
    }
    public abstract boolean getJavaScriptCanOpenWindowsAutomatically();
    public abstract boolean getJavaScriptEnabled();
    public abstract android.webkit.WebSettings.LayoutAlgorithm getLayoutAlgorithm();
    @Deprecated public abstract boolean getLightTouchEnabled();
    public abstract boolean getLoadWithOverviewMode();
    public abstract boolean getLoadsImagesAutomatically();
    public abstract boolean getMediaPlaybackRequiresUserGesture();
    public abstract int getMinimumFontSize();
    public abstract int getMinimumLogicalFontSize();
    public abstract int getMixedContentMode();
    public abstract boolean getOffscreenPreRaster();
    @Deprecated public abstract android.webkit.WebSettings.PluginState getPluginState();
    public abstract boolean getSafeBrowsingEnabled();
    public abstract String getSansSerifFontFamily();
    @Deprecated public abstract boolean getSaveFormData();
    @Deprecated public abstract boolean getSavePassword();
    public abstract String getSerifFontFamily();
    public abstract String getStandardFontFamily();
    @Deprecated public android.webkit.WebSettings.TextSize getTextSize() {
        int zoom = getTextZoom();
        TextSize closest = TextSize.NORMAL;
        for (TextSize size : TextSize.values()) {
            if (Math.abs(size.value - zoom) < Math.abs(closest.value - zoom)) {
                closest = size;
            }
        }
        return closest;
    }
    public abstract int getTextZoom();
    public abstract boolean getUseWideViewPort();
    public abstract String getUserAgentString();
    public boolean isAlgorithmicDarkeningAllowed() {
        return mAlgorithmicDarkening;
    }
    public void setAlgorithmicDarkeningAllowed(boolean p0) {
        mAlgorithmicDarkening = p0;
    }
    public abstract void setAllowContentAccess(boolean p0);
    public abstract void setAllowFileAccess(boolean p0);
    @Deprecated public abstract void setAllowFileAccessFromFileURLs(boolean p0);
    @Deprecated public abstract void setAllowUniversalAccessFromFileURLs(boolean p0);
    // Removed from the public SDK in API 33 (HTML5 AppCache was removed from Chromium),
    // but Android keeps them as no-ops for apps and SDKs compiled against older APIs.
    @Deprecated @droiduin.Internal public void setAppCacheEnabled(boolean flag) {}
    @Deprecated @droiduin.Internal public void setAppCacheMaxSize(long appCacheMaxSize) {}
    @Deprecated @droiduin.Internal public void setAppCachePath(String appCachePath) {}
    public abstract void setBlockNetworkImage(boolean p0);
    public abstract void setBlockNetworkLoads(boolean p0);
    public abstract void setBuiltInZoomControls(boolean p0);
    public abstract void setCacheMode(int p0);
    public abstract void setCursiveFontFamily(String p0);
    @Deprecated public abstract void setDatabaseEnabled(boolean p0);
    @Deprecated public abstract void setDatabasePath(String p0);
    public abstract void setDefaultFixedFontSize(int p0);
    public abstract void setDefaultFontSize(int p0);
    public abstract void setDefaultTextEncodingName(String p0);
    @Deprecated public abstract void setDefaultZoom(android.webkit.WebSettings.ZoomDensity p0);
    public abstract void setDisabledActionModeMenuItems(int p0);
    public abstract void setDisplayZoomControls(boolean p0);
    public abstract void setDomStorageEnabled(boolean p0);
    @Deprecated public abstract void setEnableSmoothTransition(boolean p0);
    public abstract void setFantasyFontFamily(String p0);
    public abstract void setFixedFontFamily(String p0);
    @Deprecated public void setForceDark(int p0) {
        mForceDark = p0;
    }
    @Deprecated public abstract void setGeolocationDatabasePath(String p0);
    public abstract void setGeolocationEnabled(boolean p0);
    public abstract void setJavaScriptCanOpenWindowsAutomatically(boolean p0);
    public abstract void setJavaScriptEnabled(boolean p0);
    public abstract void setLayoutAlgorithm(android.webkit.WebSettings.LayoutAlgorithm p0);
    @Deprecated public abstract void setLightTouchEnabled(boolean p0);
    public abstract void setLoadWithOverviewMode(boolean p0);
    public abstract void setLoadsImagesAutomatically(boolean p0);
    public abstract void setMediaPlaybackRequiresUserGesture(boolean p0);
    public abstract void setMinimumFontSize(int p0);
    public abstract void setMinimumLogicalFontSize(int p0);
    public abstract void setMixedContentMode(int p0);
    public abstract void setNeedInitialFocus(boolean p0);
    public abstract void setOffscreenPreRaster(boolean p0);
    @Deprecated public abstract void setPluginState(android.webkit.WebSettings.PluginState p0);
    @Deprecated public abstract void setRenderPriority(android.webkit.WebSettings.RenderPriority p0);
    public abstract void setSafeBrowsingEnabled(boolean p0);
    public abstract void setSansSerifFontFamily(String p0);
    @Deprecated public abstract void setSaveFormData(boolean p0);
    @Deprecated public abstract void setSavePassword(boolean p0);
    public abstract void setSerifFontFamily(String p0);
    public abstract void setStandardFontFamily(String p0);
    public abstract void setSupportMultipleWindows(boolean p0);
    public abstract void setSupportZoom(boolean p0);
    @Deprecated public void setTextSize(android.webkit.WebSettings.TextSize p0) {
        setTextZoom(p0.value);
    }
    public abstract void setTextZoom(int p0);
    public abstract void setUseWideViewPort(boolean p0);
    public abstract void setUserAgentString(String p0);
    public abstract boolean supportMultipleWindows();
    public abstract boolean supportZoom();
    public enum LayoutAlgorithm {
        @Deprecated NARROW_COLUMNS, NORMAL, @Deprecated SINGLE_COLUMN, TEXT_AUTOSIZING;
    }
    public enum PluginState {
        OFF, ON, ON_DEMAND;
    }
    public enum RenderPriority {
        HIGH, LOW, NORMAL;
    }
    @Deprecated public enum TextSize {
        @Deprecated SMALLEST(50), @Deprecated SMALLER(75), @Deprecated NORMAL(100), @Deprecated LARGER(150), @Deprecated LARGEST(200);

        final int value;

        TextSize(int value) {
            this.value = value;
        }
    }
    public enum ZoomDensity {
        CLOSE, FAR, MEDIUM;
    }
}
