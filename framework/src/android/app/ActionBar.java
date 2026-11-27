package android.app;

/**
 * The window's action bar API (AOSP {@code ActionBar}). The framework's implementations are
 * AOSP's: {@code com.android.internal.app.WindowDecorActionBar} for the window decor's bar
 * ({@code screen_toolbar}) and {@code com.android.internal.app.ToolbarActionBar} for
 * {@link Activity#setActionBar}.
 */
public abstract class ActionBar {
    public static final int DISPLAY_HOME_AS_UP = 4;
    public static final int DISPLAY_SHOW_CUSTOM = 16;
    public static final int DISPLAY_SHOW_HOME = 2;
    public static final int DISPLAY_SHOW_TITLE = 8;
    public static final int DISPLAY_USE_LOGO = 1;
    @Deprecated public static final int NAVIGATION_MODE_LIST = 1;
    @Deprecated public static final int NAVIGATION_MODE_STANDARD = 0;
    @Deprecated public static final int NAVIGATION_MODE_TABS = 2;
    public ActionBar() {
    }
    public abstract void addOnMenuVisibilityListener(android.app.ActionBar.OnMenuVisibilityListener p0);
    @Deprecated public abstract void addTab(android.app.ActionBar.Tab p0);
    @Deprecated public abstract void addTab(android.app.ActionBar.Tab p0, boolean p1);
    @Deprecated public abstract void addTab(android.app.ActionBar.Tab p0, int p1);
    @Deprecated public abstract void addTab(android.app.ActionBar.Tab p0, int p1, boolean p2);
    public abstract android.view.View getCustomView();
    public abstract int getDisplayOptions();
    public float getElevation() {
        return 0;
    }
    public abstract int getHeight();
    public int getHideOffset() {
        return 0;
    }
    @Deprecated public abstract int getNavigationItemCount();
    @Deprecated public abstract int getNavigationMode();
    @Deprecated public abstract int getSelectedNavigationIndex();
    @Deprecated public abstract android.app.ActionBar.Tab getSelectedTab();
    public abstract CharSequence getSubtitle();
    @Deprecated public abstract android.app.ActionBar.Tab getTabAt(int p0);
    @Deprecated public abstract int getTabCount();
    public android.content.Context getThemedContext() {
        return null;
    }
    public abstract CharSequence getTitle();
    public abstract void hide();
    public boolean isHideOnContentScrollEnabled() {
        return false;
    }
    public abstract boolean isShowing();
    @Deprecated public abstract android.app.ActionBar.Tab newTab();
    @Deprecated public abstract void removeAllTabs();
    public abstract void removeOnMenuVisibilityListener(android.app.ActionBar.OnMenuVisibilityListener p0);
    @Deprecated public abstract void removeTab(android.app.ActionBar.Tab p0);
    @Deprecated public abstract void removeTabAt(int p0);
    @Deprecated public abstract void selectTab(android.app.ActionBar.Tab p0);
    public abstract void setBackgroundDrawable(android.graphics.drawable.Drawable p0);
    public abstract void setCustomView(android.view.View p0);
    public abstract void setCustomView(android.view.View p0, android.app.ActionBar.LayoutParams p1);
    public abstract void setCustomView(int p0);
    public abstract void setDisplayHomeAsUpEnabled(boolean p0);
    public abstract void setDisplayOptions(int p0);
    public abstract void setDisplayOptions(int p0, int p1);
    public abstract void setDisplayShowCustomEnabled(boolean p0);
    public abstract void setDisplayShowHomeEnabled(boolean p0);
    public abstract void setDisplayShowTitleEnabled(boolean p0);
    public abstract void setDisplayUseLogoEnabled(boolean p0);
    public void setElevation(float p0) {
        if (p0 != 0) {
            throw new UnsupportedOperationException("Setting a non-zero elevation is not supported in this action bar configuration.");
        }
    }
    public void setHideOffset(int p0) {
        if (p0 != 0) {
            throw new UnsupportedOperationException("Setting an explicit action bar hide offset is not supported in this action bar configuration.");
        }
    }
    public void setHideOnContentScrollEnabled(boolean p0) {
        if (p0) {
            throw new UnsupportedOperationException("Hide on content scroll is not supported in this action bar configuration.");
        }
    }
    public void setHomeActionContentDescription(CharSequence p0) {
        // AOSP: no-op in the base class.
    }
    public void setHomeActionContentDescription(int p0) {
        // AOSP: no-op in the base class.
    }
    public void setHomeAsUpIndicator(android.graphics.drawable.Drawable p0) {
        // AOSP: no-op in the base class.
    }
    public void setHomeAsUpIndicator(int p0) {
        // AOSP: no-op in the base class.
    }
    public void setHomeButtonEnabled(boolean p0) {
        // AOSP: no-op in the base class.
    }
    public abstract void setIcon(int p0);
    public abstract void setIcon(android.graphics.drawable.Drawable p0);
    @Deprecated public abstract void setListNavigationCallbacks(android.widget.SpinnerAdapter p0, android.app.ActionBar.OnNavigationListener p1);
    public abstract void setLogo(int p0);
    public abstract void setLogo(android.graphics.drawable.Drawable p0);
    @Deprecated public abstract void setNavigationMode(int p0);
    @Deprecated public abstract void setSelectedNavigationItem(int p0);
    public void setSplitBackgroundDrawable(android.graphics.drawable.Drawable p0) {
        // AOSP: no-op in the base class.
    }
    public void setStackedBackgroundDrawable(android.graphics.drawable.Drawable p0) {
        // AOSP: no-op in the base class.
    }
    public abstract void setSubtitle(CharSequence p0);
    public abstract void setSubtitle(int p0);
    public abstract void setTitle(CharSequence p0);
    public abstract void setTitle(int p0);
    public abstract void show();

