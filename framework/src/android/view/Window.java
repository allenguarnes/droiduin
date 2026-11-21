package android.view;

/**
 * A top-level window's look and behavior. Droiduin's only implementation is
 * {@code droiduin.view.PhoneWindow}, one per Activity. Window flags and features are kept
 * but have no effect yet; {@link #getAttributes} is not implemented.
 */
public abstract class Window {
    public static final int DECOR_CAPTION_SHADE_AUTO = 0;
    public static final int DECOR_CAPTION_SHADE_DARK = 2;
    public static final int DECOR_CAPTION_SHADE_LIGHT = 1;
    @Deprecated protected static final int DEFAULT_FEATURES = 65;
    public static final int FEATURE_ACTION_BAR = 8;
    public static final int FEATURE_ACTION_BAR_OVERLAY = 9;
    public static final int FEATURE_ACTION_MODE_OVERLAY = 10;
    public static final int FEATURE_ACTIVITY_TRANSITIONS = 13;
    public static final int FEATURE_CONTENT_TRANSITIONS = 12;
    public static final int FEATURE_CONTEXT_MENU = 6;
    public static final int FEATURE_CUSTOM_TITLE = 7;
    @Deprecated public static final int FEATURE_INDETERMINATE_PROGRESS = 5;
    public static final int FEATURE_LEFT_ICON = 3;
    public static final int FEATURE_NO_TITLE = 1;
    public static final int FEATURE_OPTIONS_PANEL = 0;
    @Deprecated public static final int FEATURE_PROGRESS = 2;
    public static final int FEATURE_RIGHT_ICON = 4;
    @Deprecated public static final int FEATURE_SWIPE_TO_DISMISS = 11;
    public static final int ID_ANDROID_CONTENT = 16908290;
    public static final String NAVIGATION_BAR_BACKGROUND_TRANSITION_NAME = "android:navigation:background";
    @Deprecated public static final int PROGRESS_END = 10000;
    @Deprecated public static final int PROGRESS_INDETERMINATE_OFF = -4;
    @Deprecated public static final int PROGRESS_INDETERMINATE_ON = -3;
    @Deprecated public static final int PROGRESS_SECONDARY_END = 30000;
    @Deprecated public static final int PROGRESS_SECONDARY_START = 20000;
    @Deprecated public static final int PROGRESS_START = 0;
    @Deprecated public static final int PROGRESS_VISIBILITY_OFF = -2;
    @Deprecated public static final int PROGRESS_VISIBILITY_ON = -1;
    public static final String STATUS_BAR_BACKGROUND_TRANSITION_NAME = "android:status:background";
    private final android.content.Context mContext;
    private Callback mCallback;
    private int mFeatures;
    private int mLocalFeatures;
    private int mFlags;
    private int mForcedWindowFlags;

    public Window(android.content.Context context) {
        mContext = context;
    }

    public final android.content.Context getContext() {
        return mContext;
    }

    public void setCallback(android.view.Window.Callback callback) {
        mCallback = callback;
    }

    public final android.view.Window.Callback getCallback() {
        return mCallback;
    }

    public <T extends android.view.View> T findViewById(int id) {
        return getDecorView().findViewById(id);
    }

    public final <T extends android.view.View> T requireViewById(int id) {
        T view = findViewById(id);
        if (view == null) {
            throw new IllegalArgumentException("ID does not reference a View inside this Window");
        }
        return view;
    }

    public boolean requestFeature(int featureId) {
        final int flag = 1 << featureId;
        mFeatures |= flag;
        mLocalFeatures |= flag;
        return true;
    }

    public boolean hasFeature(int feature) {
        return (mFeatures & (1 << feature)) != 0;
    }

    protected final int getFeatures() {
        return mFeatures;
    }

    protected final int getLocalFeatures() {
        return mLocalFeatures;
    }

    public void setFlags(int flags, int mask) {
        mForcedWindowFlags |= mask;
        mFlags = (mFlags & ~mask) | (flags & mask);
    }

    public void addFlags(int flags) {
        setFlags(flags, flags);
    }

    public void clearFlags(int flags) {
        setFlags(0, flags);
    }

    protected final int getForcedWindowFlags() {
        return mForcedWindowFlags;
    }

    public void setSoftInputMode(int mode) {
        // No input method yet.
    }

