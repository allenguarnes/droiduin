package android.view;

/**
 * A top-level window's look and behavior. Droiduin's only implementation is
 * {@code droiduin.view.PhoneWindow}, one per Activity. Window flags and features are kept
 * but have no effect yet; {@link #getAttributes} is not implemented.
 */
public abstract class Window {
    private android.media.session.MediaController mMediaController;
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
    private final android.view.WindowManager.LayoutParams mWindowAttributes =
            new android.view.WindowManager.LayoutParams();
    private android.view.WindowManager mWindowManager;
    private Window mContainer;
    private Window mActiveChild;
    private boolean mIsActive;
    private boolean mHasChildren;
    private boolean mCloseOnTouchOutside;
    private boolean mSetCloseOnTouchOutside;
    /** The app set a format ({@link #setFormat}); the default no longer applies. */
    private boolean mHaveWindowFormat;
    private int mDefaultWindowFormat = android.graphics.PixelFormat.OPAQUE;

    public Window(android.content.Context context) {
        mContext = context;
        // AOSP getDefaultFeatures: an options panel and context menus.
        mFeatures = mLocalFeatures = DEFAULT_FEATURES;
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

    // Activity and content transitions are stored; the enter ones play without animation
    // (android.app.EnterTransition), the others never. Getters fall back as PhoneWindow's do.
    /** Enter, exit, reenter, return, then the shared-element ones in the same order. */
    private final android.transition.Transition[] mTransitions =
            new android.transition.Transition[8];
    private boolean mAllowEnterTransitionOverlap = true;
    private boolean mAllowReturnTransitionOverlap = true;
    private boolean mSharedElementsUseOverlay = true;
    private long mBackgroundFadeDuration = -1;
    private android.transition.TransitionManager mTransitionManager;

    public boolean requestFeature(int featureId) {
        final int flag = 1 << featureId;
        mFeatures |= flag;
        mLocalFeatures |= mContainer != null ? (flag & ~mContainer.mFeatures) : flag;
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
        final android.view.WindowManager.LayoutParams attrs = getAttributes();
        attrs.flags = (attrs.flags & ~mask) | (flags & mask);
        dispatchWindowAttributesChanged(attrs);
    }

    /** Tells the callback the attributes changed, which applies them to the shown window. */
    protected void dispatchWindowAttributesChanged(android.view.WindowManager.LayoutParams attrs) {
        if (mCallback != null) {
            mCallback.onWindowAttributesChanged(attrs);
        }
    }

    /** Dialogs: whether a touch outside the window closes it (AOSP hidden API). */
    @droiduin.Internal
    public void setCloseOnTouchOutside(boolean close) {
        mCloseOnTouchOutside = close;
        mSetCloseOnTouchOutside = true;
    }

    @droiduin.Internal
    public void setCloseOnTouchOutsideIfNotSet(boolean close) {
        if (!mSetCloseOnTouchOutside) {
            mCloseOnTouchOutside = close;
            mSetCloseOnTouchOutside = true;
        }
    }

    /** Whether touches outside the window (and Escape) close it. */
    @droiduin.Internal
    public boolean shouldCloseOnTouchOutside() {
        return mCloseOnTouchOutside;
    }

    /** Whether {@code event} is a touch outside the window that should close it. */
    @droiduin.Internal
    public boolean shouldCloseOnTouch(android.content.Context context,
            android.view.MotionEvent event) {
        final boolean outside = event.getAction() == android.view.MotionEvent.ACTION_OUTSIDE
                || (event.getAction() == android.view.MotionEvent.ACTION_UP
                        && isOutOfBounds(context, event));
        return mCloseOnTouchOutside && peekDecorView() != null && outside;
    }

    private boolean isOutOfBounds(android.content.Context context,
            android.view.MotionEvent event) {
        final int x = (int) event.getX();
        final int y = (int) event.getY();
        final int slop = android.view.ViewConfiguration.get(context).getScaledWindowTouchSlop();
        final android.view.View decor = getDecorView();
        return x < -slop || y < -slop || x > decor.getWidth() + slop
                || y > decor.getHeight() + slop;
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

    /** AOSP: whether {@link #setDimAmount} set the amount (the theme's then does not). */
    @droiduin.Internal
    protected final boolean haveDimAmount() {
        return mHaveDimAmount;
    }

    private boolean mHaveDimAmount;

    public void setSoftInputMode(int mode) {
        // No input method yet.
    }

    public void setWindowAnimations(int resId) {
        // No window animations.
    }
    public abstract void addContentView(android.view.View p0, android.view.ViewGroup.LayoutParams p1);
    // ponytail: frame metrics listeners are kept but never called (no per-frame FrameMetrics
    // yet); report Frames' timings through them when an app needs jank data.
    private final java.util.List<OnFrameMetricsAvailableListener> mFrameMetricsListeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    public final void addOnFrameMetricsAvailableListener(android.view.Window.OnFrameMetricsAvailableListener p0, android.os.Handler p1) {
        if (p0 == null) {
            throw new NullPointerException("listener cannot be null");
        }
        mFrameMetricsListeners.add(p0);
    }
    public abstract void closeAllPanels();
    public abstract void closePanel(int p0);
    public boolean getAllowEnterTransitionOverlap() {
        return mAllowEnterTransitionOverlap;
    }
    public boolean getAllowReturnTransitionOverlap() {
        return mAllowReturnTransitionOverlap;
    }
    public final android.view.WindowManager.LayoutParams getAttributes() {
        return mWindowAttributes;
    }
    public int getColorMode() {
        return getAttributes().getColorMode();
    }
    public final android.view.Window getContainer() {
        return mContainer;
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
        return getAttributes().getDesiredHdrHeadroom();
    }
    public android.transition.Transition getEnterTransition() {
        return mTransitions[0];
    }
    public android.transition.Transition getExitTransition() {
        return mTransitions[1];
    }
    public boolean getFrameRateBoostOnTouchEnabled() {
        return getAttributes().getFrameRateBoostOnTouchEnabled();
    }
    public android.view.WindowInsetsController getInsetsController() {
        return null;
    }
    public abstract android.view.LayoutInflater getLayoutInflater();
    public android.media.session.MediaController getMediaController() {
        return mMediaController;
    }
    @Deprecated public abstract int getNavigationBarColor();
    @Deprecated public int getNavigationBarDividerColor() {
        return 0;
    }
    public android.window.OnBackInvokedDispatcher getOnBackInvokedDispatcher() {
        throw new droiduin.NotImplemented("android.view.Window#getOnBackInvokedDispatcher()");
    }
    public android.transition.Transition getReenterTransition() {
        return mTransitions[2] != null ? mTransitions[2] : getExitTransition();
    }
    public android.transition.Transition getReturnTransition() {
        return mTransitions[3] != null ? mTransitions[3] : getEnterTransition();
    }
    public android.view.AttachedSurfaceControl getRootSurfaceControl() {
        View decor = peekDecorView();
        return decor != null ? decor.getRootSurfaceControl() : null;
    }
    public android.transition.Transition getSharedElementEnterTransition() {
        return mTransitions[4];
    }
    public android.transition.Transition getSharedElementExitTransition() {
        return mTransitions[5];
    }
    public android.transition.Transition getSharedElementReenterTransition() {
        return mTransitions[6] != null ? mTransitions[6] : getSharedElementExitTransition();
    }
    public android.transition.Transition getSharedElementReturnTransition() {
        return mTransitions[7] != null ? mTransitions[7] : getSharedElementEnterTransition();
    }
    public boolean getSharedElementsUseOverlay() {
        return mSharedElementsUseOverlay;
    }
    @Deprecated public abstract int getStatusBarColor();
    public java.util.List<android.graphics.Rect> getSystemGestureExclusionRects() {
        throw new droiduin.NotImplemented("android.view.Window#getSystemGestureExclusionRects()");
    }
    public long getTransitionBackgroundFadeDuration() {
        return mBackgroundFadeDuration < 0 ? 300 : mBackgroundFadeDuration;
    }
    public android.transition.TransitionManager getTransitionManager() {
        return mTransitionManager;
    }
    public abstract int getVolumeControlStream();
    public android.view.WindowManager getWindowManager() {
        return mWindowManager;
    }
    public final android.content.res.TypedArray getWindowStyle() {
        throw new droiduin.NotImplemented("android.view.Window#getWindowStyle()");
    }
    public final boolean hasChildren() {
        return mHasChildren;
    }
    protected final boolean hasSoftInputMode() {
        throw new droiduin.NotImplemented("android.view.Window#hasSoftInputMode()");
    }
    public void injectInputEvent(android.view.InputEvent p0) {
        throw new droiduin.NotImplemented("android.view.Window#injectInputEvent(android.view.InputEvent)");
    }
    public abstract void invalidatePanelMenu(int p0);
    /**
     * Whether {@link #makeActive} was called, which an Activity does once resumed. As on
     * Android, a Dialog's window never is (React Native's modal asks).
     */
    public final boolean isActive() {
        return mIsActive;
    }
    public abstract boolean isFloating();
    public boolean isFrameRatePowerSavingsBalanced() {
        return getAttributes().isFrameRatePowerSavingsBalanced();
    }
    public boolean isNavigationBarContrastEnforced() {
        return false;
    }
    public abstract boolean isShortcutKey(int p0, android.view.KeyEvent p1);
    @Deprecated public boolean isStatusBarContrastEnforced() {
        return false;
    }
    public boolean isWideColorGamut() {
        return getColorMode() == android.content.pm.ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
                && getContext().getResources().getConfiguration().isScreenWideColorGamut();
    }
    public final void makeActive() {
        if (mContainer != null) {
            if (mContainer.mActiveChild != null) {
                mContainer.mActiveChild.mIsActive = false;
            }
            mContainer.mActiveChild = this;
        }
        mIsActive = true;
        onActive();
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
    /** AOSP: removing a listener that was never added throws. */
    public final void removeOnFrameMetricsAvailableListener(android.view.Window.OnFrameMetricsAvailableListener p0) {
        if (!mFrameMetricsListeners.remove(p0)) {
            throw new IllegalArgumentException("attempt to remove OnFrameMetricsAvailableListener that was never added");
        }
    }
    public abstract void restoreHierarchyState(android.os.Bundle p0);
    public abstract android.os.Bundle saveHierarchyState();
    public void setAllowEnterTransitionOverlap(boolean p0) {
        mAllowEnterTransitionOverlap = p0;
    }
    public void setAllowReturnTransitionOverlap(boolean p0) {
        mAllowReturnTransitionOverlap = p0;
    }
    public void setAttributes(android.view.WindowManager.LayoutParams p0) {
        mWindowAttributes.copyFrom(p0);
        dispatchWindowAttributesChanged(mWindowAttributes);
    }
    public void setBackgroundBlurRadius(int p0) {
        // As AOSP's base Window; cross-window blur is not supported, so the radius is ignored.
    }
    public abstract void setBackgroundDrawable(android.graphics.drawable.Drawable p0);
    public void setBackgroundDrawableResource(int p0) {
        setBackgroundDrawable(mContext.getDrawable(p0));
    }
    public abstract void setChildDrawable(int p0, android.graphics.drawable.Drawable p1);
    public abstract void setChildInt(int p0, int p1);
    public void setClipToOutline(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setClipToOutline(boolean)");
    }
    public void setColorMode(int p0) {
        final android.view.WindowManager.LayoutParams attrs = getAttributes();
        attrs.setColorMode(p0);
        dispatchWindowAttributesChanged(attrs);
    }
    public void setContainer(android.view.Window container) {
        mContainer = container;
        if (container != null) {
            // Embedded screens never have a title.
            mFeatures |= 1 << FEATURE_NO_TITLE;
            mLocalFeatures |= 1 << FEATURE_NO_TITLE;
            container.mHasChildren = true;
        }
    }
    public abstract void setContentView(int p0);
    public abstract void setContentView(android.view.View p0);
    public abstract void setContentView(android.view.View p0, android.view.ViewGroup.LayoutParams p1);
    public abstract void setDecorCaptionShade(int p0);
    /** As AOSP: the base window ignores it ({@code droiduin.view.PhoneWindow} keeps it). */
    @Deprecated public void setDecorFitsSystemWindows(boolean decorFitsSystemWindows) {
    }

    /**
     * Hidden AOSP: whether the framework fits the window's content to its insets
     * ({@link #setDecorFitsSystemWindows}).
     */
    @droiduin.Internal
    public boolean decorFitsSystemWindows() {
        return false;
    }
    /** As AOSP: the format the window has unless the app sets one ({@link #setFormat}). */
    protected void setDefaultWindowFormat(int p0) {
        mDefaultWindowFormat = p0;
        if (!mHaveWindowFormat) {
            mWindowAttributes.format = p0;
            dispatchWindowAttributesChanged(mWindowAttributes);
        }
    }
    public void setDesiredHdrHeadroom(float p0) {
        final android.view.WindowManager.LayoutParams attrs = getAttributes();
        attrs.setDesiredHdrHeadroom(p0);
        dispatchWindowAttributesChanged(attrs);
    }
    public void setDimAmount(float p0) {
        mWindowAttributes.dimAmount = p0;
        mHaveDimAmount = true;
        dispatchWindowAttributesChanged(mWindowAttributes);
    }
    public void setElevation(float p0) {
        throw new droiduin.NotImplemented("android.view.Window#setElevation(float)");
    }
    public void setEnterTransition(android.transition.Transition p0) {
        mTransitions[0] = p0;
    }
    public void setExitTransition(android.transition.Transition p0) {
        mTransitions[1] = p0;
    }
    public abstract void setFeatureDrawable(int p0, android.graphics.drawable.Drawable p1);
    public abstract void setFeatureDrawableAlpha(int p0, int p1);
    public abstract void setFeatureDrawableResource(int p0, int p1);
    public abstract void setFeatureDrawableUri(int p0, android.net.Uri p1);
    public abstract void setFeatureInt(int p0, int p1);
    /**
     * Recorded in the attributes, as on Android; {@code UNKNOWN} goes back to the default
     * ({@link #setDefaultWindowFormat}). An Activity window whose format has no alpha is
     * opaque: black where nothing is drawn. Surfaces are 32-bit either way, which covers every
     * format an app asks for.
     */
    public void setFormat(int p0) {
        if (p0 != android.graphics.PixelFormat.UNKNOWN) {
            mWindowAttributes.format = p0;
            mHaveWindowFormat = true;
        } else {
            mWindowAttributes.format = mDefaultWindowFormat;
            mHaveWindowFormat = false;
        }
        dispatchWindowAttributesChanged(mWindowAttributes);
    }
    public void setFrameRateBoostOnTouchEnabled(boolean p0) {
        final android.view.WindowManager.LayoutParams attrs = getAttributes();
        attrs.setFrameRateBoostOnTouchEnabled(p0);
        dispatchWindowAttributesChanged(attrs);
    }
    public void setFrameRatePowerSavingsBalanced(boolean p0) {
        final android.view.WindowManager.LayoutParams attrs = getAttributes();
        attrs.setFrameRatePowerSavingsBalanced(p0);
        dispatchWindowAttributesChanged(attrs);
    }
    public void setGravity(int p0) {
        mWindowAttributes.gravity = p0;
        dispatchWindowAttributesChanged(mWindowAttributes);
    }
    public final void setHideOverlayWindows(boolean p0) {
        throw new droiduin.NotImplemented("android.view.Window#setHideOverlayWindows(boolean)");
    }
    public void setIcon(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setIcon(int)");
    }
    public void setLayout(int p0, int p1) {
        mWindowAttributes.width = p0;
        mWindowAttributes.height = p1;
        dispatchWindowAttributesChanged(mWindowAttributes);
    }
    public void setLocalFocus(boolean p0, boolean p1) {
        throw new droiduin.NotImplemented("android.view.Window#setLocalFocus(boolean,boolean)");
    }
    public void setLogo(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setLogo(int)");
    }
    public void setMediaController(android.media.session.MediaController p0) {
        // Kept for getMediaController: volume keys never reach a media session here.
        mMediaController = p0;
    }
    @Deprecated public abstract void setNavigationBarColor(int p0);
    public void setNavigationBarContrastEnforced(boolean enforceContrast) {
    }
    @Deprecated public void setNavigationBarDividerColor(int dividerColor) {
    }
    public void setPreferMinimalPostProcessing(boolean p0) {
        // The compositor does no post-processing to skip; stored as AOSP stores it.
        final android.view.WindowManager.LayoutParams attrs = getAttributes();
        attrs.preferMinimalPostProcessing = p0;
        dispatchWindowAttributesChanged(attrs);
    }
    public void setReenterTransition(android.transition.Transition p0) {
        mTransitions[2] = p0;
    }
    public abstract void setResizingCaptionDrawable(android.graphics.drawable.Drawable p0);
    public final void setRestrictedCaptionAreaListener(android.view.Window.OnRestrictedCaptionAreaChangedListener p0) {
        throw new droiduin.NotImplemented("android.view.Window#setRestrictedCaptionAreaListener(android.view.Window.OnRestrictedCaptionAreaChangedListener)");
    }
    public void setReturnTransition(android.transition.Transition p0) {
        mTransitions[3] = p0;
    }
    public void setSharedElementEnterTransition(android.transition.Transition p0) {
        mTransitions[4] = p0;
    }
    public void setSharedElementExitTransition(android.transition.Transition p0) {
        mTransitions[5] = p0;
    }
    public void setSharedElementReenterTransition(android.transition.Transition p0) {
        mTransitions[6] = p0;
    }
    public void setSharedElementReturnTransition(android.transition.Transition p0) {
        mTransitions[7] = p0;
    }
    public void setSharedElementsUseOverlay(boolean p0) {
        mSharedElementsUseOverlay = p0;
    }
    @Deprecated public abstract void setStatusBarColor(int p0);
    @Deprecated public void setStatusBarContrastEnforced(boolean ensureContrast) {
    }
    public void setSustainedPerformanceMode(boolean p0) {
        // AOSP asks the power HAL for a steady (lower, unthrottled) clock; the host's
        // governor is not ours to change, so the request has no effect, as on devices
        // without the mode.
    }
    public void setSystemGestureExclusionRects(java.util.List<android.graphics.Rect> p0) {
        throw new droiduin.NotImplemented("android.view.Window#setSystemGestureExclusionRects(java.util.List)");
    }
    public abstract void setTitle(CharSequence p0);
    @Deprecated public abstract void setTitleColor(int p0);
    public void setTransitionBackgroundFadeDuration(long p0) {
        if (p0 < 0) {
            throw new IllegalArgumentException("negative durations are not allowed");
        }
        mBackgroundFadeDuration = p0;
    }
    public void setTransitionManager(android.transition.TransitionManager p0) {
        mTransitionManager = p0;
    }
    public void setType(int p0) {
        mWindowAttributes.type = p0;
        dispatchWindowAttributesChanged(mWindowAttributes);
    }
    public void setUiOptions(int p0) {
        throw new droiduin.NotImplemented("android.view.Window#setUiOptions(int)");
    }
    public void setUiOptions(int p0, int p1) {
        throw new droiduin.NotImplemented("android.view.Window#setUiOptions(int,int)");
    }
    public abstract void setVolumeControlStream(int p0);
    public void setWindowManager(android.view.WindowManager p0, android.os.IBinder p1, String p2) {
        setWindowManager(p0, p1, p2, false);
    }
    public void setWindowManager(android.view.WindowManager p0, android.os.IBinder p1, String p2, boolean p3) {
        if (p0 == null) {
            p0 = new android.view.WindowManagerImpl(mContext);
        }
        mWindowManager = ((android.view.WindowManagerImpl) p0).createLocalWindowManager(this);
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
        }
        public boolean onPreparePanel(int p0, android.view.View p1, android.view.Menu p2);
        public default void onProvideKeyboardShortcuts(java.util.List<android.view.KeyboardShortcutGroup> p0, android.view.Menu p1, int p2) {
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
