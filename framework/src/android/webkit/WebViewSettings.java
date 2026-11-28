package android.webkit;

/**
 * The {@link WebSettings} of one WebView: every setting is kept, with Android's defaults.
 * JavaScript, DOM storage, the user agent, image loading, network blocking, the font sizes and
 * families, and the color scheme reach Chromium, at creation and when changed (what Chromium
 * cannot change live, from the next page or only at creation: see the helper's
 * {@code browser}); the others are accepted and only reported back.
 *
 * <p>As Android's WebView ({@code AwSettings}, {@code AwDarkMode}): the text zoom starts at the
 * system font scale; pages see {@code prefers-color-scheme: dark} when the WebView's theme is
 * dark ({@code isLightTheme} false), and are darkened algorithmically when the app allows it
 * there ({@link #setAlgorithmicDarkeningAllowed}, apps targeting API 33+) or, for older apps,
 * with {@link #setForceDark} {@code FORCE_DARK_ON}.
 */
final class WebViewSettings extends WebSettings {
    private final Runnable mChanged;
    private final android.content.Context mContext;
    private final boolean mLegacyDarkMode;
    private boolean mEnableSmoothTransition = false;
    private boolean mAllowContentAccess = true;
    private boolean mAllowFileAccess;
    private boolean mAllowFileAccessFromFileURLs = false;
    private boolean mAllowUniversalAccessFromFileURLs = false;
    private boolean mBlockNetworkImage = false;
    private boolean mBlockNetworkLoads = false;
    private boolean mBuiltInZoomControls = false;
    private int mCacheMode = LOAD_DEFAULT;
    private String mCursiveFontFamily = "cursive";
    private boolean mDatabaseEnabled = false;
    private String mDatabasePath = "";
    private int mDefaultFixedFontSize = 13;
    private int mDefaultFontSize = 16;
    private String mDefaultTextEncodingName = "UTF-8";
    private ZoomDensity mDefaultZoom = ZoomDensity.MEDIUM;
    private int mDisabledActionModeMenuItems = MENU_ITEM_NONE;
    private boolean mDisplayZoomControls = true;
    private boolean mDomStorageEnabled = false;
    private String mFantasyFontFamily = "fantasy";
    private String mFixedFontFamily = "monospace";
    private boolean mJavaScriptCanOpenWindowsAutomatically = false;
    private boolean mJavaScriptEnabled = false;
    private LayoutAlgorithm mLayoutAlgorithm = LayoutAlgorithm.NARROW_COLUMNS;
    private boolean mLightTouchEnabled = false;
    private boolean mLoadWithOverviewMode = false;
    private boolean mLoadsImagesAutomatically = true;
    private boolean mMediaPlaybackRequiresUserGesture = true;
    private int mMinimumFontSize = 8;
    private int mMinimumLogicalFontSize = 8;
    private int mMixedContentMode = MIXED_CONTENT_NEVER_ALLOW;
    private boolean mOffscreenPreRaster = false;
    private PluginState mPluginState = PluginState.OFF;
    private boolean mSafeBrowsingEnabled = true;
    private String mSansSerifFontFamily = "sans-serif";
    private boolean mSaveFormData = true;
    private boolean mSavePassword = false;
    private String mSerifFontFamily = "serif";
    private String mStandardFontFamily = "sans-serif";
    private int mTextZoom;
    private boolean mUseWideViewPort = false;
    private String mUserAgentString = null;
    private String mGeolocationDatabasePath = null;
    private boolean mGeolocationEnabled = true;
    private boolean mNeedInitialFocus = true;
    private RenderPriority mRenderPriority = RenderPriority.NORMAL;
    private boolean mSupportMultipleWindows = false;
    private boolean mSupportZoom = true;

    /**
     * {@code changed} runs after a setting Chromium uses changes (see {@link #hostFlags});
     * {@code context} is the WebView's, whose theme decides the color scheme.
     */
    WebViewSettings(Runnable changed, android.content.Context context) {
        mChanged = changed;
        mContext = context;
        android.content.pm.ApplicationInfo info = context.getApplicationInfo();
        mLegacyDarkMode = info != null
                && info.targetSdkVersion < android.os.Build.VERSION_CODES.TIRAMISU;
        // Android's default: file access for apps targeting Android 10 or lower only.
        mAllowFileAccess = info != null
                && info.targetSdkVersion < android.os.Build.VERSION_CODES.R;
        mTextZoom = (int) (context.getResources().getConfiguration().fontScale * 100);
    }

