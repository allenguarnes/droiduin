package droiduin.view;

import android.app.ActionBar;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.Window;
import android.widget.SpinnerAdapter;
import android.widget.Toolbar;
import com.android.internal.view.menu.MenuBuilder;
import java.util.ArrayList;

/**
 * The framework {@link ActionBar} over a {@link Toolbar} (AOSP {@code ToolbarActionBar} with
 * its {@code ToolbarWidgetWrapper}): for the window decor's bar (styled from the theme's
 * {@code actionBarStyle}) and for {@code Activity.setActionBar}. Display options decide what
 * the toolbar shows: the up indicator as its navigation icon (a click reaches the window
 * callback as {@code android.R.id.home}), the icon or logo, the title and subtitle, the custom
 * view. The options menu is the toolbar's, rebuilt from the window callback on
 * {@link #invalidateOptionsMenu} (posted, as AOSP). List navigation is stored only; tabs are
 * not supported (as AOSP's toolbar action bar).
 */
public final class ToolbarActionBar extends ActionBar {
    private static final String[] ATTRS = {
        "title", "subtitle", "logo", "icon", "homeAsUpIndicator", "displayOptions",
        "titleTextStyle", "subtitleTextStyle", "customNavigationLayout", "navigationMode",
        "contentInsetStart", "contentInsetEnd", "popupTheme",
    };

    private final Toolbar mToolbar;
    private final Window.Callback mWindowCallback;
    private int mDisplayOptions;
    private CharSequence mTitle;
    private CharSequence mSubtitle;
    private Drawable mIcon;
    private Drawable mLogo;
    private Drawable mUpIndicator;
    private final Drawable mDefaultNavigationIcon;
    private View mCustomView;
    private int mNavigationMode = NAVIGATION_MODE_STANDARD;
    private SpinnerAdapter mNavigationAdapter;
    private OnNavigationListener mNavigationListener;
    private int mSelectedNavigationItem;
    private final ArrayList<OnMenuVisibilityListener> mMenuVisibilityListeners =
            new ArrayList<>();
    private MenuItem mHomeItem;

    /** The main thread's queue: a rebuild posted while the Activity starts precedes its first frame. */
    private final android.os.Handler mHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable mMenuInvalidator = new Runnable() {
        @Override
        public void run() {
            populateOptionsMenu();
        }
    };

