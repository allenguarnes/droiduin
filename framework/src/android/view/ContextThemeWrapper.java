package android.view;

/**
 * A context wrapper that lets the wrapped context carry its own theme. Only construction
 * works so far; theming arrives with resources.
 */
public class ContextThemeWrapper extends android.content.ContextWrapper {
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
    public void applyOverrideConfiguration(android.content.res.Configuration p0) {
        throw new droiduin.NotImplemented("android.view.ContextThemeWrapper#applyOverrideConfiguration(android.content.res.Configuration)");
    }
    protected void onApplyThemeResource(android.content.res.Resources.Theme p0, int p1, boolean p2) {
        throw new droiduin.NotImplemented("android.view.ContextThemeWrapper#onApplyThemeResource(android.content.res.Resources.Theme,int,boolean)");
    }
    public void setTheme(android.content.res.Resources.Theme p0) {
        throw new droiduin.NotImplemented("android.view.ContextThemeWrapper#setTheme(android.content.res.Resources.Theme)");
    }
    private int mThemeResource;
    private android.content.res.Resources.Theme mTheme;
}
