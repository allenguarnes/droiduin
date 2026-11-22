package android.appwidget;

/**
 * The view a host shows a widget in. Widgets are never bound (see {@link AppWidgetManager}), so
 * it holds its id and provider info and shows the app's {@code RemoteViews} when given some;
 * size and option changes have no provider to reach.
 */
public class AppWidgetHostView extends android.widget.FrameLayout {
    private int mAppWidgetId;
    private AppWidgetProviderInfo mInfo;

    public AppWidgetHostView(android.content.Context context) {
        super(context);
    }

    /** The animations are the window manager's in AOSP; not modeled. */
    public AppWidgetHostView(android.content.Context context, int animationIn, int animationOut) {
        super(context);
    }

    public int getAppWidgetId() {
        return mAppWidgetId;
    }

    public android.appwidget.AppWidgetProviderInfo getAppWidgetInfo() {
        return mInfo;
    }

    /** AOSP: 8 dp a side (the framework's default widget padding) for apps targeting API 14+. */
    public static android.graphics.Rect getDefaultPaddingForWidget(android.content.Context context, android.content.ComponentName component, android.graphics.Rect padding) {
        if (padding == null) {
            padding = new android.graphics.Rect();
        }
        padding.set(0, 0, 0, 0);
        try {
            android.content.pm.ApplicationInfo app = context.getPackageManager()
                    .getApplicationInfo(component.getPackageName(), 0);
            if (app.targetSdkVersion >= android.os.Build.VERSION_CODES.ICE_CREAM_SANDWICH) {
                int p = Math.round(8 * context.getResources().getDisplayMetrics().density);
                padding.set(p, p, p, p);
            }
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            // Another app's widget: no padding, as AOSP when the package is not found.
        }
        return padding;
    }

    protected android.view.View getDefaultView() {
        throw new droiduin.NotImplemented("android.appwidget.AppWidgetHostView#getDefaultView()");
    }

    protected android.view.View getErrorView() {
        throw new droiduin.NotImplemented("android.appwidget.AppWidgetHostView#getErrorView()");
    }

    protected void prepareView(android.view.View view) {
        // AOSP: centered in the host when the view has no layout params of its own.
        if (view.getLayoutParams() == null) {
            view.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT,
                    android.view.Gravity.CENTER));
        }
    }

    public void resetColorResources() {
        throw new droiduin.NotImplemented("android.appwidget.AppWidgetHostView#resetColorResources()");
    }

    public void setAppWidget(int appWidgetId, android.appwidget.AppWidgetProviderInfo info) {
        mAppWidgetId = appWidgetId;
        mInfo = info;
        if (info != null) {
            android.graphics.Rect padding = getDefaultPaddingForWidget(getContext(),
                    info.provider, null);
            setPadding(padding.left, padding.top, padding.right, padding.bottom);
        }
    }

    public void setColorResources(android.util.SparseIntArray p0) {
        throw new droiduin.NotImplemented("android.appwidget.AppWidgetHostView#setColorResources(android.util.SparseIntArray)");
    }

    /** RemoteViews apply on the calling thread here. */
    public void setExecutor(java.util.concurrent.Executor executor) {
    }

    /** Only RemoteViews' light-background layouts would differ; not modeled. */
    public void setOnLightBackground(boolean onLightBackground) {
    }

    /** Null clears the view; otherwise the views are applied in place of the current ones. */
    public void updateAppWidget(android.widget.RemoteViews remoteViews) {
        removeAllViews();
        if (remoteViews != null) {
            android.view.View content = remoteViews.apply(getContext(), this);
            prepareView(content);
            addView(content);
        }
    }

    public void updateAppWidgetOptions(android.os.Bundle options) {
        // No provider to tell.
    }

    @Deprecated public void updateAppWidgetSize(android.os.Bundle newOptions, int minWidth, int minHeight, int maxWidth, int maxHeight) {
        // No provider to tell.
    }

    public void updateAppWidgetSize(android.os.Bundle newOptions, java.util.List<android.util.SizeF> sizes) {
        // No provider to tell.
    }
}