    /**
     * @param decor whether this is the window decor's bar: then the toolbar's context theme
     *     supplies the {@code actionBarStyle} attributes, else the toolbar's own state decides
     *     (a navigation icon means home-as-up).
     */
    public ToolbarActionBar(Toolbar toolbar, CharSequence title, Window.Callback callback,
            boolean decor) {
        mToolbar = toolbar;
        mWindowCallback = callback;
        mTitle = toolbar.getTitle() != null ? toolbar.getTitle() : title;
        mSubtitle = toolbar.getSubtitle();
        mDefaultNavigationIcon = toolbar.getNavigationIcon();
        int options = DISPLAY_SHOW_TITLE | DISPLAY_SHOW_HOME;
        if (mDefaultNavigationIcon != null) {
            options |= DISPLAY_HOME_AS_UP;
        }
        final Context context = toolbar.getContext();
        if (decor) {
            final PrivateRes.Styleable s = PrivateRes.styleable(context.getResources(), ATTRS);
            final TypedArray a = context.obtainStyledAttributes(null, s.ids,
                    android.R.attr.actionBarStyle, 0);
            try {
                if (a.hasValue(s.index("title"))) {
                    mTitle = a.getText(s.index("title"));
                }
                mSubtitle = a.getText(s.index("subtitle"));
                mLogo = a.getDrawable(s.index("logo"));
                mIcon = a.getDrawable(s.index("icon"));
                mUpIndicator = a.getDrawable(s.index("homeAsUpIndicator"));
                options = a.getInt(s.index("displayOptions"), options);
                final int titleStyle = a.getResourceId(s.index("titleTextStyle"), 0);
                if (titleStyle != 0) {
                    toolbar.setTitleTextAppearance(context, titleStyle);
                }
                final int subtitleStyle = a.getResourceId(s.index("subtitleTextStyle"), 0);
                if (subtitleStyle != 0) {
                    toolbar.setSubtitleTextAppearance(context, subtitleStyle);
                }
                final int customLayout = a.getResourceId(s.index("customNavigationLayout"), 0);
                if (customLayout != 0) {
                    mCustomView = LayoutInflater.from(context).inflate(customLayout, toolbar,
                            false);
                }
                mNavigationMode = a.getInt(s.index("navigationMode"), NAVIGATION_MODE_STANDARD);
                // AOSP ToolbarWidgetWrapper: the bar style's insets and popup theme win over
                // the toolbar's own.
                final int insetStart = a.getDimensionPixelOffset(s.index("contentInsetStart"),
                        -1);
                final int insetEnd = a.getDimensionPixelOffset(s.index("contentInsetEnd"), -1);
                if (insetStart >= 0 || insetEnd >= 0) {
                    toolbar.setContentInsetsRelative(Math.max(insetStart, 0),
                            Math.max(insetEnd, 0));
                }
                final int popupTheme = a.getResourceId(s.index("popupTheme"), 0);
                if (popupTheme != 0) {
                    toolbar.setPopupTheme(popupTheme);
                }
            } finally {
                a.recycle();
            }
        }
        if (mUpIndicator == null) {
            final TypedArray a = context.obtainStyledAttributes(
                    new int[] {android.R.attr.homeAsUpIndicator});
            mUpIndicator = a.getDrawable(0);
            a.recycle();
        }
        mDisplayOptions = ~options;
        setDisplayOptions(options);
        toolbar.setNavigationOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mWindowCallback != null) {
                    mWindowCallback.onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, homeItem());
                }
            }
        });
        toolbar.setOnMenuItemClickListener(new Toolbar.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(MenuItem item) {
                return mWindowCallback != null
                        && mWindowCallback.onMenuItemSelected(Window.FEATURE_OPTIONS_PANEL, item);
            }
        });
        invalidateOptionsMenu();
    }

    /** The item a click on the up button reports (AOSP's {@code mNavItem}). */
    private MenuItem homeItem() {
        if (mHomeItem == null) {
            mHomeItem = new MenuBuilder(mToolbar.getContext())
                    .add(0, android.R.id.home, 0, mTitle);
        }
        return mHomeItem;
    }

    /** The toolbar this bar drives. */
    public Toolbar getToolbar() {
        return mToolbar;
    }

    // ---- display options ----

    @Override
    public int getDisplayOptions() {
        return mDisplayOptions;
    }

    @Override
    public void setDisplayOptions(int options) {
        final int changed = mDisplayOptions ^ options;
        mDisplayOptions = options;
        if ((changed & DISPLAY_HOME_AS_UP) != 0) {
            updateNavigationIcon();
        }
        if ((changed & (DISPLAY_USE_LOGO | DISPLAY_SHOW_HOME)) != 0) {
            updateLogo();
        }
        if ((changed & DISPLAY_SHOW_TITLE) != 0) {
            final boolean show = (options & DISPLAY_SHOW_TITLE) != 0;
            mToolbar.setTitle(show ? mTitle : null);
            mToolbar.setSubtitle(show ? mSubtitle : null);
        }
        if ((changed & DISPLAY_SHOW_CUSTOM) != 0 && mCustomView != null) {
            if ((options & DISPLAY_SHOW_CUSTOM) != 0) {
                addCustomView();
            } else {
                mToolbar.removeView(mCustomView);
            }
        }
    }

    @Override
    public void setDisplayOptions(int options, int mask) {
        setDisplayOptions((options & mask) | (mDisplayOptions & ~mask));
    }

    @Override
    public void setDisplayUseLogoEnabled(boolean useLogo) {
        setDisplayOptions(useLogo ? DISPLAY_USE_LOGO : 0, DISPLAY_USE_LOGO);
    }

    @Override
    public void setDisplayShowHomeEnabled(boolean showHome) {
        setDisplayOptions(showHome ? DISPLAY_SHOW_HOME : 0, DISPLAY_SHOW_HOME);
    }

    @Override
    public void setDisplayHomeAsUpEnabled(boolean showHomeAsUp) {
        setDisplayOptions(showHomeAsUp ? DISPLAY_HOME_AS_UP : 0, DISPLAY_HOME_AS_UP);
    }

    @Override
    public void setDisplayShowTitleEnabled(boolean showTitle) {
        setDisplayOptions(showTitle ? DISPLAY_SHOW_TITLE : 0, DISPLAY_SHOW_TITLE);
    }

    @Override
    public void setDisplayShowCustomEnabled(boolean showCustom) {
        setDisplayOptions(showCustom ? DISPLAY_SHOW_CUSTOM : 0, DISPLAY_SHOW_CUSTOM);
    }

    private void updateNavigationIcon() {
        if ((mDisplayOptions & DISPLAY_HOME_AS_UP) != 0) {
            mToolbar.setNavigationIcon(mUpIndicator != null ? mUpIndicator
                    : mDefaultNavigationIcon);
        } else {
            mToolbar.setNavigationIcon(null);
        }
    }

    private void updateLogo() {
        Drawable logo = null;
        if ((mDisplayOptions & DISPLAY_SHOW_HOME) != 0) {
            logo = (mDisplayOptions & DISPLAY_USE_LOGO) != 0 && mLogo != null ? mLogo : mIcon;
        }
        mToolbar.setLogo(logo);
    }

    // ---- title, icon, custom view ----

    @Override
    public void setTitle(CharSequence title) {
        mTitle = title;
        if ((mDisplayOptions & DISPLAY_SHOW_TITLE) != 0) {
            mToolbar.setTitle(title);
        }
    }

    @Override
    public void setTitle(int resId) {
        setTitle(resId != 0 ? mToolbar.getContext().getText(resId) : null);
    }

    @Override
    public void setWindowTitle(CharSequence title) {
        setTitle(title);
    }

    @Override
    public CharSequence getTitle() {
        return mTitle;
    }

    @Override
    public void setSubtitle(CharSequence subtitle) {
        mSubtitle = subtitle;
        if ((mDisplayOptions & DISPLAY_SHOW_TITLE) != 0) {
            mToolbar.setSubtitle(subtitle);
        }
    }

    @Override
    public void setSubtitle(int resId) {
        setSubtitle(resId != 0 ? mToolbar.getContext().getText(resId) : null);
    }

    @Override
    public CharSequence getSubtitle() {
        return mSubtitle;
    }

    @Override
    public void setIcon(int resId) {
        setIcon(resId != 0 ? mToolbar.getContext().getDrawable(resId) : null);
    }

    @Override
    public void setIcon(Drawable icon) {
        mIcon = icon;
        updateLogo();
    }

    @Override
    public void setLogo(int resId) {
        setLogo(resId != 0 ? mToolbar.getContext().getDrawable(resId) : null);
    }

    @Override
    public void setLogo(Drawable logo) {
        mLogo = logo;
        updateLogo();
    }

    @Override
    public void setHomeAsUpIndicator(Drawable indicator) {
        mUpIndicator = indicator;
        updateNavigationIcon();
    }

    @Override
    public void setHomeAsUpIndicator(int resId) {
        setHomeAsUpIndicator(resId != 0 ? mToolbar.getContext().getDrawable(resId) : null);
    }

    @Override
    public void setHomeActionContentDescription(CharSequence description) {
        mToolbar.setNavigationContentDescription(description);
    }

    @Override
    public void setHomeActionContentDescription(int resId) {
        mToolbar.setNavigationContentDescription(resId);
    }

    @Override
    public void setHomeButtonEnabled(boolean enabled) {
    }

    @Override
    public void setCustomView(View view) {
        setCustomView(view, new LayoutParams(LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT));
    }

    @Override
    public void setCustomView(View view, LayoutParams layoutParams) {
        if (view != null) {
            view.setLayoutParams(layoutParams);
        }
        if (mCustomView != null) {
            mToolbar.removeView(mCustomView);
        }
        mCustomView = view;
        if (view != null && (mDisplayOptions & DISPLAY_SHOW_CUSTOM) != 0) {
            addCustomView();
        }
    }

    @Override
    public void setCustomView(int resId) {
        setCustomView(LayoutInflater.from(getThemedContext()).inflate(resId, mToolbar, false));
    }

    private void addCustomView() {
        if (mCustomView.getParent() == null) {
            mToolbar.addView(mCustomView);
        }
    }

    @Override
    public View getCustomView() {
        return mCustomView;
    }

    // ---- appearance ----

    @Override
    public void setBackgroundDrawable(Drawable d) {
        mToolbar.setBackground(d);
    }

    @Override
    public void setElevation(float elevation) {
        mToolbar.setElevation(elevation);
    }

    @Override
    public float getElevation() {
        return mToolbar.getElevation();
    }

    @Override
    public Context getThemedContext() {
        return mToolbar.getContext();
    }

    @Override
    public int getHeight() {
        return mToolbar.getHeight();
    }

    @Override
    public void show() {
        mToolbar.setVisibility(View.VISIBLE);
    }

    @Override
    public void hide() {
        mToolbar.setVisibility(View.GONE);
    }

    @Override
    public boolean isShowing() {
        return mToolbar.getVisibility() == View.VISIBLE;
    }

    // ---- menu ----

    @Override
    public boolean openOptionsMenu() {
        return mToolbar.showOverflowMenu();
    }

    @Override
    public boolean closeOptionsMenu() {
        return mToolbar.hideOverflowMenu();
    }

    @Override
    public boolean invalidateOptionsMenu() {
        mHandler.removeCallbacks(mMenuInvalidator);
        mHandler.post(mMenuInvalidator);
        return true;
    }

    @Override
    public boolean collapseActionView() {
        return false;
    }

    /** AOSP: the callback creates and prepares the toolbar's menu; refused means empty. */
    private void populateOptionsMenu() {
        final Menu menu = mToolbar.getMenu();
        final MenuBuilder builder = menu instanceof MenuBuilder b ? b : null;
        if (builder != null) {
            builder.stopDispatchingItemsChanged();
        }
        try {
            menu.clear();
            if (mWindowCallback == null
                    || !mWindowCallback.onCreatePanelMenu(Window.FEATURE_OPTIONS_PANEL, menu)
                    || !mWindowCallback.onPreparePanel(Window.FEATURE_OPTIONS_PANEL, null, menu)) {
                menu.clear();
            }
        } finally {
            if (builder != null) {
                builder.startDispatchingItemsChanged();
            }
        }
    }

    @Override
    public void addOnMenuVisibilityListener(OnMenuVisibilityListener listener) {
        mMenuVisibilityListeners.add(listener);
    }

    @Override
    public void removeOnMenuVisibilityListener(OnMenuVisibilityListener listener) {
        mMenuVisibilityListeners.remove(listener);
    }

    // ---- navigation modes: list stored, tabs unsupported (AOSP ToolbarActionBar) ----

    @Override
    public void setNavigationMode(int mode) {
        if (mode == NAVIGATION_MODE_TABS) {
            throw new IllegalArgumentException("Tabs not supported in this configuration");
        }
        mNavigationMode = mode;
    }

    @Override
    public int getNavigationMode() {
        return mNavigationMode;
    }

    @Override
    public void setListNavigationCallbacks(SpinnerAdapter adapter, OnNavigationListener callback) {
        mNavigationAdapter = adapter;
        mNavigationListener = callback;
    }

    @Override
    public void setSelectedNavigationItem(int position) {
        if (mNavigationMode != NAVIGATION_MODE_LIST) {
            throw new IllegalStateException(
                    "setSelectedNavigationIndex not valid for current navigation mode");
        }
        mSelectedNavigationItem = position;
    }

    @Override
    public int getSelectedNavigationIndex() {
        return mNavigationMode == NAVIGATION_MODE_LIST ? mSelectedNavigationItem : -1;
    }

    @Override
    public int getNavigationItemCount() {
        return mNavigationMode == NAVIGATION_MODE_LIST && mNavigationAdapter != null
                ? mNavigationAdapter.getCount() : 0;
    }

    @Override
    public Tab newTab() {
        throw new UnsupportedOperationException("Tabs are not supported in toolbar action bars");
    }

    @Override
    public void addTab(Tab tab) {
        throw new UnsupportedOperationException("Tabs are not supported in toolbar action bars");
    }

    @Override
    public void addTab(Tab tab, boolean setSelected) {
        throw new UnsupportedOperationException("Tabs are not supported in toolbar action bars");
    }

    @Override
    public void addTab(Tab tab, int position) {
        throw new UnsupportedOperationException("Tabs are not supported in toolbar action bars");
    }

    @Override
    public void addTab(Tab tab, int position, boolean setSelected) {
        throw new UnsupportedOperationException("Tabs are not supported in toolbar action bars");
    }

    @Override
    public void removeTab(Tab tab) {
        throw new UnsupportedOperationException("Tabs are not supported in toolbar action bars");
    }

    @Override
    public void removeTabAt(int position) {
        throw new UnsupportedOperationException("Tabs are not supported in toolbar action bars");
    }

    @Override
    public void removeAllTabs() {
        throw new UnsupportedOperationException("Tabs are not supported in toolbar action bars");
    }

    @Override
    public void selectTab(Tab tab) {
        throw new UnsupportedOperationException("Tabs are not supported in toolbar action bars");
    }

    @Override
    public Tab getSelectedTab() {
        throw new UnsupportedOperationException("Tabs are not supported in toolbar action bars");
    }

    @Override
    public Tab getTabAt(int index) {
        throw new UnsupportedOperationException("Tabs are not supported in toolbar action bars");
    }

    @Override
    public int getTabCount() {
        return 0;
    }
}