    /** The settings Chromium uses, as {@code WebViewHost.SET_*} flags. */
    synchronized int hostFlags() {
        return (mJavaScriptEnabled ? WebViewHost.SET_JAVASCRIPT : 0)
                | (mDomStorageEnabled ? WebViewHost.SET_DOM_STORAGE : 0)
                | (mLoadsImagesAutomatically ? WebViewHost.SET_LOAD_IMAGES : 0)
                | (mBlockNetworkImage ? WebViewHost.SET_BLOCK_NETWORK_IMAGE : 0)
                | (mBlockNetworkLoads ? WebViewHost.SET_BLOCK_NETWORK_LOADS : 0)
                | (mSupportMultipleWindows ? WebViewHost.SET_MULTIPLE_WINDOWS : 0)
                | (mAllowFileAccess ? WebViewHost.SET_ALLOW_FILE_ACCESS : 0)
                | darkFlags();
    }

    /**
     * {@code SET_DARK} and {@code SET_FORCE_DARK} as {@code AwDarkMode} decides them, from the
     * theme as it is now (the WebView sends its settings again when its configuration changes).
     */
    private int darkFlags() {
        boolean darkTheme = isDarkTheme();
        if (mLegacyDarkMode) {
            switch (getForceDark()) {
                case FORCE_DARK_ON:
                    return WebViewHost.SET_DARK | WebViewHost.SET_FORCE_DARK;
                case FORCE_DARK_AUTO:
                    return darkTheme ? WebViewHost.SET_DARK : 0;
                default:
                    return 0;
            }
        }
        if (!darkTheme) {
            return 0;
        }
        return WebViewHost.SET_DARK
                | (isAlgorithmicDarkeningAllowed() ? WebViewHost.SET_FORCE_DARK : 0);
    }

    /** The context's theme sets {@code isLightTheme} false (Chromium's {@code DarkModeHelper}). */
    private boolean isDarkTheme() {
        android.content.res.TypedArray a = mContext.getTheme()
                .obtainStyledAttributes(new int[] {android.R.attr.isLightTheme});
        try {
            return a.hasValue(0) && !a.getBoolean(0, true);
        } finally {
            a.recycle();
        }
    }

    /** Standard, fixed, serif, sans-serif, cursive and fantasy font families. */
    synchronized String[] hostFontFamilies() {
        return new String[] {mStandardFontFamily, mFixedFontFamily, mSerifFontFamily,
                mSansSerifFontFamily, mCursiveFontFamily, mFantasyFontFamily};
    }

    @Override
    public void setAlgorithmicDarkeningAllowed(boolean p0) {
        synchronized (this) {
            if (isAlgorithmicDarkeningAllowed() == p0) {
                return;
            }
            super.setAlgorithmicDarkeningAllowed(p0);
        }
        mChanged.run();
    }

    @Override
    @Deprecated
    public void setForceDark(int p0) {
        synchronized (this) {
            if (getForceDark() == p0) {
                return;
            }
            super.setForceDark(p0);
        }
        mChanged.run();
    }

    /** Sets a font family field through {@code set}, if {@code family} is a change. */
    private void setFamily(String old, String family, java.util.function.Consumer<String> set) {
        if (family == null || family.equals(old)) {
            return;
        }
        set.accept(family);
        mChanged.run();
    }

    /** Default, default fixed, minimum and minimum logical font sizes. */
    synchronized int[] hostFontSizes() {
        return new int[] {mDefaultFontSize, mDefaultFixedFontSize, mMinimumFontSize,
                mMinimumLogicalFontSize};
    }
    @Override
    @Deprecated
    public synchronized boolean enableSmoothTransition() {
        return mEnableSmoothTransition;
    }

    @Override
    public synchronized boolean getAllowContentAccess() {
        return mAllowContentAccess;
    }

    @Override
    public synchronized boolean getAllowFileAccess() {
        return mAllowFileAccess;
    }

    @Override
    public synchronized boolean getAllowFileAccessFromFileURLs() {
        return mAllowFileAccessFromFileURLs;
    }

