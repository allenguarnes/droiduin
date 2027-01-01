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
 * background is the theme's {@code windowBackground} and whose Z is {@code windowElevation},
 * holding the decor layout AOSP's {@code generateLayout} picks for the window's features:
 * {@code screen_simple} without a title, {@code screen_title} (the old title bar) with a title
 * and no action bar, {@code screen_toolbar} with an action bar (its
 * {@code ActionBarOverlayLayout} lays the content out under the {@code ActionBarContainer}, or
 * beneath it for {@code FEATURE_ACTION_BAR_OVERLAY}; an Activity's bar is a
 * {@code WindowDecorActionBar} over it, and the options menu is prepared into it as AOSP's
 * options panel), and the theme's dialog title layout for floating windows. The content goes
 * in the layout's {@code android.R.id.content}. Floating windows (themes with
 * {@code windowIsFloating}, i.e. dialogs) wrap their content, honor
 * {@code windowCloseOnTouchOutside}, and hide an empty title. The window's default format is
 * opaque, translucent for {@code windowIsTranslucent} and floating themes; a translucent,
 * non-floating Activity window with nothing of its app beneath is backed with the theme's
 * {@code colorBackground} ({@link #backing}). Any window of wrapped width (floating, or
 * set so as Compose dialogs do) is at least {@code windowMinWidthMajor}/{@code Minor} wide.
 * Without an action bar the options panel opens as a popup menu at the window's top end.
 * Context menus open as popups at the pointer. Desktop windows have no system bars: the bar
 * colors, divider, contrast flags and the {@link WindowInsetsController} appearance, behavior
 * and hidden types are stored and reported (theme defaults from {@code statusBarColor},
 * {@code navigationBarColor}, {@code navigationBarDividerColor}, {@code windowLightStatusBar},
 * {@code windowLightNavigationBar} and the {@code enforce*Contrast} attrs) but nothing is
 * drawn and insets stay zero. Members without a body here throw {@link droiduin.NotImplemented}.
 */
public final class PhoneWindow extends Window {
    private static final String TAG = "PhoneWindow";
    private static final String VIEWS_TAG = "android:views";
    private static final String FOCUSED_ID_TAG = "android:focusedViewId";
    private static final String ACTION_BAR_TAG = "android:ActionBar";
    /** AOSP {@code Window.FEATURE_MAX} (hidden): the highest feature id. */
    private static final int FEATURE_MAX = FEATURE_ACTIVITY_TRANSITIONS;
    private final LayoutInflater mLayoutInflater;
    private DecorView mDecor;
    private ViewGroup mContentParent;
    private int mVolumeControlStream = -1;
    private final BackDispatcher mBackDispatcher;
    private boolean mIsFloating;
    /** AOSP: whether the framework fits the content to the window's insets. */
    private boolean mDecorFitsSystemWindows = true;
    /**
     * AOSP {@code mEdgeToEdgeEnforced}: an app targeting Android 15 or later lays out edge to
     * edge, so its decor never fits system windows ({@link #setDecorFitsSystemWindows}).
     */
    private boolean mEdgeToEdgeEnforced;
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
    /** An Activity's decor action bar (themes with {@code windowActionBar}), else null. */
    private com.android.internal.app.WindowDecorActionBar mActionBar;
    /** The decor layout's {@code decor_content_parent} ({@code screen_toolbar}), else null. */
    private com.android.internal.widget.DecorContentParent mDecorContentParent;
    private int mUiOptions;
    private int mIconRes;
    private int mLogoRes;
    /**
     * The options menu the decor's action bar shows (AOSP's options {@code PanelFeatureState}
     * with a decor content parent): prepared, refreshed and frozen action view states.
     */
    private com.android.internal.view.menu.MenuBuilder mOptionsMenu;
    private boolean mOptionsMenuPrepared;
    private boolean mOptionsMenuRefreshContent;
    private android.os.Bundle mOptionsMenuFrozenActionViewState;
    private boolean mClosingActionMenu;
    private int mInvalidatePanelMenuFeatures;
    private boolean mInvalidatePanelMenuPosted;
    private final Runnable mInvalidatePanelMenuRunnable = new Runnable() {
        @Override
        public void run() {
            for (int i = 0; i <= FEATURE_MAX; i++) {
                if ((mInvalidatePanelMenuFeatures & 1 << i) != 0) {
                    doInvalidatePanelMenu(i);
                }
            }
            mInvalidatePanelMenuPosted = false;
            mInvalidatePanelMenuFeatures = 0;
        }
    };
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
        // AOSP generateLayout: edge-to-edge enforcement (targetSdk 35 and up, unless the theme
        // opts out) stops the decor fitting system windows. With the framework action bar the
        // content then lays out under the bar (ActionBarOverlayLayout), as on Android 15.
        mEdgeToEdgeEnforced = !(theme.resolveAttribute(
                android.R.attr.windowOptOutEdgeToEdgeEnforcement, tv, true) && tv.data != 0)
                && context.getApplicationInfo().targetSdkVersion
                        >= android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM;
        if (mEdgeToEdgeEnforced) {
            mDecorFitsSystemWindows = false;
        }
        // AOSP generateLayout (top-level windows): the decor's Z and outline clipping.
        mElevation = theme.resolveAttribute(android.R.attr.windowElevation, tv, true)
                && tv.type == TypedValue.TYPE_DIMENSION
                ? tv.getDimension(context.getResources().getDisplayMetrics()) : 0;
        mClipToOutline = theme.resolveAttribute(android.R.attr.windowClipToOutline, tv, true)
                && tv.data != 0;
        if (mIsFloating) {
            setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        // AOSP generateLayout: the window features the theme asks for.
        if (theme.resolveAttribute(android.R.attr.windowNoTitle, tv, true) && tv.data != 0) {
            requestFeature(FEATURE_NO_TITLE);
        } else if (theme.resolveAttribute(android.R.attr.windowActionBar, tv, true)
                && tv.data != 0) {
            // Don't allow an action bar if there is no title.
            requestFeature(FEATURE_ACTION_BAR);
        }
        if (theme.resolveAttribute(android.R.attr.windowActionBarOverlay, tv, true)
                && tv.data != 0) {
            requestFeature(FEATURE_ACTION_BAR_OVERLAY);
        }
        if (theme.resolveAttribute(android.R.attr.windowActionModeOverlay, tv, true)
                && tv.data != 0) {
            requestFeature(FEATURE_ACTION_MODE_OVERLAY);
        }
        if (theme.resolveAttribute(android.R.attr.windowActivityTransitions, tv, true)
                && tv.data != 0) {
            requestFeature(FEATURE_ACTIVITY_TRANSITIONS);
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
        // AOSP DecorView.onResourcesLoaded: the layout is inflated without a parent (its root
        // has no layout_width/height) and added filling the decor.
        decor.addView(mLayoutInflater.inflate(decorLayout(context, theme), null), 0,
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        mContentParent = decor.findViewById(android.R.id.content);
        if (mContentParent == null) {
            throw new RuntimeException("Window couldn't find content container view");
        }
        decor.setElevation(mElevation);
        decor.setClipToOutline(mClipToOutline);
        mDecor = decor;
        // AOSP installDecor: the decor fits system windows only while the window does.
        decor.makeFrameworkOptionalFitsSystemWindows();

        // AOSP installDecor: the decor content parent (screen_toolbar's ActionBarOverlayLayout)
        // carries the action bar, else the layout's title view shows the title.
        mDecorContentParent = decor.findViewById(PrivateRes.id(context.getResources(), "id",
                "decor_content_parent"));
        if (mDecorContentParent != null) {
            if (context instanceof android.app.Activity activity) {
                // AOSP Activity.initWindowDecorActionBar: the window's default icon and logo
                // are the activity's.
                try {
                    final android.content.pm.ActivityInfo info = context.getPackageManager()
                            .getActivityInfo(activity.getComponentName(), 0);
                    if (mIconRes == 0) {
                        mIconRes = info.getIconResource();
                    }
                    if (mLogoRes == 0) {
                        mLogoRes = info.getLogoResource();
                    }
                } catch (android.content.pm.PackageManager.NameNotFoundException e) {
                    Log.w(TAG, "No activity info for " + activity.getComponentName());
                }
            }
            mDecorContentParent.setWindowCallback(getCallback());
            if (mDecorContentParent.getTitle() == null) {
                mDecorContentParent.setWindowTitle(mTitle);
            }
            final int localFeatures = getLocalFeatures();
            for (int i = 0; i < FEATURE_MAX; i++) {
                if ((localFeatures & (1 << i)) != 0) {
                    mDecorContentParent.initFeature(i);
                }
            }
            mDecorContentParent.setUiOptions(mUiOptions);
            if (mIconRes != 0 && !mDecorContentParent.hasIcon()) {
                mDecorContentParent.setIcon(mIconRes);
            } else if (mIconRes == 0 && !mDecorContentParent.hasIcon()) {
                mDecorContentParent.setIcon(
                        context.getPackageManager().getDefaultActivityIcon());
            }
            if (mLogoRes != 0 && !mDecorContentParent.hasLogo()) {
                mDecorContentParent.setLogo(mLogoRes);
            }
            // Panel menu invalidation is deferred, avoiding the app's onCreateOptionsMenu in
            // the middle of onCreate.
            if (mOptionsMenu == null) {
                invalidatePanelMenu(FEATURE_ACTION_BAR);
            }
            // AOSP Activity.initWindowDecorActionBar: an Activity's bar over the decor.
            if (context instanceof android.app.Activity activity
                    && hasFeature(FEATURE_ACTION_BAR)) {
                mActionBar = new com.android.internal.app.WindowDecorActionBar(activity);
                mActionBar.setDefaultDisplayHomeAsUpEnabled(
                        activity.getParentActivityIntent() != null);
            }
        } else {
            mTitleView = decor.findViewById(android.R.id.title);
            if (mTitleView != null) {
                if ((getLocalFeatures() & (1 << FEATURE_NO_TITLE)) != 0) {
                    final View titleContainer = decor.findViewById(PrivateRes.id(
                            context.getResources(), "id", "title_container"));
                    if (titleContainer != null) {
                        titleContainer.setVisibility(View.GONE);
                    } else {
                        mTitleView.setVisibility(View.GONE);
                    }
                    if (mContentParent instanceof FrameLayout frame) {
                        frame.setForeground(null);
                    }
                    mTitleView = null;
                } else {
                    showTitle(mTitle);
                }
            }
        }
    }

    /**
     * AOSP {@code generateLayout}'s choice of decor layout for the window's local features.
     * The legacy {@code screen_action_bar} (an {@code ActionBarView}, which is not ported) is
     * replaced by {@code screen_toolbar}, the Material themes' layout.
     */
    private int decorLayout(Context context, android.content.res.Resources.Theme theme) {
        final android.content.res.Resources res = context.getResources();
        final int features = getLocalFeatures();
        if ((features & ((1 << FEATURE_LEFT_ICON) | (1 << FEATURE_RIGHT_ICON))) != 0) {
            return mIsFloating ? themeResource(theme, "dialogTitleIconsDecorLayout")
                    : PrivateRes.id(res, "layout", "screen_title_icons");
        } else if ((features & ((1 << FEATURE_PROGRESS)
                | (1 << FEATURE_INDETERMINATE_PROGRESS))) != 0
                && (features & (1 << FEATURE_ACTION_BAR)) == 0) {
            // Special case for a window with only a progress bar (and title).
            return PrivateRes.id(res, "layout", "screen_progress");
        } else if ((features & (1 << FEATURE_CUSTOM_TITLE)) != 0) {
            return mIsFloating ? themeResource(theme, "dialogCustomTitleDecorLayout")
                    : PrivateRes.id(res, "layout", "screen_custom_title");
        } else if ((features & (1 << FEATURE_NO_TITLE)) == 0) {
            if (mIsFloating) {
                return themeResource(theme, "dialogTitleDecorLayout");
            } else if ((features & (1 << FEATURE_ACTION_BAR)) != 0) {
                final int layout = themeResource(theme, "windowActionBarFullscreenDecorLayout");
                final int toolbar = PrivateRes.id(res, "layout", "screen_toolbar");
                return layout == 0 || layout == PrivateRes.id(res, "layout", "screen_action_bar")
                        ? toolbar : layout;
            } else {
                return PrivateRes.id(res, "layout", "screen_title");
            }
        } else if ((features & (1 << FEATURE_ACTION_MODE_OVERLAY)) != 0) {
            return PrivateRes.id(res, "layout", "screen_simple_overlay_action_mode");
        } else {
            return PrivateRes.id(res, "layout", "screen_simple");
        }
    }

    /** The resource a hidden framework theme attribute names, else 0. */
    private static int themeResource(android.content.res.Resources.Theme theme, String attr) {
        final TypedValue tv = themeValue(theme, attr);
        return tv != null ? tv.resourceId : 0;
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

    /** The decor's action bar, installing the decor first (AOSP initWindowDecorActionBar). */
    public android.app.ActionBar getWindowActionBar() {
        installDecor();
        // Through Object, as Activity.getActionBar: no verifier load of the bar classes.
        return (android.app.ActionBar) (Object) mActionBar;
    }

    /** AOSP: no title dominates the action bar. */
    @Override
    public boolean requestFeature(int featureId) {
        if (hasFeature(FEATURE_NO_TITLE) && featureId == FEATURE_ACTION_BAR) {
            return false; // Ignore. No title dominates.
        }
        return super.requestFeature(featureId);
    }

    @Override
    public void setUiOptions(int uiOptions) {
        mUiOptions = uiOptions;
    }

    @Override
    public void setUiOptions(int uiOptions, int mask) {
        mUiOptions = (mUiOptions & ~mask) | (uiOptions & mask);
    }

    @Override
    public void setIcon(int resId) {
        mIconRes = resId;
        if (mDecorContentParent != null) {
            mDecorContentParent.setIcon(resId);
        }
    }

    @Override
    public void setLogo(int resId) {
        mLogoRes = resId;
        if (mDecorContentParent != null) {
            mDecorContentParent.setLogo(resId);
        }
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
        if (mDecorContentParent != null) {
            mDecorContentParent.notifyContentChanged();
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
        if (mTitleView != null) {
            showTitle(title);
        } else if (mDecorContentParent != null) {
            mDecorContentParent.setWindowTitle(title);
        }
        // The toplevel or dialog showing this window takes the title too.
        droiduin.display.Window.titleChanged(mDecor, title);
    }

    /** Shows {@code title} in the title view; a floating window's is hidden when empty. */
    private void showTitle(CharSequence title) {
        if (mTitleView != null) {
            mTitleView.setText(title);
            if (mIsFloating) {
                mTitleView.setVisibility(title == null || title.length() == 0 ? View.GONE
                        : View.VISIBLE);
            }
        }
    }

    @Override
    @Deprecated
    public void setTitleColor(int textColor) {
        if (mTitleView != null) {
            mTitleView.setTextColor(textColor);
        }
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

    @Override
    public void setDecorFitsSystemWindows(boolean decorFitsSystemWindows) {
        if (mEdgeToEdgeEnforced) {
            return;
        }
        mDecorFitsSystemWindows = decorFitsSystemWindows;
        applyDecorFitsSystemWindows();
    }

    @Override
    public boolean decorFitsSystemWindows() {
        return mDecorFitsSystemWindows;
    }

    private void applyDecorFitsSystemWindows() {
        if (mDecor != null && mDecor.getParent() instanceof ViewRoot root) {
            root.setContentFitsSystemWindows(mDecorFitsSystemWindows);
        }
    }

    /** AOSP {@code onViewRootImplSet}: the decor was added to {@code root}. */
    void onViewRootSet(ViewRoot root) {
        root.setContentFitsSystemWindows(mDecorFitsSystemWindows);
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
        mInvalidatePanelMenuFeatures |= 1 << featureId;
        if (!mInvalidatePanelMenuPosted && mDecor != null) {
            mDecor.postOnAnimation(mInvalidatePanelMenuRunnable);
            mInvalidatePanelMenuPosted = true;
        }
    }

    /**
     * AOSP {@code doInvalidatePanelMenu}: the options menu is cleared and, with the decor's
     * action bar, prepared again into it (the popup panel builds a fresh one when opened).
     */
    private void doInvalidatePanelMenu(int featureId) {
        if ((featureId != FEATURE_ACTION_BAR && featureId != FEATURE_OPTIONS_PANEL)
                || mDecorContentParent == null) {
            return;
        }
        if (mOptionsMenu != null) {
            final android.os.Bundle savedActionViewStates = new android.os.Bundle();
            mOptionsMenu.saveActionViewStates(savedActionViewStates);
            if (savedActionViewStates.size() > 0) {
                mOptionsMenuFrozenActionViewState = savedActionViewStates;
            }
            // This will be started again when the panel is prepared.
            mOptionsMenu.stopDispatchingItemsChanged();
            mOptionsMenu.clear();
        }
        mOptionsMenuRefreshContent = true;
        mOptionsMenuPrepared = false;
        prepareActionBarMenu(null);
    }

    /**
     * AOSP {@code preparePanel} for the options panel of a window with a decor content
     * parent: the callback creates and prepares the menu the action bar shows.
     */
    private boolean prepareActionBarMenu(KeyEvent event) {
        if (mOptionsMenuPrepared) {
            return true;
        }
        final Callback cb = getCallback();
        // Enforce ordering guarantees around events so that the action bar never
        // dispatches menu-related events before the panel is prepared.
        mDecorContentParent.setMenuPrepared();
        if (mOptionsMenu == null || mOptionsMenuRefreshContent) {
            if (mOptionsMenu == null) {
                mOptionsMenu = actionBarMenu();
            }
            mDecorContentParent.setMenu(mOptionsMenu, mActionMenuPresenterCallback);
            // Creating the panel menu will involve a lot of manipulation;
            // don't dispatch change events to presenters until we're done.
            mOptionsMenu.stopDispatchingItemsChanged();
            if (cb == null || !cb.onCreatePanelMenu(FEATURE_OPTIONS_PANEL, mOptionsMenu)) {
                // Ditch the menu created above; don't show it in the action bar either.
                mOptionsMenu = null;
                mDecorContentParent.setMenu(null, mActionMenuPresenterCallback);
                return false;
            }
            mOptionsMenuRefreshContent = false;
        }
        mOptionsMenu.stopDispatchingItemsChanged();
        // Restore action view state before we prepare. This gives apps
        // an opportunity to override frozen/restored state in onPrepare.
        if (mOptionsMenuFrozenActionViewState != null) {
            mOptionsMenu.restoreActionViewStates(mOptionsMenuFrozenActionViewState);
            mOptionsMenuFrozenActionViewState = null;
        }
        if (!cb.onPreparePanel(FEATURE_OPTIONS_PANEL, null, mOptionsMenu)) {
            // The app didn't want to show the menu for now but it still exists.
            // Clear it out of the action bar.
            mDecorContentParent.setMenu(null, mActionMenuPresenterCallback);
            mOptionsMenu.startDispatchingItemsChanged();
            return false;
        }
        final android.view.KeyCharacterMap kmap = android.view.KeyCharacterMap.load(
                event != null ? event.getDeviceId()
                        : android.view.KeyCharacterMap.VIRTUAL_KEYBOARD);
        mOptionsMenu.setQwertyMode(kmap.getKeyboardType()
                != android.view.KeyCharacterMap.NUMERIC);
        mOptionsMenu.startDispatchingItemsChanged();
        mOptionsMenuPrepared = true;
        return true;
    }

    /**
     * AOSP {@code initializePanelMenu} with an action bar: the menu's context has the
     * {@code actionBarTheme} and {@code actionBarWidgetTheme} overlays; picks go to the
     * callback as {@code FEATURE_OPTIONS_PANEL}.
     */
    private com.android.internal.view.menu.MenuBuilder actionBarMenu() {
        Context context = getContext();
        final TypedValue outValue = new TypedValue();
        final android.content.res.Resources.Theme baseTheme = context.getTheme();
        baseTheme.resolveAttribute(android.R.attr.actionBarTheme, outValue, true);
        android.content.res.Resources.Theme widgetTheme = null;
        if (outValue.resourceId != 0) {
            widgetTheme = context.getResources().newTheme();
            widgetTheme.setTo(baseTheme);
            widgetTheme.applyStyle(outValue.resourceId, true);
            widgetTheme.resolveAttribute(android.R.attr.actionBarWidgetTheme, outValue, true);
        } else {
            baseTheme.resolveAttribute(android.R.attr.actionBarWidgetTheme, outValue, true);
        }
        if (outValue.resourceId != 0) {
            if (widgetTheme == null) {
                widgetTheme = context.getResources().newTheme();
                widgetTheme.setTo(baseTheme);
            }
            widgetTheme.applyStyle(outValue.resourceId, true);
        }
        if (widgetTheme != null) {
            context = new android.view.ContextThemeWrapper(context, 0);
            context.getTheme().setTo(widgetTheme);
        }
        final com.android.internal.view.menu.MenuBuilder menu =
                new com.android.internal.view.menu.MenuBuilder(context);
        menu.setCallback(new com.android.internal.view.menu.MenuBuilder.Callback() {
            @Override
            public boolean onMenuItemSelected(com.android.internal.view.menu.MenuBuilder m,
                    android.view.MenuItem item) {
                final Callback cb = getCallback();
                return cb != null && cb.onMenuItemSelected(FEATURE_OPTIONS_PANEL, item);
            }

            @Override
            public void onMenuModeChange(com.android.internal.view.menu.MenuBuilder m) {
                reopenActionBarMenu(true);
            }
        });
        return menu;
    }

    /** AOSP {@code reopenMenu} with a decor content parent: the overflow shows or hides. */
    private void reopenActionBarMenu(boolean toggleMenuMode) {
        if (!mDecorContentParent.canShowOverflowMenu()) {
            return;
        }
        final Callback cb = getCallback();
        if (!mDecorContentParent.isOverflowMenuShowing() || !toggleMenuMode) {
            if (cb != null) {
                // If we have a menu invalidation pending, do it now.
                if (mInvalidatePanelMenuPosted
                        && (mInvalidatePanelMenuFeatures & (1 << FEATURE_OPTIONS_PANEL)) != 0) {
                    mDecor.removeCallbacks(mInvalidatePanelMenuRunnable);
                    mInvalidatePanelMenuRunnable.run();
                }
                // If we don't have a menu or we're waiting for a full content refresh,
                // forget it. This is a lingering event that no longer matters.
                if (mOptionsMenu != null && !mOptionsMenuRefreshContent
                        && cb.onPreparePanel(FEATURE_OPTIONS_PANEL, null, mOptionsMenu)) {
                    cb.onMenuOpened(FEATURE_ACTION_BAR, mOptionsMenu);
                    mDecorContentParent.showOverflowMenu();
                }
            }
        } else {
            mDecorContentParent.hideOverflowMenu();
            if (mOptionsMenu != null && cb != null) {
                cb.onPanelClosed(FEATURE_ACTION_BAR, mOptionsMenu);
            }
        }
    }

    /** AOSP {@code ActionMenuPresenterCallback}: the action bar's menu presenter's callback. */
    private final com.android.internal.view.menu.MenuPresenter.Callback
            mActionMenuPresenterCallback =
            new com.android.internal.view.menu.MenuPresenter.Callback() {
        @Override
        public boolean onOpenSubMenu(com.android.internal.view.menu.MenuBuilder subMenu) {
            final Callback cb = getCallback();
            if (cb != null) {
                cb.onMenuOpened(FEATURE_ACTION_BAR, subMenu);
                return true;
            }
            return false;
        }

        @Override
        public void onCloseMenu(com.android.internal.view.menu.MenuBuilder menu,
                boolean allMenusAreClosing) {
            checkCloseActionMenu(menu);
        }
    };

    private void checkCloseActionMenu(android.view.Menu menu) {
        if (mClosingActionMenu) {
            return;
        }
        mClosingActionMenu = true;
        mDecorContentParent.dismissPopups();
        final Callback cb = getCallback();
        if (cb != null) {
            cb.onPanelClosed(FEATURE_ACTION_BAR, menu);
        }
        mClosingActionMenu = false;
    }

    @Override
    public void closePanel(int featureId) {
        if (featureId == FEATURE_OPTIONS_PANEL && mDecorContentParent != null
                && mDecorContentParent.canShowOverflowMenu()
                && !android.view.ViewConfiguration.get(getContext()).hasPermanentMenuKey()) {
            mDecorContentParent.hideOverflowMenu();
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
        // AOSP: the popup takes the view's context (its theme), the builder the window's.
        final com.android.internal.view.menu.MenuPopupHelper helper = menu.showPopup(
                originalView.getContext(), originalView, anchored ? x : 0, anchored ? y : 0);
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
        if (mDecorContentParent != null) {
            // AOSP: the decor bar owns the options menu: its overflow opens.
            if (mDecorContentParent.canShowOverflowMenu()) {
                mDecorContentParent.showOverflowMenu();
            }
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
        if (mDecorContentParent != null) {
            android.util.SparseArray<android.os.Parcelable> actionBarStates =
                    p0.getSparseParcelableArray(ACTION_BAR_TAG);
            if (actionBarStates != null) {
                // AOSP: a pending menu invalidation runs first, so the restored states have
                // a menu to apply to.
                if (mInvalidatePanelMenuPosted) {
                    mDecor.removeCallbacks(mInvalidatePanelMenuRunnable);
                    mInvalidatePanelMenuRunnable.run();
                }
                mDecorContentParent.restoreToolbarHierarchyState(actionBarStates);
            }
        }
        int focusedId = p0.getInt(FOCUSED_ID_TAG, View.NO_ID);
        if (focusedId != View.NO_ID) {
            View focus = mContentParent.findViewById(focusedId);
            if (focus != null) {
                focus.requestFocus();
            }
        }
    }

    /**
     * AOSP PhoneWindow: the content views' states, the focused view and the action bar's
     * (no panels).
     */
    @Override
    public android.os.Bundle saveHierarchyState() {
        android.os.Bundle outState = new android.os.Bundle();
        if (mContentParent == null) {
            return outState;
        }
        android.util.SparseArray<android.os.Parcelable> states = new android.util.SparseArray<>();
        mContentParent.saveHierarchyState(states);
        outState.putSparseParcelableArray(VIEWS_TAG, states);
        if (mDecorContentParent != null) {
            android.util.SparseArray<android.os.Parcelable> actionBarStates =
                    new android.util.SparseArray<>();
            mDecorContentParent.saveToolbarHierarchyState(actionBarStates);
            outState.putSparseParcelableArray(ACTION_BAR_TAG, actionBarStates);
        }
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
