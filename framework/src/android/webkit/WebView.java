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
 * a placeholder; clicking its text opens the hub's Components page. When the helper stops,
 * the view reports {@code onRenderProcessGone} and, unless the app handles it, reloads its
 * page in a new helper ({@link #onHelperGone}); the session history starts over.
 *
 * <p>Implemented: loading (URLs with extra headers, data, data with a base URL), reload,
 * stop, back/forward, clearing the cache and history, URL, title and progress,
 * {@code evaluateJavascript}, {@code addJavascriptInterface} ({@link JavascriptBridge}), the
 * settings {@link WebViewSettings} lists, the main {@link WebViewClient} and
 * {@link WebChromeClient} callbacks, touch (fingers, and the primary button's finger
 * gestures, as touches whose taps, drag scrolls and flings Chromium makes, as Android's
 * WebView forwards any tool type but a mouse: {@link #onTouchEvent}), mouse, wheel, touchpad
 * scroll (with Chromium's own fling) and key input (and {@code <select>}
 * popups, drawn into the page's frames), the page's cursor (as the view's
 * {@link PointerIcon}), focus, size and density, copy, cut, paste and select all through
 * the app's clipboard (the keys, and a right click's context menu: see {@link #onEditKey}), a height that wraps the page's content
 * ({@link #onMeasure}), {@code onPause} and {@code pauseTimers}, the
 * renderer priority policy (stored) and {@code saveState}/{@code restoreState} (nothing saved),
 * find in page, the page scale ({@code zoomBy} and friends), JavaScript dialogs (the
 * {@link WebChromeClient}'s, else {@link JsDialogHelper}'s), pages' camera and microphone
 * requests ({@link WebPermissionRequest}), certificate errors and HTTP
 * authentication (asked of the {@link WebViewClient}), the session history and the current
 * page's certificate (as the helper last reported them), {@code postUrl}, hit testing (the
 * element under the last press, asked of the page as Chromium does asynchronously) and
 * {@code postWebMessage} without ports. Message channels, printing, web archives, the
 * renderer process API and safe browsing still throw.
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
        mSettings = new WebViewSettings(this::onSettingsChanged, p0);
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
        if (p0 == 0 || (p0 == -1 && mCanGoBack) || (p0 == 1 && mCanGoForward)) {
            return true;
        }
        int target = mHistory.getCurrentIndex() + p0;
        return mHistory.getCurrentIndex() >= 0 && target >= 0 && target < mHistory.getSize();
    }
    public boolean canGoForward() {
        return mCanGoForward;
    }
    @Deprecated public boolean canZoomIn() {
        return MAX_PAGE_SCALE - mPageScale > ZOOM_EPSILON;
    }
    @Deprecated public boolean canZoomOut() {
        return mPageScale - 1f > ZOOM_EPSILON;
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
        mFindText = null;
        if (mCreated) {
            WebViewHost.nStopFinding(mId, true);
        }
    }
    /** Forgets the certificate errors pages were let past (for every WebView, as Chromium). */
    public void clearSslPreferences() {
        if (WebViewHost.running()) {
            WebViewHost.nClearSslPreferences();
        }
    }
    /** Shows a blank view until the next frame (as Chromium, which skips the old picture). */
    @Deprecated public void clearView() {
        mFrame = null;
        invalidate();
    }
    public android.webkit.WebBackForwardList copyBackForwardList() {
        return mHistory.clone();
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
        for (Runnable fire : mVisualStateCallbacks) {
            removeCallbacks(fire);
        }
        mVisualStateCallbacks.clear();
        for (ValueCallback<String> printed : mPendingPdfs.values()) {
            printed.onReceiveValue("the WebView was destroyed");
        }
        mPendingPdfs.clear();
        mPermissionRequests.clear();
        mFrame = null;
    }
    public static void disableWebView() {
        throw new droiduin.NotImplemented("android.webkit.WebView#disableWebView()");
    }
    public void documentHasImages(android.os.Message p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#documentHasImages(android.os.Message)");
    }
    /**
     * Accepted, without effect: this view draws the helper's frames, which hold the visible
     * part of the page; a whole-document draw (for printing or a capture) is not available.
     */
    public static void enableSlowWholeDocumentDraw() {
    }
    /**
     * As Android's WebView: with JavaScript off the script does not run (Blink's
     * {@code V8ScriptRunner::CompileAndRunScript} skips it while scripts are disabled) and the
     * callback gets the JSON {@code "null"}; the call still brings up the page's browser.
     */
    public void evaluateJavascript(String p0, android.webkit.ValueCallback<java.lang.String> p1) {
        if (!mSettings.getJavaScriptEnabled()) {
            ensureCreated();
            if (p1 != null) {
                WebViewHost.post(() -> p1.onReceiveValue("null"));
            }
            return;
        }
        evaluate(p0, p1);
    }

    /**
     * Runs {@code script} in the page whatever the JavaScript setting (the view's own queries,
     * which Chromium answers natively on Android); the callback gets its result as JSON.
     */
    private void evaluate(String p0, android.webkit.ValueCallback<java.lang.String> p1) {
        if (!ensureCreated()) {
            if (p1 != null) {
                // Chromium's answer for no result: the JSON "null", never a Java null.
                WebViewHost.post(() -> p1.onReceiveValue("null"));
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
        if (p0 == null) {
            throw new NullPointerException("addr is null");
        }
        return FindAddress.findAddress(p0);
    }
    /** Starts the search and returns 0, as Chromium: the count arrives at the find listener. */
    @Deprecated public int findAll(String p0) {
        findAllAsync(p0);
        return 0;
    }
    public void findAllAsync(String p0) {
        if (p0 == null || p0.isEmpty() || !ensureCreated()) {
            clearMatches();
            FindListener listener = mFindListener;
            if (listener != null) {
                WebViewHost.post(() -> listener.onFindResultReceived(0, 0, true));
            }
            return;
        }
        mFindText = p0;
        WebViewHost.nFind(mId, p0, true, false);
    }
    public void findNext(boolean p0) {
        if (mFindText != null && mCreated) {
            WebViewHost.nFind(mId, mFindText, p0, true);
        }
    }
    public void flingScroll(int p0, int p1) {
        throw new droiduin.NotImplemented("android.webkit.WebView#flingScroll(int,int)");
    }
    @Deprecated public void freeMemory() {
        throw new droiduin.NotImplemented("android.webkit.WebView#freeMemory()");
    }
    /** The current page's certificate, null without one (as the helper last reported it). */
    public android.net.http.SslCertificate getCertificate() {
        return mCertificate;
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
    /**
     * What was under the last press: the page reports it shortly after the press (Chromium's
     * hit test data is asynchronous too), so a long press or context menu sees it.
     */
    public android.webkit.WebView.HitTestResult getHitTestResult() {
        HitTestResult result = new HitTestResult();
        result.setType(mHitType);
        result.setExtra(mHitExtra);
        return result;
    }
    @Deprecated public String[] getHttpAuthUsernamePassword(String p0, String p1) {
        return WebViewDatabase.getInstance(getContext()).getHttpAuthUsernamePassword(p0, p1);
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
    /** Physical pixels per CSS pixel: the density times the page scale. */
    @Deprecated public float getScale() {
        return mDensity * mPageScale;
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
    /** Null, what Android gives where a renderer can't be told apart: the helper owns them. */
    public android.webkit.WebViewRenderProcess getWebViewRenderProcess() {
        return null;
    }
    public android.webkit.WebViewRenderProcessClient getWebViewRenderProcessClient() {
        return mRenderProcessClient;
    }
    public void goBack() {
        navigate(WebViewHost.NAV_BACK);
    }
    public void goBackOrForward(int p0) {
        if (!canGoBackOrForward(p0)) {
            return;
        }
        if (p0 == -1) {
            goBack();
        } else if (p0 == 1) {
            goForward();
        } else if (p0 != 0) {
            // CEF has no "go to offset"; the page's history does it.
            mLoadStarted = System.nanoTime();
            WebViewHost.nEvaluate(mId, 0, "history.go(" + p0 + ")");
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
        loaded(() -> loadDataWithBaseURL(p0, p1, p2, p3, p4));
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
        loaded(() -> loadUrl(p0, p1));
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
    /** Obsolete in AOSP: true, as its old implementation defaulted to. */
    @Deprecated public boolean overlayHorizontalScrollbar() {
        return true;
    }
    /** Obsolete in AOSP: false, as its old implementation defaulted to. */
    @Deprecated public boolean overlayVerticalScrollbar() {
        return false;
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
    /** POSTs {@code p1} as a form to a network URL; other URLs are loaded instead (as AOSP). */
    public void postUrl(String p0, byte[] p1) {
        if (!URLUtil.isNetworkUrl(p0)) {
            loadUrl(p0);
            return;
        }
        if (!ensureCreated()) {
            return;
        }
        mLoadStarted = System.nanoTime();
        WebViewHost.nPostUrl(mId, p0, p1 != null ? p1 : new byte[0]);
    }
    /**
     * Calls back once a frame drawn after this call is shown: the next frame from the helper,
     * or, when the page does not change (no frame comes), after {@link #VISUAL_STATE_MS}.
     */
    public void postVisualStateCallback(long p0, android.webkit.WebView.VisualStateCallback p1) {
        if (p1 == null) {
            return;
        }
        Runnable fire = new Runnable() {
            @Override
            public void run() {
                if (mVisualStateCallbacks.remove(this)) {
                    p1.onComplete(p0);
                }
            }
        };
        mVisualStateCallbacks.add(fire);
        postDelayed(fire, VISUAL_STATE_MS);
    }
    /**
     * Dispatches a {@code message} event with the data to the main frame's window, when its
     * origin matches {@code p1} ({@code *} or empty for any). Messages that transfer ports
     * need message channels, which are not available.
     */
    public void postWebMessage(android.webkit.WebMessage p0, android.net.Uri p1) {
        WebMessagePort[] ports = p0.getPorts();
        if (ports != null && ports.length > 0) {
            throw new droiduin.NotImplemented(
                    "android.webkit.WebView#postWebMessage(android.webkit.WebMessage,android.net.Uri) with ports");
        }
        String target = p1 != null ? p1.toString() : "*";
        if (!ensureCreated()) {
            return;
        }
        String script = "(function(t,d){if(t!=='*'&&t!==''&&t.replace(/\\/$/,'')!==location.origin)"
                + "return;window.dispatchEvent(new MessageEvent('message',{data:d,origin:''}));})("
                + org.json.JSONObject.quote(target) + ","
                + (p0.getData() != null ? org.json.JSONObject.quote(p0.getData()) : "null") + ")";
        WebViewHost.nEvaluate(mId, 0, script);
    }
    public void reload() {
        navigate(WebViewHost.NAV_RELOAD);
    }
    public void removeJavascriptInterface(String p0) {
        mBridge.remove(p0);
    }
    /** The link under the last press: {@code url}, {@code title} and {@code src} (image). */
    public void requestFocusNodeHref(android.os.Message p0) {
        if (p0 == null) {
            return;
        }
        android.os.Bundle data = p0.getData();
        data.putString("url", mHitHref);
        data.putString("title", mHitAnchorText);
        data.putString("src", mHitImageSrc);
        p0.setData(data);
        p0.sendToTarget();
    }
    /** The image under the last press: {@code url}. */
    public void requestImageRef(android.os.Message p0) {
        if (p0 == null) {
            return;
        }
        android.os.Bundle data = p0.getData();
        data.putString("url", mHitImageSrc);
        p0.setData(data);
        p0.sendToTarget();
    }
    /** Null, the documented result when nothing is restored: {@link #saveState} saves nothing. */
    public android.webkit.WebBackForwardList restoreState(android.os.Bundle p0) {
        return null;
    }
    public void resumeTimers() {
        WebViewHost.pauseTimers(false);
    }
    /** Does nothing: WebViews no longer save passwords (as in Chromium). */
    @Deprecated public void savePassword(String p0, String p1, String p2) {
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
    /** Does nothing: the certificate is the page's (as in Chromium). */
    @Deprecated public void setCertificate(android.net.http.SslCertificate p0) {
    }
    public static void setDataDirectorySuffix(String p0) {
        WebViewHost.setSuffix(p0);
    }
    public void setDownloadListener(android.webkit.DownloadListener p0) {
        mDownloadListener = p0;
    }
    public void setFindListener(android.webkit.WebView.FindListener p0) {
        mFindListener = p0;
    }
    /** No effect, as in AOSP. */
    @Deprecated public void setHorizontalScrollbarOverlay(boolean p0) {
    }
    @Deprecated public void setHttpAuthUsernamePassword(String p0, String p1, String p2, String p3) {
        WebViewDatabase.getInstance(getContext()).setHttpAuthUsernamePassword(p0, p1, p2, p3);
    }
    public void setInitialScale(int p0) {
    }
    @Deprecated public void setMapTrackballToArrowKeys(boolean p0) {
        throw new droiduin.NotImplemented("android.webkit.WebView#setMapTrackballToArrowKeys(boolean)");
    }
    public void setNetworkAvailable(boolean p0) {
    }
    /**
     * Told of each new frame, with a null picture: what Chromium passes apps targeting API 18
     * or later (pictures are not captured here for older ones either).
     */
    @Deprecated public void setPictureListener(android.webkit.WebView.PictureListener p0) {
        mPictureListener = p0;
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
    /** No effect, as in AOSP. */
    @Deprecated public void setVerticalScrollbarOverlay(boolean p0) {
    }
    public void setWebChromeClient(android.webkit.WebChromeClient p0) {
        mChromeClient = p0;
    }
    public static void setWebContentsDebuggingEnabled(boolean p0) {
    }
    public void setWebViewClient(android.webkit.WebViewClient p0) {
        mClient = p0;
        boolean intercepts = overridesShouldInterceptRequest(p0);
        if (intercepts != mIntercepts) {
            mIntercepts = intercepts;
            onSettingsChanged();
        }
    }
    /** Stored only: renderers that stop responding are not reported yet. */
    public void setWebViewRenderProcessClient(java.util.concurrent.Executor p0, android.webkit.WebViewRenderProcessClient p1) {
        if (p0 == null) {
            throw new IllegalArgumentException("executor cannot be null");
        }
        if (p1 == null) {
            throw new IllegalArgumentException("webViewRenderProcessClient cannot be null");
        }
        mRenderProcessClient = p1;
    }
    public void setWebViewRenderProcessClient(android.webkit.WebViewRenderProcessClient p0) {
        mRenderProcessClient = p0;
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
    /** Scales the page by {@code p0}, within the page scale limits (1 to {@link #MAX_PAGE_SCALE}). */
    public void zoomBy(float p0) {
        if (p0 < 0.01f) {
            throw new IllegalArgumentException("zoomFactor must be greater than 0.01.");
        }
        if (p0 > 100.0f) {
            throw new IllegalArgumentException("zoomFactor must be less than 100.");
        }
        setPageScale(mPageScale * p0);
    }
    public boolean zoomIn() {
        if (!canZoomIn()) {
            return false;
        }
        zoomBy(1.25f);
        return true;
    }
    public boolean zoomOut() {
        if (!canZoomOut()) {
            return false;
        }
        zoomBy(0.8f);
        return true;
    }
    public static interface FindListener {
        public void onFindResultReceived(int p0, int p1, boolean p2);
    }
    private static final String TAG = "WebView";

    private final int mId;
    private final WebViewSettings mSettings;
    private final JavascriptBridge mBridge;
    private final WebMessageListeners mMessageListeners = new WebMessageListeners();
    /** Between {@code onPause} and {@code onResume}. */
    private boolean mPaused;
    private final float mDensity;
    private boolean mCreated;
    private boolean mDestroyed;
    private boolean mLoggedMissing;
    private volatile WebViewClient mClient;
    /** {@link #mClient} overrides {@code shouldInterceptRequest}: requests are offered to it. */
    private boolean mIntercepts;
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
    private WebViewRenderProcessClient mRenderProcessClient;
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
    // A touchpad two-finger scroll: the cursor it started at, sub-pixel remainders, the
    // fingers' velocity (for the fling) and whether a scroll update went out yet.
    private int mSwipeX;
    private int mSwipeY;
    private float mSwipeRestX;
    private float mSwipeRestY;
    private boolean mSwipeBegun;
    private android.view.VelocityTracker mSwipeVelocity;
    private Paint mPlaceholderPaint;
    /** The search of {@link #findAllAsync}, until {@link #clearMatches}. */
    private String mFindText;
    /** The page scale ({@link #zoomBy}); 1 is none. */
    private float mPageScale = 1f;
    private static final float MAX_PAGE_SCALE = 5f;
    private static final float ZOOM_EPSILON = 0.001f;
    /** The session history and the current page's certificate, as last reported. */
    private SessionHistory mHistory = SessionHistory.EMPTY;
    private android.net.http.SslCertificate mCertificate;
    /** What was under the last press ({@link #getHitTestResult}, {@link #requestFocusNodeHref}). */
    private int mHitType = HitTestResult.UNKNOWN_TYPE;
    private String mHitExtra;
    private String mHitHref;
    private String mHitAnchorText;
    private String mHitImageSrc;
    /** Hosts and realms asked for credentials before ({@link HttpAuthHandler}). */
    private final java.util.HashSet<String> mAuthAsked = new java.util.HashSet<>();
    /** Permission requests the app has not answered, by id. */
    private final java.util.HashMap<Integer, WebPermissionRequest> mPermissionRequests =
            new java.util.HashMap<>();
    @SuppressWarnings("deprecation")
    private PictureListener mPictureListener;
    private final java.util.ArrayList<Runnable> mVisualStateCallbacks = new java.util.ArrayList<>();
    private static final long VISUAL_STATE_MS = 100;

    /** The app's last load, to repeat in a new helper, and the URL its page started at. */
    private Runnable mLastLoad;
    private String mLastLoadUrl;

    private void loaded(Runnable load) {
        mLastLoad = load;
        mLastLoadUrl = null;
    }

    /**
     * The helper stopped (main thread; {@link WebViewHost#stopped}): the browser is gone.
     * Pending results resolve empty, the client hears {@code onRenderProcessGone}, and unless it
     * handles that (it then owns the view's fate, as on Android) the view reloads its page in
     * a new helper when {@code recover}: the app's last load if the page is still the one it
     * opened, else the current URL.
     */
    void onHelperGone(boolean recover) {
        invalidate();
        if (!mCreated || mDestroyed) {
            return;
        }
        mCreated = false;
        mProgress = 100;
        for (ValueCallback<String> pending : mPendingScripts.values()) {
            pending.onReceiveValue("null");
        }
        mPendingScripts.clear();
        for (ValueCallback<String> printed : mPendingPdfs.values()) {
            printed.onReceiveValue("Chromium stopped");
        }
        mPendingPdfs.clear();
        final int priority = mRendererPriority;
        RenderProcessGoneDetail detail = new RenderProcessGoneDetail() {
            @Override
            public boolean didCrash() {
                return true;
            }

            @Override
            public int rendererPriorityAtExit() {
                return priority;
            }
        };
        boolean handled = mClient != null && mClient.onRenderProcessGone(this, detail);
        Log.w(TAG, "onRenderProcessGone: " + (handled ? "handled by the app"
                : recover ? "reloading " + mUrl : "Chromium is unavailable"));
        if (handled || !recover || mDestroyed) {
            return;
        }
        String url = mUrl;
        Runnable last = mLastLoad;
        if (last != null && (url == null || url.equals(mLastLoadUrl))) {
            last.run();
        } else if (url != null) {
            loadUrl(url);
        } else {
            ensureCreated();
        }
    }

    /** Creates the browser on first use; false if Chromium is unavailable. */
    private boolean ensureCreated() {
        return createBrowser(0);
    }

    /** Adopts the pending native popup {@code popupId} as this view's browser. */
    private boolean claimPopup(int popupId) {
        return !mCreated && createBrowser(popupId);
    }

    private boolean createBrowser(int popupId) {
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
                hostFlags(), mSettings.hostFontSizes(), mSettings.hostFontFamilies(),
                mSettings.getUserAgentString(), popupId);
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
    String bridgeContext(String origin) {
        StringBuilder out = new StringBuilder(mSettings.getDomStorageEnabled() ? "1" : "0")
                .append(mSettings.supportMultipleWindows() ? "1" : "0");
        mMessageListeners.describe(out.append('\n'), origin);
        mBridge.describe(out);
        return out.toString();
    }

    /** For AndroidX WebKit's {@code addWebMessageListener}. */
    @droiduin.Internal
    public WebMessageListeners webMessageListeners() {
        return mMessageListeners;
    }

    /** {@code sender}: the frame, its origin and the listener's name, a line each. */
    private void onWebMessage(int document, boolean mainFrame, String data, String sender) {
        String[] parts = sender.split("\n", 3);
        mMessageListeners.deliver(this, parts[2], data, parts[1], mainFrame,
                reply -> WebViewHost.nPostWebReply(mId, parts[0], document, parts[2], reply));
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

    private int hostFlags() {
        return mSettings.hostFlags() | (mIntercepts ? WebViewHost.SET_INTERCEPT : 0);
    }

    /**
     * Whether {@code client} overrides either {@code shouldInterceptRequest}, as Chromium's
     * {@code ShouldInterceptRequestMediator} tells; without, the helper never waits for it.
     */
    private static boolean overridesShouldInterceptRequest(WebViewClient client) {
        if (client == null) {
            return false;
        }
        try {
            Class<?> c = client.getClass();
            return c.getMethod("shouldInterceptRequest", WebView.class, String.class)
                            .getDeclaringClass() != WebViewClient.class
                    || c.getMethod("shouldInterceptRequest", WebView.class,
                            WebResourceRequest.class).getDeclaringClass() != WebViewClient.class;
        } catch (NoSuchMethodException e) {
            return true;
        }
    }

    /**
     * The client's {@code shouldInterceptRequest} (a background thread); {@code head} is the
     * method, then a {@code Name: value} line per request header.
     */
    WebResourceResponse shouldIntercept(String url, boolean mainFrame, String head) {
        WebViewClient client = mClient;
        if (client == null) {
            return null;
        }
        String[] lines = head.split("\n");
        java.util.Map<String, String> headers = new java.util.HashMap<>();
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0) {
                headers.put(lines[i].substring(0, colon), lines[i].substring(colon + 1).trim());
            }
        }
        return client.shouldInterceptRequest(this,
                new ResourceRequest(url, mainFrame, false, false, lines[0], headers));
    }

    private void onSettingsChanged() {
        if (mCreated) {
            WebViewHost.nConfigure(mId, hostFlags(), mSettings.hostFontSizes(),
                    mSettings.hostFontFamilies(), mSettings.getUserAgentString());
        }
    }

    @Override
    protected void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // The theme's light or dark may have changed (night mode): see WebViewSettings.
        onSettingsChanged();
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

    private static final String PLACEHOLDER_ACTION =
            "Click here to open Droiduin Hub's Components page.";

    private void drawPlaceholder(Canvas canvas) {
        canvas.drawColor(0xffeeeeee);
        float x = getWidth() / 2f;
        float y = getHeight() / 2f;
        canvas.drawText(placeholderReason(), x, y - 10 * mDensity, placeholderPaint());
        canvas.drawText(PLACEHOLDER_ACTION, x, y + 12 * mDensity, placeholderPaint());
    }

    private Paint placeholderPaint() {
        if (mPlaceholderPaint == null) {
            mPlaceholderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            mPlaceholderPaint.setColor(0xff444444);
            mPlaceholderPaint.setTextAlign(Paint.Align.CENTER);
            mPlaceholderPaint.setTextSize(14 * mDensity);
        }
        return mPlaceholderPaint;
    }

    private static String placeholderReason() {
        return WebViewHost.chromiumVersion() == null
                ? "The WebView component is missing." : "The WebView component stopped.";
    }

    /** Whether ({@code x}, {@code y}) is on the placeholder's text, its click target. */
    private boolean onPlaceholderText(float x, float y) {
        float half = Math.max(placeholderPaint().measureText(placeholderReason()),
                placeholderPaint().measureText(PLACEHOLDER_ACTION)) / 2 + 8 * mDensity;
        float cy = getHeight() / 2f;
        return Math.abs(x - getWidth() / 2f) <= half && y >= cy - 30 * mDensity
                && y <= cy + 22 * mDensity;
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
            if (Log.DIAGNOSTICS) {
                Log.i(TAG, "Frame " + mFrame.getWidth() + "x" + mFrame.getHeight() + " "
                        + (now - mLoadStarted) / 1_000_000 + " ms after the load (shown in "
                        + (now - started) / 1000 + " us)");
            }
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
        evaluate(CONTENT_HEIGHT_SCRIPT, value -> {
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
                onNewFrame();
                break;
            case WebViewHost.EV_PAGE_STARTED:
                mUrl = s1;
                if (mLastLoadUrl == null) {
                    mLastLoadUrl = s1;
                }
                if (mPageScale != 1f) {
                    setPageScale(1f); // A new page starts unscaled.
                }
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
            case WebViewHost.EV_VISITED_HISTORY:
                // Every main-frame commit, within the document too (pushState, a fragment),
                // where it is the only callback besides onPageFinished for a fragment.
                mUrl = s1;
                if (mClient != null) {
                    mClient.doUpdateVisitedHistory(this, s1, a != 0);
                }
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
            case WebViewHost.EV_FIND_RESULT:
                if (mFindListener != null) {
                    int count = b >>> 1;
                    mFindListener.onFindResultReceived(count > 0 ? Math.max(0, a - 1) : 0, count,
                            (b & 1) != 0);
                }
                break;
            case WebViewHost.EV_JS_DIALOG:
                onJsDialog(a, b, s1, s2);
                break;
            case WebViewHost.EV_HTTP_AUTH:
                onHttpAuth(a, b != 0, s1, s2);
                break;
            case WebViewHost.EV_PERMISSION_REQUEST:
                onPermissionRequest(a, b, s1);
                break;
            case WebViewHost.EV_PERMISSION_CANCELED: {
                WebPermissionRequest request = mPermissionRequests.remove(a);
                if (request != null && mChromeClient != null) {
                    mChromeClient.onPermissionRequestCanceled(request);
                }
                break;
            }
            case WebViewHost.EV_MEDIA_ACCESS:
                WebViewHost.capturing(mId, (a & 1) != 0);
                break;
            case WebViewHost.EV_COPIED: {
                android.content.ClipboardManager clipboard = clipboard();
                if (clipboard != null) {
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(null, s1));
                }
                break;
            }
            case WebViewHost.EV_WEB_MESSAGE:
                onWebMessage(a, b != 0, s1, s2);
                break;
            case WebViewHost.EV_CREATE_WINDOW:
                createWindow(s1, (a & 1) != 0, (a & 2) != 0, b);
                break;
            case WebViewHost.EV_CLOSE_WINDOW:
                if (!mDestroyed && mChromeClient != null) {
                    mChromeClient.onCloseWindow(this);
                }
                break;
            case WebViewHost.EV_CONTEXT_MENU:
                mMenuFlags = a;
                try {
                    showContextMenu(b >>> 16, b & 0xffff);
                } finally {
                    mMenuFlags = 0;
                }
                break;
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

    @SuppressWarnings("deprecation")
    private void onNewFrame() {
        if (mPictureListener != null) {
            mPictureListener.onNewPicture(this, null);
        }
        if (!mVisualStateCallbacks.isEmpty()) {
            for (Runnable fire : mVisualStateCallbacks.toArray(new Runnable[0])) {
                removeCallbacks(fire);
                fire.run();
            }
        }
    }

    private void setPageScale(float scale) {
        mPageScale = Math.max(1f, Math.min(MAX_PAGE_SCALE, scale));
        if (mCreated) {
            WebViewHost.nZoom(mId, mPageScale);
        }
    }

    /**
     * A page's dialog (helper protocol kind {@code kind}): the chrome client's, else the
     * default one; without a chrome client it is cancelled, as in Chromium.
     */
    private void onJsDialog(int id, int kind, String message, String defaultText) {
        JsPromptResult result = new JsPromptResult(r -> WebViewHost.nDialogReply(id,
                r.getResult(), ((JsPromptResult) r).getStringResult()));
        if (mChromeClient == null) {
            result.cancel();
            return;
        }
        int type;
        switch (kind) {
            case WebViewHost.DIALOG_CONFIRM:
                type = JsDialogHelper.CONFIRM;
                break;
            case WebViewHost.DIALOG_PROMPT:
                type = JsDialogHelper.PROMPT;
                break;
            case WebViewHost.DIALOG_BEFORE_UNLOAD:
                type = JsDialogHelper.UNLOAD;
                break;
            default:
                type = JsDialogHelper.ALERT;
                break;
        }
        JsDialogHelper helper = new JsDialogHelper(result, type, defaultText, message, mUrl);
        if (!helper.invokeCallback(mChromeClient, this)) {
            helper.showDialog(getContext());
        }
    }

    /** A server or proxy asks for credentials; the client answers (by default it cancels). */
    private void onHttpAuth(int id, boolean proxy, String host, String realm) {
        boolean first = mAuthAsked.add(host + "\n" + realm);
        HttpAuthHandler handler = new HttpAuthHandler() {
            private boolean mAnswered;

            @Override
            public boolean useHttpAuthUsernamePassword() {
                return first;
            }

            @Override
            public void cancel() {
                if (!mAnswered) {
                    mAnswered = true;
                    WebViewHost.nAuthReply(id, null, "");
                }
            }

            @Override
            public void proceed(String username, String password) {
                if (!mAnswered) {
                    mAnswered = true;
                    if (username != null) {
                        mAuthAsked.remove(host + "\n" + realm);
                    }
                    WebViewHost.nAuthReply(id, username, password != null ? password : "");
                }
            }
        };
        if (mClient != null) {
            mClient.onReceivedHttpAuthRequest(this, handler, host, realm);
        } else {
            handler.cancel();
        }
    }

    /**
     * A page asks to use {@code resources} (WebViewHost.RESOURCE_*): the
     * {@link WebChromeClient} decides (by default it denies); without one, denied.
     */
    private void onPermissionRequest(int id, int resources, String origin) {
        WebPermissionRequest request = new WebPermissionRequest(this, id, origin, resources);
        if (mChromeClient == null) {
            request.deny();
            return;
        }
        mPermissionRequests.put(id, request);
        mChromeClient.onPermissionRequest(request);
    }

    /** {@code request} was answered: it can no longer be withdrawn. */
    void permissionAnswered(WebPermissionRequest request) {
        mPermissionRequests.remove(request.id());
    }

    /** A certificate error loading {@code url}; the client decides (by default it cancels). */
    void onSslError(int id, String url, int error, byte[] der) {
        SslErrorHandler handler = new SslErrorHandler() {
            private boolean mAnswered;

            @Override
            public void proceed() {
                answer(true);
            }

            @Override
            public void cancel() {
                answer(false);
            }

            private void answer(boolean proceed) {
                if (!mAnswered) {
                    mAnswered = true;
                    WebViewHost.nSslReply(id, proceed);
                }
            }
        };
        if (mDestroyed || mClient == null) {
            handler.cancel();
            return;
        }
        mClient.onReceivedSslError(this, handler,
                android.net.http.SslError.SslErrorFromChromiumErrorCode(error, certificate(der),
                        url));
    }

    /** The session history changed (see {@link SessionHistory}). */
    void onHistory(int current, String[] urls, String[] originals, String[] titles, byte[] der) {
        if (mDestroyed) {
            return;
        }
        mHistory = new SessionHistory(current, urls, originals, titles);
        mCertificate = certificate(der);
    }

    /** A certificate from its DER encoding; null for none or an unreadable one. */
    private static android.net.http.SslCertificate certificate(byte[] der) {
        if (der == null || der.length == 0) {
            return null;
        }
        try {
            java.security.cert.CertificateFactory factory =
                    java.security.cert.CertificateFactory.getInstance("X.509");
            return new android.net.http.SslCertificate((java.security.cert.X509Certificate)
                    factory.generateCertificate(new java.io.ByteArrayInputStream(der)));
        } catch (java.security.cert.CertificateException | ClassCastException e) {
            Log.w(TAG, "Unreadable certificate: " + e);
            return null;
        }
    }

    /**
     * Asks the page what is at ({@code x}, {@code y}) (view pixels) for
     * {@link #getHitTestResult}: the types and extras of Chromium's WebView hit test data.
     */
    private void hitTest(float x, float y) {
        String script = "(function(x,y){var e=document.elementFromPoint(x,y),a=null,img=null;"
                + "for(var n=e;n;n=n.parentElement){if(!img&&n.tagName==='IMG')img=n;"
                + "if(n.tagName==='A'&&n.href){a=n;break;}}"
                + "var edit=e&&(e.isContentEditable||e.tagName==='TEXTAREA'||(e.tagName==='INPUT'&&"
                + "!/^(button|submit|reset|checkbox|radio|image|file|hidden|range|color)$/i.test(e.type)));"
                + "return [edit?1:0,a?a.href:null,a?a.textContent:null,img?img.src:null];})("
                + (x / mDensity) + "," + (y / mDensity) + ")";
        evaluate(script, value -> {
            try {
                org.json.JSONArray hit = new org.json.JSONArray(value);
                boolean edit = hit.optInt(0) != 0;
                mHitHref = hit.isNull(1) ? null : hit.optString(1);
                mHitAnchorText = hit.isNull(2) ? null : hit.optString(2);
                mHitImageSrc = hit.isNull(3) ? null : hit.optString(3);
                setHitType(edit);
            } catch (org.json.JSONException | NullPointerException e) {
                mHitHref = mHitAnchorText = mHitImageSrc = null;
                mHitType = HitTestResult.UNKNOWN_TYPE;
                mHitExtra = null;
            }
        });
    }

    /** {@link #mHitType} and {@link #mHitExtra} from the last hit, as Chromium types them. */
    private void setHitType(boolean editable) {
        String href = mHitHref;
        mHitExtra = null;
        if (href != null && href.startsWith(SCHEME_TEL)) {
            mHitType = HitTestResult.PHONE_TYPE;
            mHitExtra = Uri.decode(href.substring(SCHEME_TEL.length()));
        } else if (href != null && href.startsWith(SCHEME_MAILTO)) {
            mHitType = HitTestResult.EMAIL_TYPE;
            mHitExtra = Uri.decode(href.substring(SCHEME_MAILTO.length()));
        } else if (href != null && href.startsWith(SCHEME_GEO)) {
            mHitType = HitTestResult.GEO_TYPE;
            mHitExtra = Uri.decode(href.substring(SCHEME_GEO.length()));
        } else if (href != null) {
            mHitType = mHitImageSrc != null ? HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                    : HitTestResult.SRC_ANCHOR_TYPE;
            mHitExtra = mHitImageSrc != null ? mHitImageSrc : href;
        } else if (mHitImageSrc != null) {
            mHitType = HitTestResult.IMAGE_TYPE;
            mHitExtra = mHitImageSrc;
        } else {
            mHitType = editable ? HitTestResult.EDIT_TEXT_TYPE : HitTestResult.UNKNOWN_TYPE;
        }
    }

    /**
     * A page asks for a new window showing {@code url} with multiple windows on: the app's
     * {@code WebChromeClient.onCreateWindow} may hand back a WebView through the message's
     * {@link WebViewTransport}, which then loads the URL. Otherwise the window is not opened,
     * as on Android.
     */
    private void createWindow(final String url, boolean dialog, boolean gesture,
            final int popupId) {
        final WebViewTransport transport = new WebViewTransport();
        android.os.Message message = android.os.Message.obtain(
                new android.os.Handler(android.os.Looper.getMainLooper()) {
                    @Override
                    public void handleMessage(android.os.Message m) {
                        WebView window = transport.getWebView();
                        if (window == null || window == WebView.this || window.mDestroyed) {
                            WebViewHost.nClosePopup(popupId);
                            if (Log.DIAGNOSTICS) {
                                Log.i(TAG, "view " + mId + ": onCreateWindow gave no new WebView");
                            }
                        } else if (window.mCreated) {
                            WebViewHost.nClosePopup(popupId);
                            if (!url.isEmpty()) {
                                window.loadUrl(url);
                            }
                        } else if (!window.claimPopup(popupId)) {
                            WebViewHost.nClosePopup(popupId);
                        }
                    }
                });
        message.obj = transport;
        if (mChromeClient == null || !mChromeClient.onCreateWindow(this, dialog, gesture, message)) {
            WebViewHost.nClosePopup(popupId);
            if (Log.DIAGNOSTICS) {
                Log.i(TAG, "view " + mId + ": new window not opened: "
                        + (mChromeClient == null ? "no WebChromeClient" : "onCreateWindow declined it"));
            }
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
            if (event.getActionMasked() == MotionEvent.ACTION_UP
                    && onPlaceholderText(event.getX(), event.getY())) {
                openComponentsPage();
            }
            return true;
        }
        if (!mCreated) {
            return super.onTouchEvent(event);
        }
        if (event.getClassification() == MotionEvent.CLASSIFICATION_TWO_FINGER_SWIPE) {
            touchpadScroll(event);
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            if (!isFocused()) {
                requestFocus();
            }
            hitTest(event.getX(), event.getY());
        }
        // As Chromium's EventForwarder: a mouse tool type is a mouse, anything else touches.
        if (event.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE) {
            forwardTouch(event);
            return true;
        }
        int x = (int) event.getX();
        int y = (int) event.getY();
        int meta = event.getMetaState();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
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

    /**
     * Fingers as touch points: a press or lift for the pointer that went down or up, every
     * pointer's position for a move, all of them cancelled for a cancel.
     */
    private void forwardTouch(MotionEvent event) {
        int meta = event.getMetaState();
        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int i = event.getActionIndex();
                int kind = action == MotionEvent.ACTION_DOWN
                        || action == MotionEvent.ACTION_POINTER_DOWN
                        ? WebViewHost.TOUCH_PRESSED : WebViewHost.TOUCH_RELEASED;
                WebViewHost.nTouch(mId, kind, event.getPointerId(i), event.getX(i),
                        event.getY(i), meta);
                break;
            }
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_CANCEL: {
                int kind = action == MotionEvent.ACTION_MOVE
                        ? WebViewHost.TOUCH_MOVED : WebViewHost.TOUCH_CANCELLED;
                for (int i = 0; i < event.getPointerCount(); i++) {
                    WebViewHost.nTouch(mId, kind, event.getPointerId(i), event.getX(i),
                            event.getY(i), meta);
                }
                break;
            }
            default:
                break;
        }
    }

    /**
     * A touchpad two-finger scroll (Android's fake-finger stream): scroll updates at the
     * cursor from the gesture's scroll distances while the fingers are down, then the
     * fingers' velocity for Chromium's touchpad fling, as desktop Chromium scrolls.
     */
    private void touchpadScroll(MotionEvent event) {
        int meta = event.getMetaState();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mSwipeX = (int) event.getX();
                mSwipeY = (int) event.getY();
                mSwipeRestX = mSwipeRestY = 0f;
                mSwipeBegun = false;
                if (mSwipeVelocity == null) {
                    mSwipeVelocity = android.view.VelocityTracker.obtain();
                }
                mSwipeVelocity.clear();
                mSwipeVelocity.addMovement(event);
                break;
            case MotionEvent.ACTION_MOVE: {
                mSwipeVelocity.addMovement(event);
                // Distances are positive scrolling right/down; Chromium's are up/left.
                mSwipeRestX -= event.getAxisValue(MotionEvent.AXIS_GESTURE_SCROLL_X_DISTANCE);
                mSwipeRestY -= event.getAxisValue(MotionEvent.AXIS_GESTURE_SCROLL_Y_DISTANCE);
                int dx = (int) mSwipeRestX;
                int dy = (int) mSwipeRestY;
                if (dx == 0 && dy == 0) {
                    break;
                }
                mSwipeRestX -= dx;
                mSwipeRestY -= dy;
                WebViewHost.nMouse(mId, mSwipeBegun ? WebViewHost.MOUSE_SWIPE
                        : WebViewHost.MOUSE_SWIPE_BEGIN, mSwipeX, mSwipeY, 0, 0, meta, dx, dy);
                mSwipeBegun = true;
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!mSwipeBegun) {
                    break;
                }
                int vx = 0;
                int vy = 0;
                if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    // The fake finger moves with the content, as Chromium's velocity does.
                    android.view.ViewConfiguration vc =
                            android.view.ViewConfiguration.get(getContext());
                    mSwipeVelocity.addMovement(event);
                    mSwipeVelocity.computeCurrentVelocity(1000,
                            vc.getScaledMaximumFlingVelocity());
                    vx = (int) mSwipeVelocity.getXVelocity();
                    vy = (int) mSwipeVelocity.getYVelocity();
                    if (Math.hypot(vx, vy) < vc.getScaledMinimumFlingVelocity()) {
                        vx = vy = 0;
                    }
                }
                WebViewHost.nMouse(mId, WebViewHost.MOUSE_SWIPE_END, mSwipeX, mSwipeY, 0, 0,
                        meta, vx, vy);
                break;
            }
            default:
                break;
        }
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
        if (onEditKey(kind, keyCode, event)) {
            return true;
        }
        WebViewHost.nKey(mId, kind, keyCode, event.getUnicodeChar(), event.getMetaState(),
                event.getRepeatCount() > 0);
        return true;
    }

    /**
     * The paste keys (Ctrl+V, Ctrl+Shift+V, Shift+Insert, Paste) insert the app's clipboard
     * text instead of reaching the page: Chromium's clipboard is the helper's own, not the
     * desktop's. The Copy and Cut keys become those commands. The page's own copy and cut
     * keys (Ctrl+C, Ctrl+X, ...) do reach it; the helper sends the selection back
     * ({@code EV_COPIED}), which goes on the clipboard.
     */
    private boolean onEditKey(int kind, int keyCode, KeyEvent event) {
        int op;
        boolean ctrl = event.isCtrlPressed();
        boolean other = event.isAltPressed() || event.isMetaPressed();
        if (keyCode == KeyEvent.KEYCODE_PASTE
                || (keyCode == KeyEvent.KEYCODE_V && ctrl && !other)
                || (keyCode == KeyEvent.KEYCODE_INSERT && event.isShiftPressed() && !ctrl
                        && !other)) {
            op = WebViewHost.EDIT_PASTE;
        } else if (keyCode == KeyEvent.KEYCODE_COPY) {
            op = WebViewHost.EDIT_COPY;
        } else if (keyCode == KeyEvent.KEYCODE_CUT) {
            op = WebViewHost.EDIT_CUT;
        } else {
            return false;
        }
        if (kind == WebViewHost.KEY_DOWN) {
            edit(op);
        }
        return true;
    }

    /** Runs a {@code WebViewHost.EDIT_*} command on the page's focused frame. */
    private void edit(int op) {
        String text = null;
        if (op == WebViewHost.EDIT_PASTE) {
            text = clipboardText();
            if (text == null || text.isEmpty()) {
                return;
            }
        }
        WebViewHost.nEdit(mId, op, text);
    }

    private android.content.ClipboardManager clipboard() {
        return getContext().getSystemService(android.content.ClipboardManager.class);
    }

    /** The clipboard's text, or null. */
    private String clipboardText() {
        android.content.ClipboardManager clipboard = clipboard();
        android.content.ClipData clip = clipboard != null ? clipboard.getPrimaryClip() : null;
        if (clip == null || clip.getItemCount() == 0) {
            return null;
        }
        CharSequence text = clip.getItemAt(0).coerceToText(getContext());
        return text != null ? text.toString() : null;
    }

    /** {@code WebViewHost.MENU_*} flags of the page's context menu being shown, else 0. */
    private int mMenuFlags;

    /**
     * The page's context menu (a right click; Chromium's own needs a native window): its
     * editing commands, then what the app's context menu listener adds, as on Android.
     */
    @Override
    protected void onCreateContextMenu(android.view.ContextMenu menu) {
        super.onCreateContextMenu(menu);
        boolean editable = (mMenuFlags & WebViewHost.MENU_EDITABLE) != 0;
        boolean selection = (mMenuFlags & WebViewHost.MENU_SELECTION) != 0;
        if (editable && selection) {
            addEdit(menu, android.R.id.cut, android.R.string.cut, WebViewHost.EDIT_CUT);
        }
        if (selection) {
            addEdit(menu, android.R.id.copy, android.R.string.copy, WebViewHost.EDIT_COPY);
        }
        if (editable) {
            String text = clipboardText();
            if (text != null && !text.isEmpty()) {
                addEdit(menu, android.R.id.paste, android.R.string.paste,
                        WebViewHost.EDIT_PASTE);
            }
        }
        if (mMenuFlags != 0) {
            addEdit(menu, android.R.id.selectAll, android.R.string.selectAll,
                    WebViewHost.EDIT_SELECT_ALL);
        }
    }

    private void addEdit(android.view.ContextMenu menu, int id, int title, int op) {
        menu.add(android.view.Menu.NONE, id, android.view.Menu.NONE, title)
                .setOnMenuItemClickListener(item -> {
                    edit(op);
                    return true;
                });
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
        private final java.util.Map<String, String> mHeaders;

        ResourceRequest(String url, boolean mainFrame, boolean gesture, boolean redirect,
                String method) {
            this(url, mainFrame, gesture, redirect, method, java.util.Collections.emptyMap());
        }

        ResourceRequest(String url, boolean mainFrame, boolean gesture, boolean redirect,
                String method, java.util.Map<String, String> headers) {
            mHeaders = headers;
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
            return mHeaders;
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
        private int mType = UNKNOWN_TYPE;
        private String mExtra;
        HitTestResult() {
        }
        void setType(int type) {
            mType = type;
        }
        void setExtra(String extra) {
            mExtra = extra;
        }
        public String getExtra() {
            return mExtra;
        }
        public int getType() {
            return mType;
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
    /** Hands a new WebView to the page that asked for a window (as AOSP's). */
    public class WebViewTransport {
        private WebView mWebview;
        public WebViewTransport() {
        }
        public synchronized android.webkit.WebView getWebView() {
            return mWebview;
        }
        public synchronized void setWebView(android.webkit.WebView p0) {
            mWebview = p0;
        }
    }
}