    @Override
    public synchronized boolean getAllowUniversalAccessFromFileURLs() {
        return mAllowUniversalAccessFromFileURLs;
    }

    @Override
    public synchronized boolean getBlockNetworkImage() {
        return mBlockNetworkImage;
    }

    @Override
    public synchronized boolean getBlockNetworkLoads() {
        return mBlockNetworkLoads;
    }

    @Override
    public synchronized boolean getBuiltInZoomControls() {
        return mBuiltInZoomControls;
    }

    @Override
    public synchronized int getCacheMode() {
        return mCacheMode;
    }

    @Override
    public synchronized String getCursiveFontFamily() {
        return mCursiveFontFamily;
    }

    @Override
    @Deprecated
    public synchronized boolean getDatabaseEnabled() {
        return mDatabaseEnabled;
    }

    @Override
    @Deprecated
    public synchronized String getDatabasePath() {
        return mDatabasePath;
    }

    @Override
    public synchronized int getDefaultFixedFontSize() {
        return mDefaultFixedFontSize;
    }

    @Override
    public synchronized int getDefaultFontSize() {
        return mDefaultFontSize;
    }

    @Override
    public synchronized String getDefaultTextEncodingName() {
        return mDefaultTextEncodingName;
    }

    @Override
    @Deprecated
    public synchronized android.webkit.WebSettings.ZoomDensity getDefaultZoom() {
        return mDefaultZoom;
    }

    @Override
    public synchronized int getDisabledActionModeMenuItems() {
        return mDisabledActionModeMenuItems;
    }

    @Override
    public synchronized boolean getDisplayZoomControls() {
        return mDisplayZoomControls;
    }

    @Override
    public synchronized boolean getDomStorageEnabled() {
        return mDomStorageEnabled;
    }

    @Override
    public synchronized String getFantasyFontFamily() {
        return mFantasyFontFamily;
    }

    @Override
    public synchronized String getFixedFontFamily() {
        return mFixedFontFamily;
    }

    @Override
    public synchronized boolean getJavaScriptCanOpenWindowsAutomatically() {
        return mJavaScriptCanOpenWindowsAutomatically;
    }

    @Override
    public synchronized boolean getJavaScriptEnabled() {
        return mJavaScriptEnabled;
    }

    @Override
    public synchronized android.webkit.WebSettings.LayoutAlgorithm getLayoutAlgorithm() {
        return mLayoutAlgorithm;
    }

    @Override
    @Deprecated
    public synchronized boolean getLightTouchEnabled() {
        return mLightTouchEnabled;
    }

    @Override
    public synchronized boolean getLoadWithOverviewMode() {
        return mLoadWithOverviewMode;
    }

    @Override
    public synchronized boolean getLoadsImagesAutomatically() {
        return mLoadsImagesAutomatically;
    }

    @Override
    public synchronized boolean getMediaPlaybackRequiresUserGesture() {
        return mMediaPlaybackRequiresUserGesture;
    }

    @Override
    public synchronized int getMinimumFontSize() {
        return mMinimumFontSize;
    }

    @Override
    public synchronized int getMinimumLogicalFontSize() {
        return mMinimumLogicalFontSize;
    }

    @Override
    public synchronized int getMixedContentMode() {
        return mMixedContentMode;
    }

    @Override
    public synchronized boolean getOffscreenPreRaster() {
        return mOffscreenPreRaster;
    }

    @Override
    @Deprecated
    public synchronized android.webkit.WebSettings.PluginState getPluginState() {
        return mPluginState;
    }

    @Override
    public synchronized boolean getSafeBrowsingEnabled() {
        return mSafeBrowsingEnabled;
    }

    @Override
    public synchronized String getSansSerifFontFamily() {
        return mSansSerifFontFamily;
    }

    @Override
    @Deprecated
    public synchronized boolean getSaveFormData() {
        return mSaveFormData;
    }

    @Override
    @Deprecated
    public synchronized boolean getSavePassword() {
        return mSavePassword;
    }

    @Override
    public synchronized String getSerifFontFamily() {
        return mSerifFontFamily;
    }

    @Override
    public synchronized String getStandardFontFamily() {
        return mStandardFontFamily;
    }

