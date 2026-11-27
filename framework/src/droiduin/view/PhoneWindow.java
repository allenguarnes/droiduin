package droiduin.view;

import android.content.Context;
import android.util.Log;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;

/**
 * An Activity's or dialog's window (AOSP {@code PhoneWindow}): a {@link DecorView} whose
 * background is the theme's {@code windowBackground}, whose Z is {@code windowElevation} and
 * whose content goes in a {@code FrameLayout} ({@code android.R.id.content}): AOSP's
 * {@code screen_simple} layout without a title or action bar. Activity windows on themes with
 * {@code windowActionBar} (and no {@code windowNoTitle}) get an action bar above the content
 * ({@link ToolbarActionBar}), which then owns the options menu; they have no system bar
 * decorations. Floating windows
 * (themes with {@code windowIsFloating}, i.e. dialogs) wrap their content, honor
 * {@code windowCloseOnTouchOutside}, and show the title above the content
 * ({@code dialog_title_material})
 * unless {@code FEATURE_NO_TITLE} or {@code windowNoTitle}. The window's default format is
 * opaque, translucent for {@code windowIsTranslucent} and floating themes; a translucent,
 * non-floating Activity window with nothing of its app beneath is backed with the theme's
 * {@code colorBackground} ({@link #backing}). Any window of wrapped width (floating, or
 * set so as Compose dialogs do) is at least {@code windowMinWidthMajor}/{@code Minor} wide.
 * Without an action bar the options panel opens as a popup menu at the window's top end. Context menus open as popups at the
 * pointer. Desktop windows have no system bars: the bar colors,
 * divider, contrast flags and the {@link WindowInsetsController} appearance, behavior and
 * hidden types are stored and reported (theme defaults from {@code statusBarColor},
 * {@code navigationBarColor}, {@code navigationBarDividerColor}, {@code windowLightStatusBar},
 * {@code windowLightNavigationBar} and the {@code enforce*Contrast} attrs) but nothing is
 * drawn and insets stay zero. Members without a body here throw {@link droiduin.NotImplemented}.
 */
public final class PhoneWindow extends Window {
    private static final String TAG = "PhoneWindow";
    private static final String VIEWS_TAG = "android:views";
    private static final String FOCUSED_ID_TAG = "android:focusedViewId";
    private final LayoutInflater mLayoutInflater;
    private DecorView mDecor;
    private ViewGroup mContentParent;
    private int mVolumeControlStream = -1;
    private final BackDispatcher mBackDispatcher;
    private boolean mIsFloating;
    /** The theme's {@code colorBackground} as an opaque color, else black ({@link #backing}). */
    private int mBacking = 0xff000000;
    /** Wrapped-width windows: minimum width in portrait (minor) and landscape (major). */
    final TypedValue mMinWidthMinor = new TypedValue();
    final TypedValue mMinWidthMajor = new TypedValue();
    /**
     * Wrapped windows' fixed sizes ({@code windowFixedWidthMajor} etc.); null when the theme
     * sets none (AOSP {@code generateLayout}). Read by {@link DecorView#onMeasure}.
     */
    TypedValue mFixedWidthMajor;
    TypedValue mFixedWidthMinor;
    TypedValue mFixedHeightMajor;
    TypedValue mFixedHeightMinor;
    /** The decor's elevation ({@code windowElevation}) and outline clipping. */
    private float mElevation;
    private boolean mClipToOutline;
    private android.widget.TextView mTitleView;
    private CharSequence mTitle;
    private com.android.internal.view.menu.MenuPopupHelper mOptionsPanel;
    private com.android.internal.view.menu.ContextMenuBuilder mContextMenu;
    /** The decor's action bar (themes with {@code windowActionBar}), else null. */
    private ToolbarActionBar mActionBar;
    private com.android.internal.view.menu.MenuPopupHelper mContextMenuHelper;
    private int mStatusBarColor;
    private int mNavigationBarColor;
    private int mNavigationBarDividerColor;
    private boolean mForcedStatusBarColor;
    private boolean mForcedNavigationBarColor;
    private boolean mForcedNavigationBarDividerColor;
    private boolean mEnforceStatusBarContrast;
    private boolean mEnforceNavigationBarContrast = true;
    final InsetsController mInsetsController = new InsetsController();

    public PhoneWindow(Context context) {
        super(context);
        mBackDispatcher = new BackDispatcher(context);
        mLayoutInflater = LayoutInflater.from(context);
        if (context instanceof LayoutInflater.Factory2 activity) {
            mLayoutInflater.setPrivateFactory(activity);
        }
    }

