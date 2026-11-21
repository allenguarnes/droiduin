package android.view;

/**
 * A context wrapper with its own theme (AOSP semantics): the theme starts as a copy of the
 * base context's theme with this wrapper's theme resource applied on top, and the wrapper
 * hands out its own {@link LayoutInflater} so inflated views get this context. Override
 * configurations are not supported yet.
 */
public class ContextThemeWrapper extends android.content.ContextWrapper {
    private int mThemeResource;
    private android.content.res.Resources.Theme mTheme;
    private LayoutInflater mInflater;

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
        throw new droiduin.NotImplemented("android.view.ContextThemeWrapper#applyOverrideConfiguration(android.content.res.Configuration)");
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