    @Override
    public synchronized int getTextZoom() {
        return mTextZoom;
    }

    @Override
    public synchronized boolean getUseWideViewPort() {
        return mUseWideViewPort;
    }

    @Override
    public synchronized String getUserAgentString() {
        return mUserAgentString != null && !mUserAgentString.isEmpty()
                ? mUserAgentString : getDefaultUserAgent(null);
    }

    @Override
    public synchronized void setAllowContentAccess(boolean p0) {
        mAllowContentAccess = p0;
    }

    @Override
    public synchronized void setAllowFileAccess(boolean p0) {
        if (mAllowFileAccess == p0) {
            return;
        }
        mAllowFileAccess = p0;
        mChanged.run();
    }

    @Override
    @Deprecated
    public synchronized void setAllowFileAccessFromFileURLs(boolean p0) {
        mAllowFileAccessFromFileURLs = p0;
    }

    @Override
    @Deprecated
    public synchronized void setAllowUniversalAccessFromFileURLs(boolean p0) {
        mAllowUniversalAccessFromFileURLs = p0;
    }

    @Override
    public synchronized void setBlockNetworkImage(boolean p0) {
        if (mBlockNetworkImage == p0) {
            return;
        }
        mBlockNetworkImage = p0;
        mChanged.run();
    }

    @Override
    public synchronized void setBlockNetworkLoads(boolean p0) {
        if (mBlockNetworkLoads == p0) {
            return;
        }
        mBlockNetworkLoads = p0;
        mChanged.run();
    }

    @Override
    public synchronized void setBuiltInZoomControls(boolean p0) {
        mBuiltInZoomControls = p0;
    }

    @Override
    public synchronized void setCacheMode(int p0) {
        mCacheMode = p0;
    }

    @Override
    public synchronized void setCursiveFontFamily(String p0) {
        setFamily(mCursiveFontFamily, p0, f -> mCursiveFontFamily = f);
    }

    @Override
    @Deprecated
    public synchronized void setDatabaseEnabled(boolean p0) {
        mDatabaseEnabled = p0;
    }

    @Override
    @Deprecated
    public synchronized void setDatabasePath(String p0) {
        mDatabasePath = p0;
    }

    @Override
    public synchronized void setDefaultFixedFontSize(int p0) {
        if (mDefaultFixedFontSize == p0) {
            return;
        }
        mDefaultFixedFontSize = p0;
        mChanged.run();
    }

    @Override
    public synchronized void setDefaultFontSize(int p0) {
        if (mDefaultFontSize == p0) {
            return;
        }
        mDefaultFontSize = p0;
        mChanged.run();
    }

    @Override
    public synchronized void setDefaultTextEncodingName(String p0) {
        mDefaultTextEncodingName = p0;
    }

    @Override
    @Deprecated
    public synchronized void setDefaultZoom(android.webkit.WebSettings.ZoomDensity p0) {
        mDefaultZoom = p0;
    }

    @Override
    public synchronized void setDisabledActionModeMenuItems(int p0) {
        mDisabledActionModeMenuItems = p0;
    }

    @Override
    public synchronized void setDisplayZoomControls(boolean p0) {
        mDisplayZoomControls = p0;
    }

    @Override
    public synchronized void setDomStorageEnabled(boolean p0) {
        if (java.util.Objects.equals(mDomStorageEnabled, p0)) {
            return;
        }
        mDomStorageEnabled = p0;
        mChanged.run();
    }

    @Override
    @Deprecated
    public synchronized void setEnableSmoothTransition(boolean p0) {
        mEnableSmoothTransition = p0;
    }

    @Override
    public synchronized void setFantasyFontFamily(String p0) {
        setFamily(mFantasyFontFamily, p0, f -> mFantasyFontFamily = f);
    }

    @Override
    public synchronized void setFixedFontFamily(String p0) {
        setFamily(mFixedFontFamily, p0, f -> mFixedFontFamily = f);
    }

    @Override
    @Deprecated
    public synchronized void setGeolocationDatabasePath(String p0) {
        mGeolocationDatabasePath = p0;
    }

    @Override
    public synchronized void setGeolocationEnabled(boolean p0) {
        mGeolocationEnabled = p0;
    }