    private void installDecor() {
        if (mDecor != null) {
            return;
        }
        final Context context = getContext();
        final android.content.res.Resources.Theme theme = context.getTheme();
        DecorView decor = new DecorView(context, this);
        TypedValue tv = new TypedValue();
        mIsFloating = theme.resolveAttribute(android.R.attr.windowIsFloating, tv, true)
                && tv.data != 0;
        // Any window measured AT_MOST (a wrapped width) honors these (AOSP generateLayout).
        theme.resolveAttribute(android.R.attr.windowMinWidthMinor, mMinWidthMinor, true);
        theme.resolveAttribute(android.R.attr.windowMinWidthMajor, mMinWidthMajor, true);
        mFixedWidthMajor = themeValue(theme, "windowFixedWidthMajor");
        mFixedWidthMinor = themeValue(theme, "windowFixedWidthMinor");
        mFixedHeightMajor = themeValue(theme, "windowFixedHeightMajor");
        mFixedHeightMinor = themeValue(theme, "windowFixedHeightMinor");
        // AOSP generateLayout (top-level windows): the decor's Z and outline clipping.
        mElevation = theme.resolveAttribute(android.R.attr.windowElevation, tv, true)
                && tv.type == TypedValue.TYPE_DIMENSION
                ? tv.getDimension(context.getResources().getDisplayMetrics()) : 0;
        mClipToOutline = theme.resolveAttribute(android.R.attr.windowClipToOutline, tv, true)
                && tv.data != 0;
        if (mIsFloating) {
            setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (theme.resolveAttribute(android.R.attr.windowNoTitle, tv, true) && tv.data != 0) {
                requestFeature(FEATURE_NO_TITLE);
            }
        }
        if (!mIsFloating) {
            // AOSP generateLayout: no title wins over the action bar.
            if (theme.resolveAttribute(android.R.attr.windowNoTitle, tv, true) && tv.data != 0) {
                requestFeature(FEATURE_NO_TITLE);
            } else if (!hasFeature(FEATURE_NO_TITLE)
                    && theme.resolveAttribute(android.R.attr.windowActionBar, tv, true)
                    && tv.data != 0) {
                requestFeature(FEATURE_ACTION_BAR);
                if (theme.resolveAttribute(android.R.attr.windowActionBarOverlay, tv, true)
                        && tv.data != 0) {
                    requestFeature(FEATURE_ACTION_BAR_OVERLAY);
                }
            }
        }
        // Translucent and floating windows show what is behind them. AOSP derives the default
        // format from the window background's opacity, which these themes make translucent;
        // other windows stay opaque, as their surface is there.
        if (mIsFloating || theme.resolveAttribute(android.R.attr.windowIsTranslucent, tv, true)
                && tv.data != 0) {
            setDefaultWindowFormat(android.graphics.PixelFormat.TRANSLUCENT);
        }
        if (theme.resolveAttribute(android.R.attr.colorBackground, tv, true)) {
            int color = 0;
            if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT
                    && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                color = tv.data;
            } else if (tv.resourceId != 0) {
                try {
                    color = context.getColor(tv.resourceId);
                } catch (RuntimeException e) {
                    Log.w(TAG, "Cannot load colorBackground " + tv.string, e);
                }
            }
            if (android.graphics.Color.alpha(color) != 0) {
                mBacking = color | 0xff000000;
            }
        }
        // AOSP generateLayout: floating windows dim what is behind them unless the theme
        // says otherwise.
        final boolean dim = theme.resolveAttribute(android.R.attr.backgroundDimEnabled, tv, true)
                ? tv.data != 0 : mIsFloating;
        if (dim) {
            final WindowManager.LayoutParams params = getAttributes();
            if ((getForcedWindowFlags() & WindowManager.LayoutParams.FLAG_DIM_BEHIND) == 0) {
                params.flags |= WindowManager.LayoutParams.FLAG_DIM_BEHIND;
            }
            if (!haveDimAmount()) {
                params.dimAmount = theme.resolveAttribute(android.R.attr.backgroundDimAmount, tv,
                        true) && tv.type == TypedValue.TYPE_FLOAT ? tv.getFloat() : 0.5f;
            }
        }
        if (theme.resolveAttribute(android.R.attr.windowCloseOnTouchOutside, tv, true)) {
            setCloseOnTouchOutsideIfNotSet(tv.data != 0);
        }
        readSystemBarAttrs(context, theme, tv);
        TypedValue background = new TypedValue();
        if (theme.resolveAttribute(android.R.attr.windowBackground, background, true)) {
            if (background.type >= TypedValue.TYPE_FIRST_COLOR_INT
                    && background.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                decor.setBackgroundColor(background.data);
            } else if (background.resourceId != 0) {
                // AOSP generateLayout: the decor's background is the windowBackground drawable,
                // drawn before the content (a launch theme's splash layer-list).
                try {
                    decor.setBackground(context.getDrawable(background.resourceId));
                } catch (RuntimeException e) {
                    // A drawable we cannot load yet leaves the window without a background
                    // rather than failing the Activity.
                    Log.w(TAG, "Cannot load window background " + background.string, e);
                }
            }
        }
        if (mIsFloating && !hasFeature(FEATURE_NO_TITLE)) {
            // As AOSP DecorView.onResourcesLoaded: inflated without a parent (the layout's
            // root has no layout_width/height) and added filling the decor.
            decor.addView(mLayoutInflater.inflate(PrivateRes.id(context.getResources(), "layout",
                    "dialog_title_material"), null), new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            mContentParent = decor.findViewById(android.R.id.content);
            mTitleView = decor.findViewById(android.R.id.title);
            // An Activity's title reaches its window from onPostCreate (AOSP): until it sets
            // one, the window shows the Activity's (its label).
            showTitle(titleOrLabel());
        } else if (!mIsFloating && hasFeature(FEATURE_ACTION_BAR)) {
            FrameLayout content = new FrameLayout(context);
            content.setId(android.R.id.content);
            installActionBar(decor, content);
            mContentParent = content;
        } else {
            // AOSP generateLayout's screen_simple (a vertical LinearLayout with the action mode
            // bar's stub and the content, whose foreground is windowContentOverlay), added as
            // DecorView.onResourcesLoaded adds it. A non-floating window with a title and no
            // action bar would get screen_title's title bar there; it gets this one.
            decor.addView(mLayoutInflater.inflate(PrivateRes.id(context.getResources(),
                    "layout", "screen_simple"), null), new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            mContentParent = decor.findViewById(android.R.id.content);
        }
        decor.setElevation(mElevation);
        decor.setClipToOutline(mClipToOutline);
        mDecor = decor;
    }

    /**
     * A hidden framework attribute's value in {@code theme}, or null when the theme sets none
     * or {@code @null}.
     */
    private static TypedValue themeValue(android.content.res.Resources.Theme theme,
            String attr) {
        final int id = PrivateRes.id(theme.getResources(), "attr", attr);
        final TypedValue tv = new TypedValue();
        return id != 0 && theme.resolveAttribute(id, tv, true)
                && tv.type != TypedValue.TYPE_NULL ? tv : null;
    }

    /**
     * AOSP: the decor's Z, and manual surface insets for it (the window's shadow room), as
     * the window's attributes.
     */
    @Override
    public void setElevation(float elevation) {
        mElevation = elevation;
        final WindowManager.LayoutParams attrs = getAttributes();
        if (mDecor != null) {
            mDecor.setElevation(elevation);
            attrs.setSurfaceInsets(mDecor, true /*manual*/, false /*preservePrevious*/);
        }
        dispatchWindowAttributesChanged(attrs);
    }

    @Override
    public void setClipToOutline(boolean clipToOutline) {
        mClipToOutline = clipToOutline;
        if (mDecor != null) {
            mDecor.setClipToOutline(clipToOutline);
        }
    }

    /**
     * The decor's action bar (AOSP {@code screen_toolbar.xml}): a {@link android.widget.Toolbar}
     * styled by {@code actionBarStyle} in the {@code actionBarTheme} overlay, {@code height}
     * (else {@code actionBarSize}) tall, above the content, or over it for
     * {@code windowActionBarOverlay}.
     */
    private void installActionBar(DecorView decor, FrameLayout content) {
        final Context context = getContext();
        final TypedValue tv = new TypedValue();
        Context barContext = context;
        if (context.getTheme().resolveAttribute(android.R.attr.actionBarTheme, tv, true)
                && tv.resourceId != 0) {
            barContext = new android.view.ContextThemeWrapper(context, tv.resourceId);
        }
        // AOSP screen_toolbar.xml: the Toolbar has toolbarStyle; the ActionBarContainer around
        // it takes actionBarStyle's background and elevation (it wraps the toolbar exactly).
        final android.widget.Toolbar bar = new android.widget.Toolbar(barContext, null,
                android.R.attr.toolbarStyle);
        final android.content.res.TypedArray container = barContext.obtainStyledAttributes(
                null, new int[] {android.R.attr.background, android.R.attr.elevation},
                android.R.attr.actionBarStyle, 0);
        bar.setBackground(container.getDrawable(0));
        bar.setElevation(container.getDimension(1, 0));
        container.recycle();
        bar.setNavigationContentDescription(PrivateRes.id(context.getResources(), "string",
                "action_bar_up_description"));
        final int id = PrivateRes.id(context.getResources(), "id", "action_bar");
        if (id != 0) {
            bar.setId(id);
        }
        final android.content.res.TypedArray a = barContext.obtainStyledAttributes(null,
                new int[] {android.R.attr.height}, android.R.attr.actionBarStyle, 0);
        int height = a.getLayoutDimension(0, 0);
        a.recycle();
        if (height <= 0 && barContext.getTheme().resolveAttribute(android.R.attr.actionBarSize,
                tv, true)) {
            height = TypedValue.complexToDimensionPixelSize(tv.data,
                    context.getResources().getDisplayMetrics());
        }
        final ViewGroup.LayoutParams barParams = new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height > 0 ? height
                        : ViewGroup.LayoutParams.WRAP_CONTENT);
        if (hasFeature(FEATURE_ACTION_BAR_OVERLAY)) {
            decor.addView(content, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            decor.addView(bar, barParams);
        } else {
            final android.widget.LinearLayout column = new android.widget.LinearLayout(context);
            column.setOrientation(android.widget.LinearLayout.VERTICAL);
            column.addView(bar, barParams);
            column.addView(content, new android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            decor.addView(column, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        mActionBar = new ToolbarActionBar(bar, titleOrLabel(), getCallback(), true);
    }

    /** The window's title, else its Activity's (its label until it sets one, as AOSP). */
    public CharSequence titleOrLabel() {
        return mTitle == null && getContext() instanceof android.app.Activity activity
                ? activity.getTitle() : mTitle;
    }

    /** The decor's action bar, installing the decor first (AOSP initWindowDecorActionBar). */
    public android.app.ActionBar getWindowActionBar() {
        installDecor();
        return mActionBar;
    }

    /** AOSP {@code PhoneWindow.generateLayout}'s system bar attrs (setters called earlier win). */
    private void readSystemBarAttrs(Context context, android.content.res.Resources.Theme theme,
            TypedValue tv) {
        if (!mForcedStatusBarColor) {
            mStatusBarColor = color(context, theme, android.R.attr.statusBarColor, 0xFF000000, tv);
        }
        if (!mForcedNavigationBarColor) {
            mNavigationBarColor = color(context, theme, android.R.attr.navigationBarColor,
                    0xFF000000, tv);
        }
        if (!mForcedNavigationBarDividerColor) {
            mNavigationBarDividerColor = color(context, theme,
                    android.R.attr.navigationBarDividerColor, 0, tv);
        }
        if (theme.resolveAttribute(android.R.attr.enforceStatusBarContrast, tv, true)) {
            mEnforceStatusBarContrast = tv.data != 0;
        }
        if (theme.resolveAttribute(android.R.attr.enforceNavigationBarContrast, tv, true)) {
            mEnforceNavigationBarContrast = tv.data != 0;
        }
        int light = 0;
        if (theme.resolveAttribute(android.R.attr.windowLightStatusBar, tv, true)
                && tv.data != 0) {
            light |= WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
        }
        if (theme.resolveAttribute(android.R.attr.windowLightNavigationBar, tv, true)
                && tv.data != 0) {
            light |= WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        }
        mInsetsController.setLegacyLightBars(light);
    }

    private static int color(Context context, android.content.res.Resources.Theme theme, int attr,
            int def, TypedValue tv) {
        if (!theme.resolveAttribute(attr, tv, true)) {
            return def;
        }
        if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return tv.data;
        }
        return tv.resourceId != 0 ? context.getColor(tv.resourceId) : def;
    }

    @Override
    public WindowInsetsController getInsetsController() {
        return mInsetsController;
    }

    @Override
    public void setNavigationBarDividerColor(int dividerColor) {
        mNavigationBarDividerColor = dividerColor;
        mForcedNavigationBarDividerColor = true;
    }

    @Override
    public int getNavigationBarDividerColor() {
        return mNavigationBarDividerColor;
    }

    @Override
    public void setStatusBarContrastEnforced(boolean ensureContrast) {
        mEnforceStatusBarContrast = ensureContrast;
    }

    @Override
    public boolean isStatusBarContrastEnforced() {
        return mEnforceStatusBarContrast;
    }

    @Override
    public void setNavigationBarContrastEnforced(boolean enforceContrast) {
        mEnforceNavigationBarContrast = enforceContrast;
    }

    @Override
    public boolean isNavigationBarContrastEnforced() {
        return mEnforceNavigationBarContrast;
    }

    /**
     * The window's insets controller. There are no controllable bars, so listeners hear 0
     * types once and animation requests are cancelled.
     */
    static final class InsetsController implements WindowInsetsController {
        private static final int LIGHT_BARS = APPEARANCE_LIGHT_STATUS_BARS
                | APPEARANCE_LIGHT_NAVIGATION_BARS;
        private int mAppearance;
        /** Set once the app sets the appearance; then theme and legacy flags no longer apply. */
        private boolean mAppearanceControlled;
        private int mBehavior = BEHAVIOR_DEFAULT;
        /** Types hidden through {@link #hide} (or legacy system UI visibility flags). */
        int mHiddenTypes;

        @Override
        public void setSystemBarsAppearance(int appearance, int mask) {
            mAppearanceControlled = true;
            mAppearance = (mAppearance & ~mask) | (appearance & mask);
        }

        /** Light bars from the theme or {@code SYSTEM_UI_FLAG_LIGHT_*} (AOSP ViewRootImpl). */
        void setLegacyLightBars(int appearance) {
            if (!mAppearanceControlled) {
                mAppearance = (mAppearance & ~LIGHT_BARS) | (appearance & LIGHT_BARS);
            }
        }

        @Override
        public int getSystemBarsAppearance() {
            return mAppearance;
        }

        @Override
        public void setSystemBarsBehavior(int behavior) {
            mBehavior = behavior;
        }

        @Override
        public int getSystemBarsBehavior() {
            return mBehavior;
        }

        @Override
        public void hide(int types) {
            mHiddenTypes |= types;
        }

        @Override
        public void show(int types) {
            mHiddenTypes &= ~types;
        }

        @Override
        public void addOnControllableInsetsChangedListener(
                OnControllableInsetsChangedListener listener) {
            listener.onControllableInsetsChanged(this, 0);
        }

        @Override
        public void removeOnControllableInsetsChangedListener(
                OnControllableInsetsChangedListener listener) {
        }

        @Override
        public void controlWindowInsetsAnimation(int types, long durationMillis,
                android.view.animation.Interpolator interpolator,
                android.os.CancellationSignal cancellationSignal,
                android.view.WindowInsetsAnimationControlListener listener) {
            listener.onCancelled(null);
        }
    }

    private void contentChanged() {
        final Callback cb = getCallback();
        if (cb != null) {
            cb.onContentChanged();
        }
    }

    @Override
    public void setContentView(int layoutResID) {
        installDecor();
        mContentParent.removeAllViews();
        mLayoutInflater.inflate(layoutResID, mContentParent);
        contentChanged();
    }

    @Override
    public void setContentView(View view) {
        setContentView(view, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    @Override
    public void setContentView(View view, ViewGroup.LayoutParams params) {
        installDecor();
        mContentParent.removeAllViews();
        mContentParent.addView(view, params);
        contentChanged();
    }

    @Override
    public void addContentView(View view, ViewGroup.LayoutParams params) {
        installDecor();
        mContentParent.addView(view, params);
        contentChanged();
    }

    @Override
    public View getDecorView() {
        installDecor();
        return mDecor;
    }

    @Override
    public View peekDecorView() {
        return mDecor;
    }

    @Override
    public android.window.OnBackInvokedDispatcher getOnBackInvokedDispatcher() {
        return mBackDispatcher;
    }

    @Override
    public LayoutInflater getLayoutInflater() {
        return mLayoutInflater;
    }

    @Override
    public View getCurrentFocus() {
        return mDecor != null ? mDecor.findFocus() : null;
    }

    @Override
    public boolean superDispatchTouchEvent(MotionEvent event) {
        return mDecor != null && mDecor.superDispatchTouchEvent(event);
    }

    @Override
    public boolean superDispatchKeyEvent(KeyEvent event) {
        return mDecor != null && mDecor.superDispatchKeyEvent(event);
    }

    @Override
    public boolean superDispatchKeyShortcutEvent(KeyEvent event) {
        return mDecor != null && mDecor.superDispatchKeyShortcutEvent(event);
    }

    @Override
    public boolean superDispatchGenericMotionEvent(MotionEvent event) {
        return mDecor != null && mDecor.superDispatchGenericMotionEvent(event);
    }

    @Override
    public boolean superDispatchTrackballEvent(MotionEvent event) {
        return false;
    }

    @Override
    public boolean isFloating() {
        return mIsFloating;
    }

    /**
     * The opaque color a translucent, non-floating Activity window shows where nothing of its
     * app is beneath it (it is the lowest Activity drawn; on a phone the launcher would be):
     * the theme's {@code colorBackground}, else black. 0 for other windows, which keep
     * showing what is behind them.
     */
    int backing() {
        return mIsFloating || !android.graphics.PixelFormat.formatHasAlpha(getAttributes().format)
                ? 0 : mBacking;
    }

    @Override
    public void setTitle(CharSequence title) {
        mTitle = title;
        getAttributes().setTitle(title);
        if (mActionBar != null) {
            mActionBar.setWindowTitle(title);
        }
        showTitle(title);
        // The toplevel or dialog showing this window takes the title too.
        droiduin.display.Window.titleChanged(mDecor, title);
    }

    /** Shows {@code title} in a floating window's title view (hidden when empty). */
    private void showTitle(CharSequence title) {
        if (mTitleView != null) {
            mTitleView.setText(title);
            mTitleView.setVisibility(title == null || title.length() == 0 ? View.GONE
                    : View.VISIBLE);
        }
    }

    @Override
    @Deprecated
    public void setTitleColor(int textColor) {
    }

    @Override
    public void takeKeyEvents(boolean get) {
    }

    @Override
    public int getVolumeControlStream() {
        return mVolumeControlStream;
    }

    @Override
    public void setVolumeControlStream(int streamType) {
        mVolumeControlStream = streamType;
    }

    @Override
    protected void onActive() {
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
    }

    /**
     * {@code Activity.setTranslucent}: the window of a translucent theme becomes opaque, or
     * translucent again (its default format; a format the app set wins).
     */
    public void setTranslucent(boolean translucent) {
        setDefaultWindowFormat(translucent ? android.graphics.PixelFormat.TRANSLUCENT
                : android.graphics.PixelFormat.OPAQUE);
    }

    /** Also applies the flags the root reads itself ({@code FLAG_KEEP_SCREEN_ON}). */
    @Override
    protected void dispatchWindowAttributesChanged(WindowManager.LayoutParams attrs) {
        super.dispatchWindowAttributesChanged(attrs);
        if (mDecor != null && mDecor.getParent() instanceof ViewRoot root) {
            root.windowAttributesChanged();
        }
    }

    @Override
    public void setBackgroundDrawable(android.graphics.drawable.Drawable drawable) {
        installDecor();
        // As AOSP DecorView.setWindowBackground: the decor's padding is the background's, so
        // a transparent background drops a dialog theme's inset (Compose dialogs and sheets).
        android.graphics.Rect padding = new android.graphics.Rect();
        if (drawable == null || !drawable.getPadding(padding)) {
            padding.setEmpty();
        }
        mDecor.setBackground(drawable);
        mDecor.setPadding(padding.left, padding.top, padding.right, padding.bottom);
    }

    @Override
    public void closeAllPanels() {
        closePanel(FEATURE_OPTIONS_PANEL);
        closePanel(FEATURE_CONTEXT_MENU);
    }

    @Override
    public void invalidatePanelMenu(int featureId) {
        if (featureId == FEATURE_OPTIONS_PANEL && mActionBar != null) {
            mActionBar.invalidateOptionsMenu();
        }
    }
    @Override
    public void closePanel(int featureId) {
        if (featureId == FEATURE_OPTIONS_PANEL && mActionBar != null) {
            mActionBar.closeOptionsMenu();
        } else if (featureId == FEATURE_OPTIONS_PANEL && mOptionsPanel != null) {
            mOptionsPanel.dismiss();
        } else if (featureId == FEATURE_CONTEXT_MENU && mContextMenuHelper != null) {
            mContextMenuHelper.dismiss();
        }
    }

    /**
     * AOSP {@code DecorView.showContextMenuForChildInternal}: {@code originalView} and its
     * ancestors fill the window's context menu, shown as a popup at ({@code x}, {@code y}) in
     * the view's coordinates, or at its top-left corner when they are NaN (AOSP shows a dialog
     * then). Picks go to the callback as {@code FEATURE_CONTEXT_MENU}, which is told when the
     * menu closes.
     */
    boolean showContextMenu(View originalView, float x, float y) {
        if (mContextMenuHelper != null) {
            mContextMenuHelper.dismiss();
            mContextMenuHelper = null;
        }
        final Callback cb = getCallback();
        if (mContextMenu == null) {
            mContextMenu = new com.android.internal.view.menu.ContextMenuBuilder(getContext());
            mContextMenu.setCallback(new com.android.internal.view.menu.MenuBuilder.Callback() {
                @Override
                public boolean onMenuItemSelected(com.android.internal.view.menu.MenuBuilder m,
                        android.view.MenuItem item) {
                    final Callback c = getCallback();
                    return c != null && c.onMenuItemSelected(FEATURE_CONTEXT_MENU, item);
                }

                @Override
                public void onMenuModeChange(com.android.internal.view.menu.MenuBuilder m) {
                }
            });
        } else {
            mContextMenu.clearAll();
        }
        final boolean anchored = !Float.isNaN(x) && !Float.isNaN(y);
        final com.android.internal.view.menu.ContextMenuBuilder menu = mContextMenu;
        final com.android.internal.view.menu.MenuPopupHelper helper = menu.showPopup(
                getContext(), originalView, anchored ? x : 0, anchored ? y : 0);
        if (helper == null) {
            return false;
        }
        helper.setOnDismissListener(new android.widget.PopupWindow.OnDismissListener() {
            @Override
            public void onDismiss() {
                if (mContextMenuHelper == helper) {
                    mContextMenuHelper = null;
                }
                if (cb != null) {
                    cb.onPanelClosed(FEATURE_CONTEXT_MENU, menu);
                }
            }
        });
        mContextMenuHelper = helper;
        return true;
    }

    @Override
    @Deprecated
    public int getNavigationBarColor() {
        return mNavigationBarColor;
    }

    @Override
    @Deprecated
    public int getStatusBarColor() {
        return mStatusBarColor;
    }

    @Override
    public boolean isShortcutKey(int keyCode, android.view.KeyEvent event) {
        com.android.internal.view.menu.MenuBuilder menu =
                panelMenu(FEATURE_OPTIONS_PANEL, getCallback());
        return menu != null && menu.isShortcutKey(keyCode, event);
    }

    /**
     * A fresh options menu, created and prepared by {@code cb}, whose picks go back to it;
     * null if there is no callback or it declines the panel.
     */
    private com.android.internal.view.menu.MenuBuilder panelMenu(final int featureId,
            final Callback cb) {
        if (featureId != FEATURE_OPTIONS_PANEL || cb == null) {
            return null;
        }
        com.android.internal.view.menu.MenuBuilder menu =
                new com.android.internal.view.menu.MenuBuilder(getContext());
        // Alphabetic shortcuts unless the keyboard is numeric (AOSP preparePanel).
        menu.setQwertyMode(android.view.KeyCharacterMap.load(
                android.view.KeyCharacterMap.VIRTUAL_KEYBOARD).getKeyboardType()
                != android.view.KeyCharacterMap.NUMERIC);
        if (!cb.onCreatePanelMenu(featureId, menu) || !cb.onPreparePanel(featureId, null, menu)) {
            return null;
        }
        menu.setCallback(new com.android.internal.view.menu.MenuBuilder.Callback() {
            @Override
            public boolean onMenuItemSelected(com.android.internal.view.menu.MenuBuilder m,
                    android.view.MenuItem item) {
                return cb.onMenuItemSelected(featureId, item);
            }

            @Override
            public void onMenuModeChange(com.android.internal.view.menu.MenuBuilder m) {
            }
        });
        return menu;
    }

    /**
     * Opens the options menu (the only panel) as a popup menu at the window's top end: the
     * callback creates and prepares it, picks items and is told when it closes.
     */
    @Override
    public void openPanel(int featureId, android.view.KeyEvent event) {
        final Callback cb = getCallback();
        if (featureId != FEATURE_OPTIONS_PANEL || cb == null || mDecor == null
                || (mOptionsPanel != null && mOptionsPanel.isShowing())) {
            return;
        }
        if (mActionBar != null) {
            // The decor bar owns the options menu: its overflow opens.
            mActionBar.openOptionsMenu();
            return;
        }
        final com.android.internal.view.menu.MenuBuilder menu = panelMenu(featureId, cb);
        if (menu == null || !menu.hasVisibleItems()) {
            return;
        }
        final com.android.internal.view.menu.MenuPopupHelper helper =
                new com.android.internal.view.menu.MenuPopupHelper(getContext(), menu, mDecor);
        helper.setGravity(android.view.Gravity.END);
        helper.setOnDismissListener(new android.widget.PopupWindow.OnDismissListener() {
            @Override
            public void onDismiss() {
                mOptionsPanel = null;
                cb.onPanelClosed(featureId, menu);
            }
        });
        mOptionsPanel = helper;
        // A drop-down from the decor's bottom, moved up to the window's top.
        helper.show(0, -mDecor.getHeight());
        cb.onMenuOpened(featureId, menu);
    }

    @Override
    public boolean performContextMenuIdentifierAction(int p0, int p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#performContextMenuIdentifierAction(int,int)");
    }

    @Override
    public boolean performPanelIdentifierAction(int p0, int p1, int p2) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#performPanelIdentifierAction(int,int,int)");
    }

    /** Runs the options menu item whose shortcut {@code event} is (no panel is shown). */
    @Override
    public boolean performPanelShortcut(int featureId, int keyCode, android.view.KeyEvent event,
            int flags) {
        com.android.internal.view.menu.MenuBuilder menu = panelMenu(featureId, getCallback());
        return menu != null && menu.performShortcut(keyCode, event, flags);
    }

    @Override
    public void restoreHierarchyState(android.os.Bundle p0) {
        if (mContentParent == null) {
            return;
        }
        android.util.SparseArray<android.os.Parcelable> states =
                p0.getSparseParcelableArray(VIEWS_TAG);
        if (states != null) {
            mContentParent.restoreHierarchyState(states);
        }
        int focusedId = p0.getInt(FOCUSED_ID_TAG, View.NO_ID);
        if (focusedId != View.NO_ID) {
            View focus = mContentParent.findViewById(focusedId);
            if (focus != null) {
                focus.requestFocus();
            }
        }
    }

    /** AOSP PhoneWindow: the content views' states and the focused view (no panels). */
    @Override
    public android.os.Bundle saveHierarchyState() {
        android.os.Bundle outState = new android.os.Bundle();
        if (mContentParent == null) {
            return outState;
        }
        android.util.SparseArray<android.os.Parcelable> states = new android.util.SparseArray<>();
        mContentParent.saveHierarchyState(states);
        outState.putSparseParcelableArray(VIEWS_TAG, states);
        View focused = mContentParent.findFocus();
        if (focused != null && focused.getId() != View.NO_ID) {
            outState.putInt(FOCUSED_ID_TAG, focused.getId());
        }
        return outState;
    }

    @Override
    public void setChildDrawable(int p0, android.graphics.drawable.Drawable p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setChildDrawable(int,android.graphics.drawable.Drawable)");
    }

    @Override
    public void setChildInt(int p0, int p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setChildInt(int,int)");
    }

    @Override
    public void setDecorCaptionShade(int p0) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setDecorCaptionShade(int)");
    }

    @Override
    public void setFeatureDrawable(int p0, android.graphics.drawable.Drawable p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setFeatureDrawable(int,android.graphics.drawable.Drawable)");
    }

    @Override
    public void setFeatureDrawableAlpha(int p0, int p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setFeatureDrawableAlpha(int,int)");
    }

    @Override
    public void setFeatureDrawableResource(int p0, int p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setFeatureDrawableResource(int,int)");
    }

    @Override
    public void setFeatureDrawableUri(int p0, android.net.Uri p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setFeatureDrawableUri(int,android.net.Uri)");
    }

    @Override
    public void setFeatureInt(int p0, int p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setFeatureInt(int,int)");
    }

    @Override
    @Deprecated
    public void setNavigationBarColor(int color) {
        mNavigationBarColor = color;
        mForcedNavigationBarColor = true;
    }

    @Override
    public void setResizingCaptionDrawable(android.graphics.drawable.Drawable p0) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#setResizingCaptionDrawable(android.graphics.drawable.Drawable)");
    }

    @Override
    @Deprecated
    public void setStatusBarColor(int color) {
        mStatusBarColor = color;
        mForcedStatusBarColor = true;
        droiduin.display.Window.captionColorChanged(peekDecorView());
    }

    @Override
    public void takeInputQueue(android.view.InputQueue.Callback p0) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#takeInputQueue(android.view.InputQueue.Callback)");
    }

    @Override
    public void takeSurface(android.view.SurfaceHolder.Callback2 p0) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#takeSurface(android.view.SurfaceHolder.Callback2)");
    }

    @Override
    public void togglePanel(int p0, android.view.KeyEvent p1) {
        throw new droiduin.NotImplemented("droiduin.view.PhoneWindow#togglePanel(int,android.view.KeyEvent)");
    }
}
