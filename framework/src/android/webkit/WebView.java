package android.webkit;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.ViewParent;

/**
 * A view of web content, rendered by Chromium (CEF) in the {@code droiduin-webview} helper
 * process ({@link WebViewHost}) and shown here as a bitmap whose image is the helper's latest
 * frame, drawn straight from its shared memory (no copy). The browser is created on the first load. Without the CEF component the view shows
 * a placeholder; clicking it opens the hub's Components page.
 *
 * <p>Implemented: loading (URLs with extra headers, data, data with a base URL), reload,
 * stop, back/forward, clearing the cache and history, URL, title and progress,
 * {@code evaluateJavascript}, {@code addJavascriptInterface} ({@link JavascriptBridge}), the
 * settings {@link WebViewSettings} lists, the main {@link WebViewClient} and
 * {@link WebChromeClient} callbacks, pointer, wheel and key input (and {@code <select>}
 * popups, drawn into the page's frames), the page's cursor (as the view's
 * {@link PointerIcon}), focus, size and density, a height that wraps the page's content
 * ({@link #onMeasure}), {@code onPause} and {@code pauseTimers}, the
 * renderer priority policy (stored) and {@code saveState}/{@code restoreState} (nothing saved).
 * The rest still throws.
 */

public class WebView extends android.widget.AbsoluteLayout implements android.view.ViewGroup.OnHierarchyChangeListener, android.view.ViewTreeObserver.OnGlobalFocusChangeListener {
    public static final int RENDERER_PRIORITY_BOUND = 1;
    public static final int RENDERER_PRIORITY_IMPORTANT = 2;
    public static final int RENDERER_PRIORITY_WAIVED = 0;
    public static final String SCHEME_GEO = "geo:0,0?q=";
    public static final String SCHEME_MAILTO = "mailto:";
    public static final String SCHEME_TEL = "tel:";
    public WebView(android.content.Context p0) {
        this(p0, null);
    }
    public WebView(android.content.Context p0, android.util.AttributeSet p1) {
        this(p0, p1, android.R.attr.webViewStyle);
    }
    public WebView(android.content.Context p0, android.util.AttributeSet p1, int p2) {
        this(p0, p1, p2, 0);
    }
    public WebView(android.content.Context p0, android.util.AttributeSet p1, int p2, int p3) {
        super(p0, p1, p2, p3);
        WebViewHost.attach(p0);
        mId = WebViewHost.register(this);
        mSettings = new WebViewSettings(this::onSettingsChanged);
        android.content.pm.ApplicationInfo info = p0.getApplicationInfo();
        mBridge = new JavascriptBridge(info != null ? info.targetSdkVersion : 17);
        mDensity = p0.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClickable(true);
    }
    @Deprecated public WebView(android.content.Context p0, android.util.AttributeSet p1, int p2, boolean p3) {
        this(p0, p1, p2, 0);
    }
    public void addJavascriptInterface(Object p0, String p1) {
        mBridge.add(p0, p1);
    }
    public boolean canGoBack() {
        return mCanGoBack;
    }
    public boolean canGoBackOrForward(int p0) {
        return p0 == 0 || (p0 == -1 && mCanGoBack) || (p0 == 1 && mCanGoForward);
    }
    public boolean canGoForward() {
        return mCanGoForward;
    }
    @Deprecated public boolean canZoomIn() {
        throw new droiduin.NotImplemented("android.webkit.WebView#canZoomIn()");
    }
    @Deprecated public boolean canZoomOut() {
        throw new droiduin.NotImplemented("android.webkit.WebView#canZoomOut()");
    }
    @Deprecated public android.graphics.Picture capturePicture() {
        throw new droiduin.NotImplemented("android.webkit.WebView#capturePicture()");
    }
    public void clearCache(boolean p0) {
        // Chromium's HTTP cache is the profile's (all of it, in memory and on disk).
        if (mCreated) {
            WebViewHost.nClearCache(mId);
        }
    }
    public static void clearClientCertPreferences(Runnable p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#clearClientCertPreferences(java.lang.Runnable)");
    }
    public void clearFormData() {
    }
    public void clearHistory() {
        mCanGoBack = false;
        mCanGoForward = false;
        if (mCreated) {
            WebViewHost.nClearHistory(mId);
        }
    }
    public void clearMatches() {
        throw new droiduin.NotImplemented("android.webkit.WebView#clearMatches()");
    }
    public void clearSslPreferences() {
        throw new droiduin.NotImplemented("android.webkit.WebView#clearSslPreferences()");
    }
    @Deprecated public void clearView() {
        throw new droiduin.NotImplemented("android.webkit.WebView#clearView()");
    }
    public android.webkit.WebBackForwardList copyBackForwardList() {
        throw new droiduin.NotImplemented("android.webkit.WebView#copyBackForwardList()");
    }
    @Deprecated public android.print.PrintDocumentAdapter createPrintDocumentAdapter() {
        return createPrintDocumentAdapter("default");
    }
    public android.print.PrintDocumentAdapter createPrintDocumentAdapter(String p0) {
        return new WebViewPrintAdapter(this, p0);
    }
    public android.webkit.WebMessagePort[] createWebMessageChannel() {
        throw new droiduin.NotImplemented("android.webkit.WebView#createWebMessageChannel()");
    }
    public void destroy() {
        if (mDestroyed) {
            return;
        }
        mDestroyed = true;
        WebViewHost.unregister(mId);
        if (mCreated) {
            WebViewHost.nClose(mId);
        }
        mPendingScripts.clear();
        for (ValueCallback<String> printed : mPendingPdfs.values()) {
            printed.onReceiveValue("the WebView was destroyed");
        }
        mPendingPdfs.clear();
        mFrame = null;
    }
    public static void disableWebView() {
        throw new droiduin.NotImplemented("android.webkit.WebView#disableWebView()");
    }
    public void documentHasImages(android.os.Message p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#documentHasImages(android.os.Message)");
    }
    public static void enableSlowWholeDocumentDraw() {
        throw new droiduin.NotImplemented("android.webkit.WebView#enableSlowWholeDocumentDraw()");
    }
    public void evaluateJavascript(String p0, android.webkit.ValueCallback<java.lang.String> p1) {
        if (!ensureCreated()) {
            if (p1 != null) {
                WebViewHost.post(() -> p1.onReceiveValue(null));
            }
            return;
        }
        int id = mNextScript++;
        if (p1 != null) {
            mPendingScripts.put(id, p1);
        }
        WebViewHost.nEvaluate(mId, id, p0);
    }
    /**
     * Writes the page as a PDF of {@code attributes}' paper and margins into {@code out}, then
     * calls {@code done} on the main thread with null, or why it could not.
     */
    void printPdf(android.print.PrintAttributes attributes, android.os.ParcelFileDescriptor out,
            ValueCallback<String> done) {
        if (!ensureCreated()) {
            WebViewHost.post(() -> done.onReceiveValue("no WebView component"));
            return;
        }
        int id = mNextScript++;
        mPendingPdfs.put(id, done);
        android.print.PrintAttributes.MediaSize media = attributes.getMediaSize();
        android.print.PrintAttributes.Margins margins = attributes.getMinMargins();
        if (margins == null) {
            margins = android.print.PrintAttributes.Margins.NO_MARGINS;
        }
        WebViewHost.nPrintPdf(mId, id, out.getFd(), media.getWidthMils() / 1000f,
                media.getHeightMils() / 1000f, margins.getTopMils() / 1000f,
                margins.getBottomMils() / 1000f, margins.getLeftMils() / 1000f,
                margins.getRightMils() / 1000f);
    }
    @Deprecated public static String findAddress(String p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#findAddress(java.lang.String)");
    }
    @Deprecated public int findAll(String p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#findAll(java.lang.String)");
    }
    public void findAllAsync(String p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#findAllAsync(java.lang.String)");
    }
    public void findNext(boolean p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#findNext(boolean)");
    }
    public void flingScroll(int p0, int p1) {
        throw new droiduin.NotImplemented("android.webkit.WebView#flingScroll(int,int)");
    }
    @Deprecated public void freeMemory() {
        throw new droiduin.NotImplemented("android.webkit.WebView#freeMemory()");
    }
    public android.net.http.SslCertificate getCertificate() {
        throw new droiduin.NotImplemented("android.webkit.WebView#getCertificate()");
    }
    /**
     * The page's height in CSS pixels, as last measured: asked of the page after each load and
     * at most every {@link #CONTENT_HEIGHT_MS} while it draws (AOSP's value also arrives from
     * the renderer asynchronously); 0 before the first measurement.
     */
    public int getContentHeight() {
        return mContentHeight;
    }
    public static android.content.pm.PackageInfo getCurrentWebViewPackage() {
        String chromium = WebViewHost.chromiumVersion();
        if (chromium == null) {
            return null;
        }
        android.content.pm.PackageInfo info = new android.content.pm.PackageInfo();
        info.packageName = "com.google.android.webview";
        info.versionName = chromium;
        android.content.pm.ApplicationInfo app = new android.content.pm.ApplicationInfo();
        app.packageName = info.packageName;
        app.nonLocalizedLabel = "Chromium";
        info.applicationInfo = app;
        return info;
    }
    public android.graphics.Bitmap getFavicon() {
        throw new droiduin.NotImplemented("android.webkit.WebView#getFavicon()");
    }
    public android.webkit.WebView.HitTestResult getHitTestResult() {
        throw new droiduin.NotImplemented("android.webkit.WebView#getHitTestResult()");
    }
    @Deprecated public String[] getHttpAuthUsernamePassword(String p0, String p1) {
        throw new droiduin.NotImplemented("android.webkit.WebView#getHttpAuthUsernamePassword(java.lang.String,java.lang.String)");
    }
    public String getOriginalUrl() {
        return mUrl;
    }
    public int getProgress() {
        return mProgress;
    }
    public boolean getRendererPriorityWaivedWhenNotVisible() {
        return mRendererWaivedWhenNotVisible;
    }
    public int getRendererRequestedPriority() {
        return mRendererPriority;
    }
    public static android.net.Uri getSafeBrowsingPrivacyPolicyUrl() {
        throw new droiduin.NotImplemented("android.webkit.WebView#getSafeBrowsingPrivacyPolicyUrl()");
    }
    @Deprecated public float getScale() {
        throw new droiduin.NotImplemented("android.webkit.WebView#getScale()");
    }
    public android.webkit.WebSettings getSettings() {
        return mSettings;
    }
    public android.view.textclassifier.TextClassifier getTextClassifier() {
        throw new droiduin.NotImplemented("android.webkit.WebView#getTextClassifier()");
    }
    public String getTitle() {
        return mTitle;
    }
    public String getUrl() {
        return mUrl;
    }
    public android.webkit.WebChromeClient getWebChromeClient() {
        return mChromeClient;
    }
    /**
     * The loader of the WebView implementation's classes. Ours are the framework's; it has no
     * Chromium support library glue, so androidx.webkit finds none and reports its extra
     * features as unsupported, as with an old system WebView.
     */
    public static ClassLoader getWebViewClassLoader() {
        return WebView.class.getClassLoader();
    }
    public android.webkit.WebViewClient getWebViewClient() {
        return mClient;
    }
    public android.os.Looper getWebViewLooper() {
        return android.os.Looper.getMainLooper();
    }
    public android.webkit.WebViewRenderProcess getWebViewRenderProcess() {
        throw new droiduin.NotImplemented("android.webkit.WebView#getWebViewRenderProcess()");
    }
    public android.webkit.WebViewRenderProcessClient getWebViewRenderProcessClient() {
        throw new droiduin.NotImplemented("android.webkit.WebView#getWebViewRenderProcessClient()");
    }
    public void goBack() {
        navigate(WebViewHost.NAV_BACK);
    }
    public void goBackOrForward(int p0) {
        if (p0 == -1) {
            goBack();
        } else if (p0 == 1) {
            goForward();
        } else if (p0 != 0) {
            throw new droiduin.NotImplemented("android.webkit.WebView#goBackOrForward(int) by " + p0);
        }
    }
    public void goForward() {
        navigate(WebViewHost.NAV_FORWARD);
    }
    public void invokeZoomPicker() {
        throw new droiduin.NotImplemented("android.webkit.WebView#invokeZoomPicker()");
    }
    public boolean isPrivateBrowsingEnabled() {
        throw new droiduin.NotImplemented("android.webkit.WebView#isPrivateBrowsingEnabled()");
    }
    public void loadData(String p0, String p1, String p2) {
        String mime = p1 != null ? p1 : "text/html";
        String data = p0 != null ? p0 : "";
        String encoded = "base64".equalsIgnoreCase(p2) ? data
                : java.util.Base64.getEncoder().encodeToString(
                        data.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        loadUrl("data:" + mime + ";base64," + encoded);
    }
    public void loadDataWithBaseURL(String p0, String p1, String p2, String p3, String p4) {
        String base = p0 != null ? p0 : "";
        String mime = p2 != null ? p2 : "text/html";
        String data = p1 != null ? p1 : "";
        if (base.isEmpty() || base.startsWith("data:") || base.equals("about:blank")) {
            loadData(data, mime, null);
            return;
        }
        if (!ensureCreated()) {
            return;
        }
        WebViewHost.nLoadData(mId, data.getBytes(java.nio.charset.StandardCharsets.UTF_8), mime,
                "UTF-8", base);
    }
    public void loadUrl(String p0, java.util.Map<java.lang.String, java.lang.String> p1) {
        StringBuilder headers = new StringBuilder();
        if (p1 != null) {
            for (java.util.Map.Entry<String, String> e : p1.entrySet()) {
                String name = e.getKey();
                String value = e.getValue();
                if (name == null || value == null || name.isEmpty() || name.indexOf(':') >= 0
                        || (name + value).indexOf('\n') >= 0 || (name + value).indexOf('\r') >= 0) {
                    continue;
                }
                headers.append(name).append(": ").append(value).append('\n');
            }
        }
        if (p0 == null || !ensureCreated()) {
            return;
        }
        WebViewHost.nLoadUrl(mId, p0, headers.toString());
    }
    public void loadUrl(String p0) {
        loadUrl(p0, null);
    }
    @Deprecated public void onChildViewAdded(android.view.View p0, android.view.View p1) {
    }
    @Deprecated public void onChildViewRemoved(android.view.View p0, android.view.View p1) {
    }
    @Deprecated public void onGlobalFocusChanged(android.view.View p0, android.view.View p1) {
    }
    public void onPause() {
        setPaused(true);
    }
    public void onResume() {
        setPaused(false);
    }
    @Deprecated public boolean overlayHorizontalScrollbar() {
        throw new droiduin.NotImplemented("android.webkit.WebView#overlayHorizontalScrollbar()");
    }
    @Deprecated public boolean overlayVerticalScrollbar() {
        throw new droiduin.NotImplemented("android.webkit.WebView#overlayVerticalScrollbar()");
    }
    public boolean pageDown(boolean p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#pageDown(boolean)");
    }
    public boolean pageUp(boolean p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#pageUp(boolean)");
    }
    public void pauseTimers() {
        WebViewHost.pauseTimers(true);
    }
    public void postUrl(String p0, byte[] p1) {
        throw new droiduin.NotImplemented("android.webkit.WebView#postUrl(java.lang.String,byte[])");
    }
    public void postVisualStateCallback(long p0, android.webkit.WebView.VisualStateCallback p1) {
        throw new droiduin.NotImplemented("android.webkit.WebView#postVisualStateCallback(long,android.webkit.WebView.VisualStateCallback)");
    }
    public void postWebMessage(android.webkit.WebMessage p0, android.net.Uri p1) {
        throw new droiduin.NotImplemented("android.webkit.WebView#postWebMessage(android.webkit.WebMessage,android.net.Uri)");
    }
    public void reload() {
        navigate(WebViewHost.NAV_RELOAD);
    }
    public void removeJavascriptInterface(String p0) {
        mBridge.remove(p0);
    }
    public void requestFocusNodeHref(android.os.Message p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#requestFocusNodeHref(android.os.Message)");
    }
    public void requestImageRef(android.os.Message p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#requestImageRef(android.os.Message)");
    }
    /** Null, the documented result when nothing is restored: {@link #saveState} saves nothing. */
    public android.webkit.WebBackForwardList restoreState(android.os.Bundle p0) {
        return null;
    }
    public void resumeTimers() {
        WebViewHost.pauseTimers(false);
    }
    @Deprecated public void savePassword(String p0, String p1, String p2) {
        throw new droiduin.NotImplemented("android.webkit.WebView#savePassword(java.lang.String,java.lang.String,java.lang.String)");
    }
    /**
     * Saves nothing and returns null, the documented result when saving fails: the history
     * lives in the helper's browser, which does not hand it out yet. Apps then load their page
     * again after a restart.
     */
    public android.webkit.WebBackForwardList saveState(android.os.Bundle p0) {
        return null;
    }
    public void saveWebArchive(String p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#saveWebArchive(java.lang.String)");
    }
    public void saveWebArchive(String p0, boolean p1, android.webkit.ValueCallback<java.lang.String> p2) {
        throw new droiduin.NotImplemented("android.webkit.WebView#saveWebArchive(java.lang.String,boolean,android.webkit.ValueCallback)");
    }
    @Deprecated public void setCertificate(android.net.http.SslCertificate p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#setCertificate(android.net.http.SslCertificate)");
    }
    public static void setDataDirectorySuffix(String p0) {
    }
    public void setDownloadListener(android.webkit.DownloadListener p0) {
        mDownloadListener = p0;
    }
    public void setFindListener(android.webkit.WebView.FindListener p0) {
        mFindListener = p0;
    }
    @Deprecated public void setHorizontalScrollbarOverlay(boolean p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#setHorizontalScrollbarOverlay(boolean)");
    }
    @Deprecated public void setHttpAuthUsernamePassword(String p0, String p1, String p2, String p3) {
        throw new droiduin.NotImplemented("android.webkit.WebView#setHttpAuthUsernamePassword(java.lang.String,java.lang.String,java.lang.String,java.lang.String)");
    }
    public void setInitialScale(int p0) {
    }
    @Deprecated public void setMapTrackballToArrowKeys(boolean p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#setMapTrackballToArrowKeys(boolean)");
    }
    public void setNetworkAvailable(boolean p0) {
    }
    @Deprecated public void setPictureListener(android.webkit.WebView.PictureListener p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#setPictureListener(android.webkit.WebView.PictureListener)");
    }
    /**
     * Stored only: it is a hint for Android's low-memory killer, which a desktop does not
     * have; the helper's renderers keep the desktop's own scheduling.
     */
    public void setRendererPriorityPolicy(int p0, boolean p1) {
        mRendererPriority = p0;
        mRendererWaivedWhenNotVisible = p1;
    }
    public static void setSafeBrowsingWhitelist(java.util.List<java.lang.String> p0, android.webkit.ValueCallback<java.lang.Boolean> p1) {
        throw new droiduin.NotImplemented("android.webkit.WebView#setSafeBrowsingWhitelist(java.util.List,android.webkit.ValueCallback)");
    }
    public void setTextClassifier(android.view.textclassifier.TextClassifier p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#setTextClassifier(android.view.textclassifier.TextClassifier)");
    }
    @Deprecated public void setVerticalScrollbarOverlay(boolean p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#setVerticalScrollbarOverlay(boolean)");
    }
    public void setWebChromeClient(android.webkit.WebChromeClient p0) {
        mChromeClient = p0;
    }
    public static void setWebContentsDebuggingEnabled(boolean p0) {
    }
    public void setWebViewClient(android.webkit.WebViewClient p0) {
        mClient = p0;
    }
    public void setWebViewRenderProcessClient(java.util.concurrent.Executor p0, android.webkit.WebViewRenderProcessClient p1) {
        throw new droiduin.NotImplemented("android.webkit.WebView#setWebViewRenderProcessClient(java.util.concurrent.Executor,android.webkit.WebViewRenderProcessClient)");
    }
    public void setWebViewRenderProcessClient(android.webkit.WebViewRenderProcessClient p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#setWebViewRenderProcessClient(android.webkit.WebViewRenderProcessClient)");
    }
    @Deprecated public boolean shouldDelayChildPressedState() {
        return false;
    }
    @Deprecated public boolean showFindDialog(String p0, boolean p1) {
        throw new droiduin.NotImplemented("android.webkit.WebView#showFindDialog(java.lang.String,boolean)");
    }
    @Deprecated public static void startSafeBrowsing(android.content.Context p0, android.webkit.ValueCallback<java.lang.Boolean> p1) {
        throw new droiduin.NotImplemented("android.webkit.WebView#startSafeBrowsing(android.content.Context,android.webkit.ValueCallback)");
    }
    public void stopLoading() {
        navigate(WebViewHost.NAV_STOP);
    }
    public void zoomBy(float p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#zoomBy(float)");
    }
    public boolean zoomIn() {
        throw new droiduin.NotImplemented("android.webkit.WebView#zoomIn()");
    }
    public boolean zoomOut() {
        throw new droiduin.NotImplemented("android.webkit.WebView#zoomOut()");
    }
    public static interface FindListener {
        public void onFindResultReceived(int p0, int p1, boolean p2);
    }
    private static final String TAG = "WebView";

    private final int mId;
    private final WebViewSettings mSettings;
    private final JavascriptBridge mBridge;
    /** Between {@code onPause} and {@code onResume}. */
    private boolean mPaused;
    private final float mDensity;
    private boolean mCreated;
    private boolean mDestroyed;
    private boolean mLoggedMissing;
    private WebViewClient mClient;
    private WebChromeClient mChromeClient;
    private DownloadListener mDownloadListener;
    private FindListener mFindListener;
    private String mUrl;
    private String mTitle;
    private int mProgress = 100;
    /** {@link #getContentHeight}, CSS px, and when it was last asked for (ms, uptime). */
    private int mContentHeight;
    private long mContentHeightAsked;
    private boolean mContentHeightQueued;
    /** The last measure's height spec was not {@code EXACTLY}: the height wraps the page. */
    private boolean mWrapsHeight;
    private static final long CONTENT_HEIGHT_MS = 250;
    private static final String CONTENT_HEIGHT_SCRIPT = "Math.max("
            + "document.documentElement ? document.documentElement.scrollHeight : 0,"
            + "document.body ? document.body.scrollHeight : 0)";
    private int mRendererPriority = RENDERER_PRIORITY_IMPORTANT;
    private boolean mRendererWaivedWhenNotVisible;
    private boolean mCanGoBack;
    private boolean mCanGoForward;
    /** The pointer hovers over the view (between hover enter and exit). */
    private boolean mHovered;
    private int mNextScript = 1;
    private final java.util.HashMap<Integer, ValueCallback<String>> mPendingScripts =
            new java.util.HashMap<>();
    /** PDFs asked for ({@link #printPdf}), by id (from {@link #mNextScript}). */
    private final java.util.HashMap<Integer, ValueCallback<String>> mPendingPdfs =
            new java.util.HashMap<>();
    /** The page as last painted (the helper's frame, see {@link #showFrame}). */
    private Bitmap mFrame;
    /** When the last load was asked for (nanoTime), until its first frame; 0 after. */
    private long mLoadStarted;
    // The current press: its button and click count (for double clicks).
    private int mButton;
    private int mClicks;
    private long mLastDownTime;
    private float mLastDownX;
    private float mLastDownY;
    private Paint mPlaceholderPaint;

    /** Creates the browser on first use; false if Chromium is unavailable. */
    private boolean ensureCreated() {
        if (mCreated) {
            return true;
        }
        if (mDestroyed || !WebViewHost.start()) {
            if (!mLoggedMissing) {
                mLoggedMissing = true;
                String why = WebViewHost.error();
                Log.w(TAG, "The WebView component is "
                        + (why != null ? "unavailable (" + why + ")" : "not installed")
                        + "; showing a placeholder");
            }
            invalidate();
            return false;
        }
        mCreated = true;
        mLoadStarted = System.nanoTime();
        WebViewHost.nCreate(mId, Math.max(1, getWidth()), Math.max(1, getHeight()), mDensity,
                mSettings.hostFlags(), mSettings.hostFontSizes(), mSettings.getUserAgentString());
        if (mPaused) {
            WebViewHost.nPause(mId, true);
        }
        return true;
    }

    private void setPaused(boolean paused) {
        if (mPaused != paused) {
            mPaused = paused;
            if (mCreated) {
                WebViewHost.nPause(mId, paused);
            }
        }
    }

    /** See {@link WebViewHost#bridgeContext} (JavaBridge thread). */
    String bridgeContext() {
        StringBuilder out = new StringBuilder(mSettings.getDomStorageEnabled() ? "1" : "0");
        mBridge.describe(out);
        return out.toString();
    }

    /** See {@link WebViewHost#bridgeCall} (JavaBridge thread). */
    Object bridgeCall(String object, String method, Object[] args) {
        return mBridge.call(object, method, args);
    }

    private void navigate(int op) {
        if (mCreated) {
            if (op != WebViewHost.NAV_STOP) {
                mLoadStarted = System.nanoTime();
            }
            WebViewHost.nNavigate(mId, op);
        }
    }

    private void onSettingsChanged() {
        if (mCreated) {
            WebViewHost.nConfigure(mId, mSettings.hostFlags(), mSettings.hostFontSizes(),
                    mSettings.getUserAgentString());
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (mCreated) {
            WebViewHost.nResize(mId, Math.max(1, w), Math.max(1, h), mDensity);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!WebViewHost.available()) {
            drawPlaceholder(canvas);
            return;
        }
        if (mFrame != null) {
            canvas.drawBitmap(mFrame, 0, 0, null);
        } else {
            canvas.drawColor(Color.WHITE);
        }
    }

    private void drawPlaceholder(Canvas canvas) {
        canvas.drawColor(0xffeeeeee);
        if (mPlaceholderPaint == null) {
            mPlaceholderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mPlaceholderPaint.setColor(0xff444444);
            mPlaceholderPaint.setTextAlign(Paint.Align.CENTER);
            mPlaceholderPaint.setTextSize(14 * mDensity);
        }
        float x = getWidth() / 2f;
        float y = getHeight() / 2f;
        String why = WebViewHost.chromiumVersion() == null
                ? "The WebView component is missing." : "The WebView component stopped.";
        canvas.drawText(why, x, y - 10 * mDensity, mPlaceholderPaint);
        canvas.drawText("Click to open Droiduin Hub's Components page.", x, y + 12 * mDensity,
                mPlaceholderPaint);
    }

    private void openComponentsPage() {
        Log.i(TAG, "Opening the hub's Components page");
        try {
            getContext().startActivity(new Intent(android.provider.Settings.ACTION_WEBVIEW_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot open the hub: " + e);
        }
    }

    /** Shows the helper's newest frame: {@link #mFrame} draws it from now on. */
    private void showFrame() {
        if (mDestroyed) {
            return;
        }
        long started = System.nanoTime();
        long result = showFrame(mFrame);
        if (result > 0) {
            // A new size: a bitmap that fits it.
            int w = (int) (result >>> 32);
            int h = (int) result;
            long handle = WebViewHost.nFrameBitmap(w, h);
            if (handle == 0) {
                return;
            }
            mFrame = Bitmap.fromDecode(handle, new int[] {w, h, 0, 0}, false,
                    Bitmap.defaultDensity());
            result = showFrame(mFrame);
        }
        if (result != 0) {
            return;
        }
        invalidate();
        if (mLoadStarted != 0 && mProgress == 100) {
            long now = System.nanoTime();
            Log.i(TAG, "Frame " + mFrame.getWidth() + "x" + mFrame.getHeight() + " "
                    + (now - mLoadStarted) / 1_000_000 + " ms after the load (shown in "
                    + (now - started) / 1000 + " us)");
            mLoadStarted = 0;
        }
    }

    /**
     * Asks the page for its height; while drawing, at most every {@link #CONTENT_HEIGHT_MS},
     * with one trailing ask so the last change is seen. A new height lays the view out again
     * when its height wraps the content ({@link #onMeasure}).
     */
    private void measureContentHeight(boolean now) {
        long wait = mContentHeightAsked + CONTENT_HEIGHT_MS - android.os.SystemClock.uptimeMillis();
        if (!now && wait > 0) {
            if (!mContentHeightQueued) {
                mContentHeightQueued = true;
                postDelayed(mMeasureContentHeight, wait);
            }
            return;
        }
        mContentHeightAsked = android.os.SystemClock.uptimeMillis();
        evaluateJavascript(CONTENT_HEIGHT_SCRIPT, value -> {
            int height;
            try {
                height = (int) Double.parseDouble(value);
            } catch (NumberFormatException | NullPointerException e) {
                return; // No document yet: keep the last height.
            }
            if (height != mContentHeight) {
                mContentHeight = height;
                if (mWrapsHeight) {
                    requestLayout();
                }
            }
        });
    }

    private final Runnable mMeasureContentHeight = () -> {
        mContentHeightQueued = false;
        if (!mDestroyed) {
            measureContentHeight(true);
        }
    };

    /**
     * A height spec other than {@code EXACTLY} (WRAP_CONTENT, or inside a ScrollView) gets the
     * page's content height, at most the spec's size, as AOSP's {@code AwLayoutSizer} does.
     */
    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        int mode = MeasureSpec.getMode(heightMeasureSpec);
        mWrapsHeight = mode != MeasureSpec.EXACTLY;
        if (!mWrapsHeight) {
            return;
        }
        int height = (int) Math.ceil(mContentHeight * mDensity);
        if (mode == MeasureSpec.AT_MOST) {
            height = Math.min(height, MeasureSpec.getSize(heightMeasureSpec));
        }
        setMeasuredDimension(getMeasuredWidth(), height);
    }

    private long showFrame(Bitmap target) {
        return target == null ? WebViewHost.nShowFrame(mId, 0, 0, 0)
                : WebViewHost.nShowFrame(mId, target.nativeHandle(), target.getWidth(),
                        target.getHeight());
    }

    /** An event from the helper, on the main thread (see {@link WebViewHost#onEvent}). */
    void onHostEvent(int kind, int a, int b, String s1, String s2) {
        if (mDestroyed) {
            return;
        }
        switch (kind) {
            case WebViewHost.EV_FRAME:
                showFrame();
                measureContentHeight(false);
                break;
            case WebViewHost.EV_PAGE_STARTED:
                mUrl = s1;
                if (mClient != null) {
                    mClient.onPageStarted(this, s1, null);
                }
                break;
            case WebViewHost.EV_PAGE_FINISHED:
                mProgress = 100;
                measureContentHeight(true);
                if (mClient != null) {
                    mClient.onPageFinished(this, s1);
                }
                break;
            case WebViewHost.EV_PROGRESS:
                mProgress = a;
                if (mChromeClient != null) {
                    mChromeClient.onProgressChanged(this, a);
                }
                break;
            case WebViewHost.EV_TITLE:
                mTitle = s1;
                if (mChromeClient != null) {
                    mChromeClient.onReceivedTitle(this, s1);
                }
                break;
            case WebViewHost.EV_PDF: {
                ValueCallback<String> done = mPendingPdfs.remove(a);
                if (done != null) {
                    done.onReceiveValue(b != 0 ? null : s1);
                }
                break;
            }
            case WebViewHost.EV_CURSOR:
                showCursor(PointerIcon.getSystemIcon(getContext(), a));
                break;
            case WebViewHost.EV_STATE:
                if (s1 != null && !s1.isEmpty()) {
                    mUrl = s1;
                }
                mCanGoBack = (a & 2) != 0;
                mCanGoForward = (a & 4) != 0;
                break;
            case WebViewHost.EV_LOAD_ERROR:
                if (mClient != null) {
                    mClient.onReceivedError(this,
                            new ResourceRequest(s1, b != 0, false, false, "GET"),
                            new ResourceError(errorCode(a), s2));
                }
                break;
            case WebViewHost.EV_SHOULD_OVERRIDE:
                WebViewHost.nReply(a, shouldOverride(s1, b, s2));
                break;
            case WebViewHost.EV_JS_RESULT: {
                ValueCallback<String> callback = mPendingScripts.remove(a);
                if (callback != null) {
                    callback.onReceiveValue(s1);
                }
                break;
            }
            case WebViewHost.EV_CONSOLE: {
                ConsoleMessage.MessageLevel[] levels = {ConsoleMessage.MessageLevel.TIP,
                        ConsoleMessage.MessageLevel.LOG, ConsoleMessage.MessageLevel.WARNING,
                        ConsoleMessage.MessageLevel.ERROR, ConsoleMessage.MessageLevel.DEBUG};
                ConsoleMessage message = new ConsoleMessage(s1, s2, b,
                        levels[Math.max(0, Math.min(a, levels.length - 1))]);
                if (mChromeClient == null || !mChromeClient.onConsoleMessage(message)) {
                    Log.i("chromium", "[INFO:CONSOLE(" + b + ")] \"" + s1 + "\", source: " + s2
                            + " (" + b + ")");
                }
                break;
            }
            default:
                break;
        }
    }

    /** {@code shouldOverrideUrlLoading}; without a client, other apps get the main frame. */
    private boolean shouldOverride(String url, int flags, String method) {
        boolean mainFrame = (flags & 1) != 0;
        WebResourceRequest request = new ResourceRequest(url, mainFrame, (flags & 2) != 0,
                (flags & 4) != 0, method);
        if (mClient != null) {
            return mClient.shouldOverrideUrlLoading(this, request);
        }
        if (!mainFrame) {
            return false;
        }
        try {
            getContext().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Log.w(TAG, "No app for " + url + ": " + e);
        }
        return true;
    }

    /** {@code WebViewClient.ERROR_*} for a Chromium net error. */
    private static int errorCode(int net) {
        switch (net) {
            case -105: // NAME_NOT_RESOLVED
            case -137: // NAME_RESOLUTION_FAILED
                return WebViewClient.ERROR_HOST_LOOKUP;
            case -100: // CONNECTION_CLOSED
            case -101: // CONNECTION_RESET
            case -102: // CONNECTION_REFUSED
            case -104: // CONNECTION_FAILED
            case -106: // INTERNET_DISCONNECTED
            case -109: // ADDRESS_UNREACHABLE
                return WebViewClient.ERROR_CONNECT;
            case -7: // TIMED_OUT
            case -118: // CONNECTION_TIMED_OUT
                return WebViewClient.ERROR_TIMEOUT;
            case -6: // FILE_NOT_FOUND
                return WebViewClient.ERROR_FILE_NOT_FOUND;
            case -300: // INVALID_URL
                return WebViewClient.ERROR_BAD_URL;
            case -301: // DISALLOWED_URL_SCHEME
            case -302: // UNKNOWN_URL_SCHEME
                return WebViewClient.ERROR_UNSUPPORTED_SCHEME;
            case -310: // TOO_MANY_REDIRECTS
                return WebViewClient.ERROR_REDIRECT_LOOP;
            default:
                return net <= -200 && net > -300 ? WebViewClient.ERROR_FAILED_SSL_HANDSHAKE
                        : WebViewClient.ERROR_UNKNOWN;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!WebViewHost.available()) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                openComponentsPage();
            }
            return true;
        }
        if (!mCreated) {
            return super.onTouchEvent(event);
        }
        int x = (int) event.getX();
        int y = (int) event.getY();
        int meta = event.getMetaState();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!isFocused()) {
                    requestFocus();
                }
                mButton = button(event.getButtonState());
                long now = event.getEventTime();
                boolean again = now - mLastDownTime < 500
                        && Math.abs(event.getX() - mLastDownX) < 4 * mDensity
                        && Math.abs(event.getY() - mLastDownY) < 4 * mDensity;
                mClicks = again ? Math.min(mClicks + 1, 3) : 1;
                mLastDownTime = now;
                mLastDownX = event.getX();
                mLastDownY = event.getY();
                WebViewHost.nMouse(mId, WebViewHost.MOUSE_DOWN, x, y, mButton, mClicks, meta, 0, 0);
                break;
            case MotionEvent.ACTION_MOVE:
                WebViewHost.nMouse(mId, WebViewHost.MOUSE_MOVE, x, y, mButton, 0, meta, 0, 0);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                WebViewHost.nMouse(mId, WebViewHost.MOUSE_UP, x, y, mButton, mClicks, meta, 0, 0);
                break;
            default:
                break;
        }
        return true;
    }

    private static int button(int state) {
        if ((state & MotionEvent.BUTTON_SECONDARY) != 0) {
            return WebViewHost.BUTTON_RIGHT;
        }
        if ((state & MotionEvent.BUTTON_TERTIARY) != 0) {
            return WebViewHost.BUTTON_MIDDLE;
        }
        return WebViewHost.BUTTON_LEFT;
    }

    /**
     * The page's cursor: the view's pointer icon, which the window resolves on the next hover
     * move. Chromium answers a move after the window resolved it, so while the pointer is
     * over the view the cursor changes now (as Android's {@code setPointerIcon} refreshes it).
     */
    private void showCursor(PointerIcon icon) {
        setPointerIcon(icon);
        if (!mHovered) {
            return;
        }
        ViewParent parent = getParent();
        while (parent instanceof android.view.View v) {
            parent = v.getParent();
        }
        if (parent instanceof droiduin.view.ViewRoot root) {
            droiduin.display.Cursor.show(root, icon);
        }
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        if (!mCreated) {
            return super.onGenericMotionEvent(event);
        }
        int x = (int) event.getX();
        int y = (int) event.getY();
        int meta = event.getMetaState();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_HOVER_ENTER:
            case MotionEvent.ACTION_HOVER_MOVE:
                mHovered = true;
                WebViewHost.nMouse(mId, WebViewHost.MOUSE_MOVE, x, y, 0, 0, meta, 0, 0);
                return true;
            case MotionEvent.ACTION_HOVER_EXIT:
                mHovered = false;
                WebViewHost.nMouse(mId, WebViewHost.MOUSE_LEAVE, x, y, 0, 0, meta, 0, 0);
                return true;
            case MotionEvent.ACTION_SCROLL: {
                // One wheel notch scrolls about 50 dp, as in desktop Chromium.
                float step = 50 * mDensity;
                int dx = Math.round(-event.getAxisValue(MotionEvent.AXIS_HSCROLL) * step);
                int dy = Math.round(event.getAxisValue(MotionEvent.AXIS_VSCROLL) * step);
                WebViewHost.nMouse(mId, WebViewHost.MOUSE_WHEEL, x, y, 0, 0, meta, dx, dy);
                return true;
            }
            default:
                return super.onGenericMotionEvent(event);
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        return forwardKey(WebViewHost.KEY_DOWN, keyCode, event) || super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        return forwardKey(WebViewHost.KEY_UP, keyCode, event) || super.onKeyUp(keyCode, event);
    }

    /**
     * Sends a key to the page, except the system's: Back stays the app's, and so does Escape,
     * which Droiduin falls back to Back when unhandled (phones have no Escape key).
     */
    private boolean forwardKey(int kind, int keyCode, KeyEvent event) {
        if (!mCreated) {
            return false;
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
            case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_APP_SWITCH:
            case KeyEvent.KEYCODE_POWER:
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_MUTE:
                return false;
            default:
                break;
        }
        WebViewHost.nKey(mId, kind, keyCode, event.getUnicodeChar(), event.getMetaState(),
                event.getRepeatCount() > 0);
        return true;
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, android.graphics.Rect previous) {
        super.onFocusChanged(gainFocus, direction, previous);
        if (mCreated) {
            WebViewHost.nFocus(mId, gainFocus);
        }
    }

    /** A request as the client callbacks see it. */
    private static final class ResourceRequest implements WebResourceRequest {
        private final Uri mUrl;
        private final boolean mMainFrame;
        private final boolean mGesture;
        private final boolean mRedirect;
        private final String mMethod;

        ResourceRequest(String url, boolean mainFrame, boolean gesture, boolean redirect,
                String method) {
            mUrl = Uri.parse(url != null ? url : "");
            mMainFrame = mainFrame;
            mGesture = gesture;
            mRedirect = redirect;
            mMethod = method != null && !method.isEmpty() ? method : "GET";
        }

        @Override
        public String getMethod() {
            return mMethod;
        }

        @Override
        public java.util.Map<String, String> getRequestHeaders() {
            return java.util.Collections.emptyMap();
        }

        @Override
        public Uri getUrl() {
            return mUrl;
        }

        @Override
        public boolean hasGesture() {
            return mGesture;
        }

        @Override
        public boolean isForMainFrame() {
            return mMainFrame;
        }

        @Override
        public boolean isRedirect() {
            return mRedirect;
        }
    }

    private static final class ResourceError extends WebResourceError {
        private final int mCode;
        private final String mDescription;

        ResourceError(int code, String description) {
            mCode = code;
            mDescription = description != null ? description : "";
        }

        @Override
        public CharSequence getDescription() {
            return mDescription;
        }

        @Override
        public int getErrorCode() {
            return mCode;
        }
    }

    public static class HitTestResult {
        @Deprecated public static final int ANCHOR_TYPE = 1;
        public static final int EDIT_TEXT_TYPE = 9;
        public static final int EMAIL_TYPE = 4;
        public static final int GEO_TYPE = 3;
        @Deprecated public static final int IMAGE_ANCHOR_TYPE = 6;
        public static final int IMAGE_TYPE = 5;
        public static final int PHONE_TYPE = 2;
        public static final int SRC_ANCHOR_TYPE = 7;
        public static final int SRC_IMAGE_ANCHOR_TYPE = 8;
        public static final int UNKNOWN_TYPE = 0;
        HitTestResult() {
        }
        public String getExtra() {
            throw new droiduin.NotImplemented("android.webkit.WebView.HitTestResult#getExtra()");
        }
        public int getType() {
            throw new droiduin.NotImplemented("android.webkit.WebView.HitTestResult#getType()");
        }
    }
    @Deprecated public static interface PictureListener {
        @Deprecated public void onNewPicture(android.webkit.WebView p0, android.graphics.Picture p1);
    }
    public abstract static class VisualStateCallback {
        public VisualStateCallback() {
        }
        public abstract void onComplete(long p0);
    }
    public class WebViewTransport {
        public WebViewTransport() {
            throw new droiduin.NotImplemented("android.webkit.WebView.WebViewTransport#<init>()");
        }
        public android.webkit.WebView getWebView() {
            throw new droiduin.NotImplemented("android.webkit.WebView.WebViewTransport#getWebView()");
        }
        public void setWebView(android.webkit.WebView p0) {
            throw new droiduin.NotImplemented("android.webkit.WebView.WebViewTransport#setWebView(android.webkit.WebView)");
        }
    }
}