    @Override
    public synchronized void setJavaScriptCanOpenWindowsAutomatically(boolean p0) {
        mJavaScriptCanOpenWindowsAutomatically = p0;
    }

    @Override
    public synchronized void setJavaScriptEnabled(boolean p0) {
        if (java.util.Objects.equals(mJavaScriptEnabled, p0)) {
            return;
        }
        mJavaScriptEnabled = p0;
        mChanged.run();
    }

    @Override
    public synchronized void setLayoutAlgorithm(android.webkit.WebSettings.LayoutAlgorithm p0) {
        mLayoutAlgorithm = p0;
    }

    @Override
    @Deprecated
    public synchronized void setLightTouchEnabled(boolean p0) {
        mLightTouchEnabled = p0;
    }

    @Override
    public synchronized void setLoadWithOverviewMode(boolean p0) {
        mLoadWithOverviewMode = p0;
    }

    @Override
    public synchronized void setLoadsImagesAutomatically(boolean p0) {
        if (mLoadsImagesAutomatically == p0) {
            return;
        }
        mLoadsImagesAutomatically = p0;
        mChanged.run();
    }

    @Override
    public synchronized void setMediaPlaybackRequiresUserGesture(boolean p0) {
        mMediaPlaybackRequiresUserGesture = p0;
    }

    @Override
    public synchronized void setMinimumFontSize(int p0) {
        if (mMinimumFontSize == p0) {
            return;
        }
        mMinimumFontSize = p0;
        mChanged.run();
    }

    @Override
    public synchronized void setMinimumLogicalFontSize(int p0) {
        if (mMinimumLogicalFontSize == p0) {
            return;
        }
        mMinimumLogicalFontSize = p0;
        mChanged.run();
    }

    @Override
    public synchronized void setMixedContentMode(int p0) {
        mMixedContentMode = p0;
    }

    @Override
    public synchronized void setNeedInitialFocus(boolean p0) {
        mNeedInitialFocus = p0;
    }

    @Override
    public synchronized void setOffscreenPreRaster(boolean p0) {
        mOffscreenPreRaster = p0;
    }

    @Override
    @Deprecated
    public synchronized void setPluginState(android.webkit.WebSettings.PluginState p0) {
        mPluginState = p0;
    }

    @Override
    @Deprecated
    public synchronized void setRenderPriority(android.webkit.WebSettings.RenderPriority p0) {
        mRenderPriority = p0;
    }

    @Override
    public synchronized void setSafeBrowsingEnabled(boolean p0) {
        mSafeBrowsingEnabled = p0;
    }

    @Override
    public synchronized void setSansSerifFontFamily(String p0) {
        setFamily(mSansSerifFontFamily, p0, f -> mSansSerifFontFamily = f);
    }

    @Override
    @Deprecated
    public synchronized void setSaveFormData(boolean p0) {
        mSaveFormData = p0;
    }

    @Override
    @Deprecated
    public synchronized void setSavePassword(boolean p0) {
        mSavePassword = p0;
    }

    @Override
    public synchronized void setSerifFontFamily(String p0) {
        setFamily(mSerifFontFamily, p0, f -> mSerifFontFamily = f);
    }

    @Override
    public synchronized void setStandardFontFamily(String p0) {
        setFamily(mStandardFontFamily, p0, f -> mStandardFontFamily = f);
    }

    @Override
    public synchronized void setSupportMultipleWindows(boolean p0) {
        if (mSupportMultipleWindows == p0) {
            return;
        }
        mSupportMultipleWindows = p0;
        mChanged.run();
    }

    @Override
    public synchronized void setSupportZoom(boolean p0) {
        mSupportZoom = p0;
    }

    @Override
    public synchronized void setTextZoom(int p0) {
        mTextZoom = p0;
    }

    @Override
    public synchronized void setUseWideViewPort(boolean p0) {
        mUseWideViewPort = p0;
    }

    @Override
    public synchronized void setUserAgentString(String p0) {
        if (java.util.Objects.equals(mUserAgentString, p0)) {
            return;
        }
        mUserAgentString = p0;
        mChanged.run();
    }

    @Override
    public synchronized boolean supportMultipleWindows() {
        return mSupportMultipleWindows;
    }

    @Override
    public synchronized boolean supportZoom() {
        return mSupportZoom;
    }
}
