package android.view;

/**
 * A context wrapper with its own theme (AOSP semantics): the theme starts as a copy of the
 * base context's theme with this wrapper's theme resource applied on top, and the wrapper
 * hands out its own {@link LayoutInflater} so inflated views get this context. An override
 * configuration ({@link #applyOverrideConfiguration}) gives the wrapper the resources of
 * {@link #createConfigurationContext}; without one, resources come from the base context.
 */
public class ContextThemeWrapper extends android.content.ContextWrapper {
    private int mThemeResource;
    private android.content.res.Resources.Theme mTheme;
    private LayoutInflater mInflater;
    private android.content.res.Configuration mOverrideConfiguration;
    /** Resources for {@link #mOverrideConfiguration}; also marks resources as handed out. */
    private android.content.res.Resources mResources;

    public ContextThemeWrapper() {
        super(null);
    }

    public ContextThemeWrapper(android.content.Context base, int themeResId) {
        super(base);
        mThemeResource = themeResId;
    }

    public ContextThemeWrapper(android.content.Context base, android.content.res.Resources.Theme theme) {
        super(base);
        mTheme = theme;
    }

    public void applyOverrideConfiguration(android.content.res.Configuration overrideConfiguration) {
        if (mResources != null) {
            throw new IllegalStateException(
                    "getResources() or getAssets() has already been called");
        }
        if (mOverrideConfiguration != null) {
            throw new IllegalStateException("Override configuration has already been set");
        }
        mOverrideConfiguration = new android.content.res.Configuration(overrideConfiguration);
    }

    @Override
    public android.content.res.AssetManager getAssets() {
        return getResources().getAssets();
    }

    @Override
    public android.content.res.Resources getResources() {
        if (mResources == null) {
            // Without an override the base's resources are not cached, so they follow
            // configuration changes of the base.
            if (mOverrideConfiguration == null) {
                return super.getResources();
            }
            mResources = createConfigurationContext(mOverrideConfiguration).getResources();
        }
        return mResources;
    }

    @Override
    public void setTheme(int resid) {
        if (mThemeResource != resid) {
            mThemeResource = resid;
            initializeTheme();
        }
    }

    public void setTheme(android.content.res.Resources.Theme theme) {
        mTheme = theme;
    }

    @droiduin.Internal
    @Override
    public int getThemeResId() {
        return mThemeResource;
    }

    @Override
    public android.content.res.Resources.Theme getTheme() {
        if (mTheme != null) {
            return mTheme;
        }
        if (mThemeResource == 0) {
            // Android's default for targetSdk >= 24 when the manifest names no theme.
            mThemeResource = android.R.style.Theme_DeviceDefault_Light_DarkActionBar;
        }
        initializeTheme();
        return mTheme;
    }

    @Override
    public Object getSystemService(String name) {
        if (LAYOUT_INFLATER_SERVICE.equals(name)) {
            if (mInflater == null) {
                mInflater = LayoutInflater.from(getBaseContext()).cloneInContext(this);
            }
            return mInflater;
        }
        return getBaseContext().getSystemService(name);
    }

    protected void onApplyThemeResource(android.content.res.Resources.Theme theme, int resid, boolean first) {
        theme.applyStyle(resid, true);
    }

    private void initializeTheme() {
        final boolean first = mTheme == null;
        if (first) {
            mTheme = getResources().newTheme();
            final android.content.res.Resources.Theme theme = getBaseContext().getTheme();
            if (theme != null) {
                mTheme.setTo(theme);
            }
        }
        onApplyThemeResource(mTheme, mThemeResource, first);
    }
}