    public void setWindowAnimations(int resId) {
        // No window animations.
    }
    public abstract void addContentView(android.view.View p0, android.view.ViewGroup.LayoutParams p1);
    public final void addOnFrameMetricsAvailableListener(android.view.Window.OnFrameMetricsAvailableListener p0, android.os.Handler p1) {
        throw new droiduin.NotImplemented("android.view.Window#addOnFrameMetricsAvailableListener(android.view.Window.OnFrameMetricsAvailableListener,android.os.Handler)");
    }
    public abstract void closeAllPanels();
    public abstract void closePanel(int p0);
    public boolean getAllowEnterTransitionOverlap() {
        throw new droiduin.NotImplemented("android.view.Window#getAllowEnterTransitionOverlap()");
    }
    public boolean getAllowReturnTransitionOverlap() {
        throw new droiduin.NotImplemented("android.view.Window#getAllowReturnTransitionOverlap()");
    }
    public final android.view.WindowManager.LayoutParams getAttributes() {
        throw new droiduin.NotImplemented("android.view.Window#getAttributes()");
    }
    public int getColorMode() {
        throw new droiduin.NotImplemented("android.view.Window#getColorMode()");
    }
    public final android.view.Window getContainer() {
        throw new droiduin.NotImplemented("android.view.Window#getContainer()");
    }
    public android.transition.Scene getContentScene() {
        throw new droiduin.NotImplemented("android.view.Window#getContentScene()");
    }
    public abstract android.view.View getCurrentFocus();
    public abstract android.view.View getDecorView();
    public static int getDefaultFeatures(android.content.Context p0) {
        throw new droiduin.NotImplemented("android.view.Window#getDefaultFeatures(android.content.Context)");
    }
    public float getDesiredHdrHeadroom() {
        throw new droiduin.NotImplemented("android.view.Window#getDesiredHdrHeadroom()");
    }
    public android.transition.Transition getEnterTransition() {
        throw new droiduin.NotImplemented("android.view.Window#getEnterTransition()");
    }
    public android.transition.Transition getExitTransition() {
        throw new droiduin.NotImplemented("android.view.Window#getExitTransition()");
    }
    public boolean getFrameRateBoostOnTouchEnabled() {
        throw new droiduin.NotImplemented("android.view.Window#getFrameRateBoostOnTouchEnabled()");
    }
    public android.view.WindowInsetsController getInsetsController() {
        throw new droiduin.NotImplemented("android.view.Window#getInsetsController()");
    }
    public abstract android.view.LayoutInflater getLayoutInflater();
    public android.media.session.MediaController getMediaController() {
        throw new droiduin.NotImplemented("android.view.Window#getMediaController()");
    }
    @Deprecated public abstract int getNavigationBarColor();
    @Deprecated public int getNavigationBarDividerColor() {
        throw new droiduin.NotImplemented("android.view.Window#getNavigationBarDividerColor()");
    }
    public android.window.OnBackInvokedDispatcher getOnBackInvokedDispatcher() {
        throw new droiduin.NotImplemented("android.view.Window#getOnBackInvokedDispatcher()");
    }
    public android.transition.Transition getReenterTransition() {
        throw new droiduin.NotImplemented("android.view.Window#getReenterTransition()");
    }
    public android.transition.Transition getReturnTransition() {
        throw new droiduin.NotImplemented("android.view.Window#getReturnTransition()");
    }
    public android.view.AttachedSurfaceControl getRootSurfaceControl() {
        throw new droiduin.NotImplemented("android.view.Window#getRootSurfaceControl()");
    }
    public android.transition.Transition getSharedElementEnterTransition() {
        throw new droiduin.NotImplemented("android.view.Window#getSharedElementEnterTransition()");
    }
    public android.transition.Transition getSharedElementExitTransition() {
        throw new droiduin.NotImplemented("android.view.Window#getSharedElementExitTransition()");
    }
    public android.transition.Transition getSharedElementReenterTransition() {
        throw new droiduin.NotImplemented("android.view.Window#getSharedElementReenterTransition()");
    }
    public android.transition.Transition getSharedElementReturnTransition() {
        throw new droiduin.NotImplemented("android.view.Window#getSharedElementReturnTransition()");
    }
    public boolean getSharedElementsUseOverlay() {
        throw new droiduin.NotImplemented("android.view.Window#getSharedElementsUseOverlay()");
    }
    @Deprecated public abstract int getStatusBarColor();
    public java.util.List<android.graphics.Rect> getSystemGestureExclusionRects() {
        throw new droiduin.NotImplemented("android.view.Window#getSystemGestureExclusionRects()");
    }
    public long getTransitionBackgroundFadeDuration() {
        throw new droiduin.NotImplemented("android.view.Window#getTransitionBackgroundFadeDuration()");
    }
    public android.transition.TransitionManager getTransitionManager() {
        throw new droiduin.NotImplemented("android.view.Window#getTransitionManager()");
    }
    public abstract int getVolumeControlStream();
    public android.view.WindowManager getWindowManager() {
        throw new droiduin.NotImplemented("android.view.Window#getWindowManager()");
    }
    public final android.content.res.TypedArray getWindowStyle() {
        throw new droiduin.NotImplemented("android.view.Window#getWindowStyle()");
    }
    public final boolean hasChildren() {
        throw new droiduin.NotImplemented("android.view.Window#hasChildren()");
    }
    protected final boolean hasSoftInputMode() {
        throw new droiduin.NotImplemented("android.view.Window#hasSoftInputMode()");
    }
    public void injectInputEvent(android.view.InputEvent p0) {
        throw new droiduin.NotImplemented("android.view.Window#injectInputEvent(android.view.InputEvent)");
    }
    public abstract void invalidatePanelMenu(int p0);
    public final boolean isActive() {
        throw new droiduin.NotImplemented("android.view.Window#isActive()");
    }
    public abstract boolean isFloating();
    public boolean isFrameRatePowerSavingsBalanced() {
        throw new droiduin.NotImplemented("android.view.Window#isFrameRatePowerSavingsBalanced()");
    }
    public boolean isNavigationBarContrastEnforced() {
        throw new droiduin.NotImplemented("android.view.Window#isNavigationBarContrastEnforced()");
    }
    public abstract boolean isShortcutKey(int p0, android.view.KeyEvent p1);
    @Deprecated public boolean isStatusBarContrastEnforced() {
        throw new droiduin.NotImplemented("android.view.Window#isStatusBarContrastEnforced()");
    }
    public boolean isWideColorGamut() {
        throw new droiduin.NotImplemented("android.view.Window#isWideColorGamut()");
    }
    public final void makeActive() {
        throw new droiduin.NotImplemented("android.view.Window#makeActive()");
    }
    protected abstract void onActive();
    public abstract void onConfigurationChanged(android.content.res.Configuration p0);
    public abstract void openPanel(int p0, android.view.KeyEvent p1);
    public abstract android.view.View peekDecorView();
    public abstract boolean performContextMenuIdentifierAction(int p0, int p1);
    public abstract boolean performPanelIdentifierAction(int p0, int p1, int p2);
    public abstract boolean performPanelShortcut(int p0, int p1, android.view.KeyEvent p2, int p3);
    public void registerScrollCaptureCallback(android.view.ScrollCaptureCallback p0) {
        throw new droiduin.NotImplemented("android.view.Window#registerScrollCaptureCallback(android.view.ScrollCaptureCallback)");
    }
    public final void removeOnFrameMetricsAvailableListener(android.view.Window.OnFrameMetricsAvailableListener p0) {
        throw new droiduin.NotImplemented("android.view.Window#removeOnFrameMetricsAvailableListener(android.view.Window.OnFrameMetricsAvailableListener)");
    }
    public abstract void restoreHierarchyState(android.os.Bundle p0);
    public abstract android.os.Bundle saveHierarchyState();
    public void setAllowEnterTransitionOverlap(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setAllowEnterTransitionOverlap(boolean)");
    }
    public void setAllowReturnTransitionOverlap(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setAllowReturnTransitionOverlap(boolean)");
    }
    public void setAttributes(android.view.WindowManager.LayoutParams p0) {
        throw new droiduin.NotImplemented("android.view.Window#setAttributes(android.view.WindowManager.LayoutParams)");
    }
    public void setBackgroundBlurRadius(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setBackgroundBlurRadius(int)");
    }
    public abstract void setBackgroundDrawable(android.graphics.drawable.Drawable p0);
    public void setBackgroundDrawableResource(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setBackgroundDrawableResource(int)");
    }
    public abstract void setChildDrawable(int p0, android.graphics.drawable.Drawable p1);
    public abstract void setChildInt(int p0, int p1);
    public void setClipToOutline(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setClipToOutline(boolean)");
    }
    public void setColorMode(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setColorMode(int)");
    }
    public void setContainer(android.view.Window p0) {
        throw new droiduin.NotImplemented("android.view.Window#setContainer(android.view.Window)");
    }
    public abstract void setContentView(int p0);
    public abstract void setContentView(android.view.View p0);
    public abstract void setContentView(android.view.View p0, android.view.ViewGroup.LayoutParams p1);
    public abstract void setDecorCaptionShade(int p0);
    @Deprecated public void setDecorFitsSystemWindows(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setDecorFitsSystemWindows(boolean)");
    }
    protected void setDefaultWindowFormat(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setDefaultWindowFormat(int)");
    }
    public void setDesiredHdrHeadroom(float p0) {
        throw new droiduin.NotImplemented("android.view.Window#setDesiredHdrHeadroom(float)");
    }
    public void setDimAmount(float p0) {
        throw new droiduin.NotImplemented("android.view.Window#setDimAmount(float)");
    }
    public void setElevation(float p0) {
        throw new droiduin.NotImplemented("android.view.Window#setElevation(float)");
    }
    public void setEnterTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.view.Window#setEnterTransition(android.transition.Transition)");
    }
    public void setExitTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.view.Window#setExitTransition(android.transition.Transition)");
    }
    public abstract void setFeatureDrawable(int p0, android.graphics.drawable.Drawable p1);
    public abstract void setFeatureDrawableAlpha(int p0, int p1);
    public abstract void setFeatureDrawableResource(int p0, int p1);
    public abstract void setFeatureDrawableUri(int p0, android.net.Uri p1);
    public abstract void setFeatureInt(int p0, int p1);
    public void setFormat(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setFormat(int)");
    }
    public void setFrameRateBoostOnTouchEnabled(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setFrameRateBoostOnTouchEnabled(boolean)");
    }
    public void setFrameRatePowerSavingsBalanced(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setFrameRatePowerSavingsBalanced(boolean)");
    }
    public void setGravity(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setGravity(int)");
    }
    public final void setHideOverlayWindows(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setHideOverlayWindows(boolean)");
    }
    public void setIcon(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setIcon(int)");
    }
    public void setLayout(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.Window#setLayout(int,int)");
    }
    public void setLocalFocus(boolean p0, boolean p1) {
        throw new droiduin.NotImplemented("android.view.Window#setLocalFocus(boolean,boolean)");
    }
    public void setLogo(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setLogo(int)");
    }
    public void setMediaController(android.media.session.MediaController p0) {
        throw new droiduin.NotImplemented("android.view.Window#setMediaController(android.media.session.MediaController)");
    }
    @Deprecated public abstract void setNavigationBarColor(int p0);
    public void setNavigationBarContrastEnforced(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setNavigationBarContrastEnforced(boolean)");
    }
    @Deprecated public void setNavigationBarDividerColor(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setNavigationBarDividerColor(int)");
    }
    public void setPreferMinimalPostProcessing(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setPreferMinimalPostProcessing(boolean)");
    }
    public void setReenterTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.view.Window#setReenterTransition(android.transition.Transition)");
    }
    public abstract void setResizingCaptionDrawable(android.graphics.drawable.Drawable p0);
    public final void setRestrictedCaptionAreaListener(android.view.Window.OnRestrictedCaptionAreaChangedListener p0) {
        throw new droiduin.NotImplemented("android.view.Window#setRestrictedCaptionAreaListener(android.view.Window.OnRestrictedCaptionAreaChangedListener)");
    }
    public void setReturnTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.view.Window#setReturnTransition(android.transition.Transition)");
    }
    public void setSharedElementEnterTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.view.Window#setSharedElementEnterTransition(android.transition.Transition)");
    }
    public void setSharedElementExitTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.view.Window#setSharedElementExitTransition(android.transition.Transition)");
    }
    public void setSharedElementReenterTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.view.Window#setSharedElementReenterTransition(android.transition.Transition)");
    }
    public void setSharedElementReturnTransition(android.transition.Transition p0) {
        throw new droiduin.NotImplemented("android.view.Window#setSharedElementReturnTransition(android.transition.Transition)");
    }
    public void setSharedElementsUseOverlay(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setSharedElementsUseOverlay(boolean)");
    }
    @Deprecated public abstract void setStatusBarColor(int p0);
    @Deprecated public void setStatusBarContrastEnforced(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setStatusBarContrastEnforced(boolean)");
    }
    public void setSustainedPerformanceMode(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setSustainedPerformanceMode(boolean)");
    }
    public void setSystemGestureExclusionRects(java.util.List<android.graphics.Rect> p0) {
        throw new droiduin.NotImplemented("android.view.Window#setSystemGestureExclusionRects(java.util.List)");
    }
    public abstract void setTitle(CharSequence p0);
    @Deprecated public abstract void setTitleColor(int p0);
    public void setTransitionBackgroundFadeDuration(long p0) {
        throw new droiduin.NotImplemented("android.view.Window#setTransitionBackgroundFadeDuration(long)");
    }
    public void setTransitionManager(android.transition.TransitionManager p0) {
        throw new droiduin.NotImplemented("android.view.Window#setTransitionManager(android.transition.TransitionManager)");
    }
    public void setType(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setType(int)");
    }
    public void setUiOptions(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setUiOptions(int)");
    }
    public void setUiOptions(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.Window#setUiOptions(int,int)");
    }
    public abstract void setVolumeControlStream(int p0);
    public void setWindowManager(android.view.WindowManager p0, android.os.IBinder p1, String p2) {
        throw new droiduin.NotImplemented("android.view.Window#setWindowManager(android.view.WindowManager,android.os.IBinder,java.lang.String)");
    }
    public void setWindowManager(android.view.WindowManager p0, android.os.IBinder p1, String p2, boolean p3) {
        throw new droiduin.NotImplemented("android.view.Window#setWindowManager(android.view.WindowManager,android.os.IBinder,java.lang.String,boolean)");
    }
    public abstract boolean superDispatchGenericMotionEvent(android.view.MotionEvent p0);
    public abstract boolean superDispatchKeyEvent(android.view.KeyEvent p0);
    public abstract boolean superDispatchKeyShortcutEvent(android.view.KeyEvent p0);
    public abstract boolean superDispatchTouchEvent(android.view.MotionEvent p0);
    public abstract boolean superDispatchTrackballEvent(android.view.MotionEvent p0);
    public abstract void takeInputQueue(android.view.InputQueue.Callback p0);
    public abstract void takeKeyEvents(boolean p0);
    public abstract void takeSurface(android.view.SurfaceHolder.Callback2 p0);
    public abstract void togglePanel(int p0, android.view.KeyEvent p1);
    public void unregisterScrollCaptureCallback(android.view.ScrollCaptureCallback p0) {
        throw new droiduin.NotImplemented("android.view.Window#unregisterScrollCaptureCallback(android.view.ScrollCaptureCallback)");
    }
    public static interface Callback {
        public boolean dispatchGenericMotionEvent(android.view.MotionEvent p0);
        public boolean dispatchKeyEvent(android.view.KeyEvent p0);
        public boolean dispatchKeyShortcutEvent(android.view.KeyEvent p0);
        public boolean dispatchPopulateAccessibilityEvent(android.view.accessibility.AccessibilityEvent p0);
        public boolean dispatchTouchEvent(android.view.MotionEvent p0);
        public boolean dispatchTrackballEvent(android.view.MotionEvent p0);
        public void onActionModeFinished(android.view.ActionMode p0);
        public void onActionModeStarted(android.view.ActionMode p0);
        public void onAttachedToWindow();
        public void onContentChanged();
        public boolean onCreatePanelMenu(int p0, android.view.Menu p1);
        public android.view.View onCreatePanelView(int p0);
        public void onDetachedFromWindow();
        public boolean onMenuItemSelected(int p0, android.view.MenuItem p1);
        public boolean onMenuOpened(int p0, android.view.Menu p1);
        public void onPanelClosed(int p0, android.view.Menu p1);
        public default void onPointerCaptureChanged(boolean p0) {
            throw new droiduin.NotImplemented("android.view.Window.Callback#onPointerCaptureChanged(boolean)");
        }
        public boolean onPreparePanel(int p0, android.view.View p1, android.view.Menu p2);
        public default void onProvideKeyboardShortcuts(java.util.List<android.view.KeyboardShortcutGroup> p0, android.view.Menu p1, int p2) {
            throw new droiduin.NotImplemented("android.view.Window.Callback#onProvideKeyboardShortcuts(java.util.List,android.view.Menu,int)");
        }
        public boolean onSearchRequested();
        public boolean onSearchRequested(android.view.SearchEvent p0);
        public void onWindowAttributesChanged(android.view.WindowManager.LayoutParams p0);
        public void onWindowFocusChanged(boolean p0);
        public android.view.ActionMode onWindowStartingActionMode(android.view.ActionMode.Callback p0);
        public android.view.ActionMode onWindowStartingActionMode(android.view.ActionMode.Callback p0, int p1);
    }
    public static interface OnFrameMetricsAvailableListener {
        public void onFrameMetricsAvailable(android.view.Window p0, android.view.FrameMetrics p1, int p2);
    }
    public static interface OnRestrictedCaptionAreaChangedListener {
        public void onRestrictedCaptionAreaChanged(android.graphics.Rect p0);
    }
}