    // ---- AOSP @hide hooks the Activity and window call ----

    /** @hide */
    @droiduin.Internal
    public boolean isTitleTruncated() {
        return false;
    }

    /** @hide */
    @droiduin.Internal
    public void setDefaultDisplayHomeAsUpEnabled(boolean enabled) {
    }

    /** @hide */
    @droiduin.Internal
    public void setShowHideAnimationEnabled(boolean enabled) {
    }

    /** @hide */
    @droiduin.Internal
    public void onConfigurationChanged(android.content.res.Configuration config) {
    }

    /** @hide */
    @droiduin.Internal
    public void dispatchMenuVisibilityChanged(boolean visible) {
    }

    /** @hide */
    @droiduin.Internal
    public android.view.ActionMode startActionMode(android.view.ActionMode.Callback callback) {
        return null;
    }

    /** @hide */
    @droiduin.Internal
    public boolean openOptionsMenu() {
        return false;
    }

    /** @hide */
    @droiduin.Internal
    public boolean closeOptionsMenu() {
        return false;
    }

    /** @hide */
    @droiduin.Internal
    public boolean invalidateOptionsMenu() {
        return false;
    }

    /** @hide */
    @droiduin.Internal
    public boolean onMenuKeyEvent(android.view.KeyEvent event) {
        return false;
    }

    /** @hide */
    @droiduin.Internal
    public boolean onKeyShortcut(int keyCode, android.view.KeyEvent event) {
        return false;
    }

    /** @hide */
    @droiduin.Internal
    public boolean collapseActionView() {
        return false;
    }

    /** @hide */
    @droiduin.Internal
    public void setWindowTitle(CharSequence title) {
    }

    /** @hide */
    @droiduin.Internal
    public void onDestroy() {
    }

    /** AOSP: a custom view's layout params; {@code gravity} defaults to start|center_vertical. */
    public static class LayoutParams extends android.view.ViewGroup.MarginLayoutParams {
        public int gravity = android.view.Gravity.NO_GRAVITY;

        public LayoutParams(android.content.Context c, android.util.AttributeSet attrs) {
            super(c, attrs);
            android.content.res.TypedArray a = c.obtainStyledAttributes(attrs,
                    new int[] {android.R.attr.layout_gravity});
            gravity = a.getInt(0, android.view.Gravity.NO_GRAVITY);
            a.recycle();
        }

        public LayoutParams(int width, int height) {
            super(width, height);
            this.gravity = android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START;
        }

        public LayoutParams(int width, int height, int gravity) {
            super(width, height);
            this.gravity = gravity;
        }

        public LayoutParams(int gravity) {
            this(WRAP_CONTENT, MATCH_PARENT, gravity);
        }

        public LayoutParams(LayoutParams source) {
            super(source);
            this.gravity = source.gravity;
        }

        public LayoutParams(android.view.ViewGroup.LayoutParams source) {
            super(source);
        }
    }

    public static interface OnMenuVisibilityListener {
        public void onMenuVisibilityChanged(boolean p0);
    }
    @Deprecated public static interface OnNavigationListener {
        @Deprecated public boolean onNavigationItemSelected(int p0, long p1);
    }
    @Deprecated public abstract static class Tab {
        @Deprecated public static final int INVALID_POSITION = -1;
        @Deprecated public Tab() {
        }
        @Deprecated public abstract CharSequence getContentDescription();
        @Deprecated public abstract android.view.View getCustomView();
        @Deprecated public abstract android.graphics.drawable.Drawable getIcon();
        @Deprecated public abstract int getPosition();
        @Deprecated public abstract Object getTag();
        @Deprecated public abstract CharSequence getText();
        @Deprecated public abstract void select();
        @Deprecated public abstract android.app.ActionBar.Tab setContentDescription(int p0);
        @Deprecated public abstract android.app.ActionBar.Tab setContentDescription(CharSequence p0);
        @Deprecated public abstract android.app.ActionBar.Tab setCustomView(android.view.View p0);
        @Deprecated public abstract android.app.ActionBar.Tab setCustomView(int p0);
        @Deprecated public abstract android.app.ActionBar.Tab setIcon(android.graphics.drawable.Drawable p0);
        @Deprecated public abstract android.app.ActionBar.Tab setIcon(int p0);
        @Deprecated public abstract android.app.ActionBar.Tab setTabListener(android.app.ActionBar.TabListener p0);
        @Deprecated public abstract android.app.ActionBar.Tab setTag(Object p0);
        @Deprecated public abstract android.app.ActionBar.Tab setText(CharSequence p0);
        @Deprecated public abstract android.app.ActionBar.Tab setText(int p0);
    }
    @Deprecated public static interface TabListener {
        @Deprecated public void onTabReselected(android.app.ActionBar.Tab p0, android.app.FragmentTransaction p1);
        @Deprecated public void onTabSelected(android.app.ActionBar.Tab p0, android.app.FragmentTransaction p1);
        @Deprecated public void onTabUnselected(android.app.ActionBar.Tab p0, android.app.FragmentTransaction p1);
    }
}
