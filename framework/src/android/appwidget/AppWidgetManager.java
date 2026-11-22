package android.appwidget;

/**
 * Inert widget service: no widget is ever bound (binding is never allowed), so no widget ids
 * exist, updates go nowhere and pinning is unsupported. The installed providers are the app's
 * own {@code <receiver>}s with {@code android.appwidget.provider} meta-data: other apps'
 * widgets are not visible. Generated previews ({@link #setWidgetPreview}) are kept in memory
 * for this process, one per provider and category, and reported in the providers'
 * {@code generatedPreviewCategories}.
 */
public class AppWidgetManager {
    private static final AppWidgetManager INSTANCE = new AppWidgetManager();
    /** Generated previews by provider, then by category bit; guarded by itself. */
    private static final java.util.HashMap<android.content.ComponentName,
            android.util.SparseArray<android.widget.RemoteViews>> PREVIEWS =
            new java.util.HashMap<>();
    public static final String ACTION_APPWIDGET_BIND = "android.appwidget.action.APPWIDGET_BIND";
    public static final String ACTION_APPWIDGET_CONFIGURE = "android.appwidget.action.APPWIDGET_CONFIGURE";
    public static final String ACTION_APPWIDGET_DELETED = "android.appwidget.action.APPWIDGET_DELETED";
    public static final String ACTION_APPWIDGET_DISABLED = "android.appwidget.action.APPWIDGET_DISABLED";
    public static final String ACTION_APPWIDGET_ENABLED = "android.appwidget.action.APPWIDGET_ENABLED";
    public static final String ACTION_APPWIDGET_HOST_RESTORED = "android.appwidget.action.APPWIDGET_HOST_RESTORED";
    public static final String ACTION_APPWIDGET_OPTIONS_CHANGED = "android.appwidget.action.APPWIDGET_UPDATE_OPTIONS";
    public static final String ACTION_APPWIDGET_PICK = "android.appwidget.action.APPWIDGET_PICK";
    public static final String ACTION_APPWIDGET_RESTORED = "android.appwidget.action.APPWIDGET_RESTORED";
    public static final String ACTION_APPWIDGET_UPDATE = "android.appwidget.action.APPWIDGET_UPDATE";
    public static final String EVENT_CATEGORY_APPWIDGET = "android.appwidget";
    public static final String EVENT_TYPE_WIDGET_INTERACTION = "widget_interaction";
    public static final String EXTRA_APPWIDGET_ID = "appWidgetId";
    public static final String EXTRA_APPWIDGET_IDS = "appWidgetIds";
    public static final String EXTRA_APPWIDGET_OLD_IDS = "appWidgetOldIds";
    public static final String EXTRA_APPWIDGET_OPTIONS = "appWidgetOptions";
    public static final String EXTRA_APPWIDGET_PREVIEW = "appWidgetPreview";
    public static final String EXTRA_APPWIDGET_PROVIDER = "appWidgetProvider";
    public static final String EXTRA_APPWIDGET_PROVIDER_PROFILE = "appWidgetProviderProfile";
    public static final String EXTRA_CUSTOM_EXTRAS = "customExtras";
    public static final String EXTRA_CUSTOM_INFO = "customInfo";
    public static final String EXTRA_EVENT_CLICKED_VIEWS = "android.appwidget.extra.EVENT_CLICKED_VIEWS";
    public static final String EXTRA_EVENT_DURATION_MS = "android.appwidget.extra.EVENT_DURATION_MS";
    public static final String EXTRA_EVENT_POSITION_RECT = "android.appwidget.extra.EVENT_POSITION_RECT";
    public static final String EXTRA_EVENT_SCROLLED_VIEWS = "android.appwidget.extra.EVENT_SCROLLED_VIEWS";
    public static final String EXTRA_HOST_ID = "hostId";
    public static final int INVALID_APPWIDGET_ID = 0;
    public static final String META_DATA_APPWIDGET_PROVIDER = "android.appwidget.provider";
    public static final String OPTION_APPWIDGET_HOST_CATEGORY = "appWidgetCategory";
    public static final String OPTION_APPWIDGET_MAX_HEIGHT = "appWidgetMaxHeight";
    public static final String OPTION_APPWIDGET_MAX_WIDTH = "appWidgetMaxWidth";
    public static final String OPTION_APPWIDGET_MIN_HEIGHT = "appWidgetMinHeight";
    public static final String OPTION_APPWIDGET_MIN_WIDTH = "appWidgetMinWidth";
    public static final String OPTION_APPWIDGET_RESTORE_COMPLETED = "appWidgetRestoreCompleted";
    public static final String OPTION_APPWIDGET_SIZES = "appWidgetSizes";
    AppWidgetManager() {
    }
    public boolean bindAppWidgetIdIfAllowed(int p0, android.content.ComponentName p1) {
        return false;
    }
    public boolean bindAppWidgetIdIfAllowed(int p0, android.content.ComponentName p1, android.os.Bundle p2) {
        return false;
    }
    public boolean bindAppWidgetIdIfAllowed(int p0, android.os.UserHandle p1, android.content.ComponentName p2, android.os.Bundle p3) {
        return false;
    }
    public int[] getAppWidgetIds(android.content.ComponentName p0) {
        return new int[0];
    }
    public android.appwidget.AppWidgetProviderInfo getAppWidgetInfo(int p0) {
        return null;
    }
    public android.os.Bundle getAppWidgetOptions(int p0) {
        return new android.os.Bundle();
    }
    public java.util.List<android.appwidget.AppWidgetProviderInfo> getInstalledProviders() {
        return ownProviders();
    }
    public java.util.List<android.appwidget.AppWidgetProviderInfo> getInstalledProvidersForPackage(String p0, android.os.UserHandle p1) {
        android.content.Context app = droiduin.app.Services.application();
        return p0 == null || p0.equals(app.getPackageName()) ? ownProviders()
                : new java.util.ArrayList<>();
    }
    public java.util.List<android.appwidget.AppWidgetProviderInfo> getInstalledProvidersForProfile(android.os.UserHandle p0) {
        return ownProviders();
    }

    private static final int[] PROVIDER_ATTRS = {
        android.R.attr.minWidth,
        android.R.attr.minHeight,
        android.R.attr.minResizeWidth,
        android.R.attr.minResizeHeight,
        android.R.attr.maxResizeWidth,
        android.R.attr.maxResizeHeight,
        android.R.attr.updatePeriodMillis,
        android.R.attr.initialLayout,
        android.R.attr.previewImage,
        android.R.attr.previewLayout,
        android.R.attr.configure,
        android.R.attr.resizeMode,
        android.R.attr.widgetCategory,
        android.R.attr.targetCellWidth,
        android.R.attr.targetCellHeight,
        android.R.attr.description,
    };

    /** AOSP AppWidgetServiceImpl.parseProviderInfoXml, for the app's own receivers. */
    @SuppressWarnings("deprecation")
    private static java.util.List<AppWidgetProviderInfo> ownProviders() {
        android.content.Context app = droiduin.app.Services.application();
        android.content.pm.PackageManager pm = app.getPackageManager();
        android.content.Intent update = new android.content.Intent(ACTION_APPWIDGET_UPDATE)
                .setPackage(app.getPackageName());
        java.util.ArrayList<AppWidgetProviderInfo> out = new java.util.ArrayList<>();
        for (android.content.pm.ResolveInfo ri : pm.queryBroadcastReceivers(update,
                android.content.pm.PackageManager.GET_META_DATA)) {
            android.content.pm.ActivityInfo a = ri.activityInfo;
            try (android.content.res.XmlResourceParser p =
                    a.loadXmlMetaData(pm, META_DATA_APPWIDGET_PROVIDER)) {
                if (p == null) {
                    continue;
                }
                int type;
                while ((type = p.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT
                        && type != org.xmlpull.v1.XmlPullParser.START_TAG) {
                    // skip to the root element
                }
                if (!"appwidget-provider".equals(p.getName())) {
                    continue;
                }
                android.content.res.TypedArray t = app.getResources().obtainAttributes(p,
                        PROVIDER_ATTRS);
                AppWidgetProviderInfo info = new AppWidgetProviderInfo();
                info.provider = new android.content.ComponentName(a.packageName, a.name);
                info.providerInfo = a;
                info.minWidth = t.getDimensionPixelSize(0, 0);
                info.minHeight = t.getDimensionPixelSize(1, 0);
                info.minResizeWidth = t.getDimensionPixelSize(2, info.minWidth);
                info.minResizeHeight = t.getDimensionPixelSize(3, info.minHeight);
                info.maxResizeWidth = t.getDimensionPixelSize(4, 0);
                info.maxResizeHeight = t.getDimensionPixelSize(5, 0);
                info.updatePeriodMillis = t.getInt(6, 0);
                info.initialLayout = t.getResourceId(7, 0);
                info.previewImage = t.getResourceId(8, 0);
                info.previewLayout = t.getResourceId(9, 0);
                String configure = t.getString(10);
                if (configure != null) {
                    info.configure = new android.content.ComponentName(a.packageName,
                            configure.startsWith(".") ? a.packageName + configure : configure);
                }
                info.resizeMode = t.getInt(11, AppWidgetProviderInfo.RESIZE_NONE);
                info.widgetCategory = t.getInt(12,
                        AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN);
                info.targetCellWidth = t.getInt(13, 0);
                info.targetCellHeight = t.getInt(14, 0);
                info.descriptionRes = t.getResourceId(15, 0);
                t.recycle();
                info.icon = a.getIconResource();
                CharSequence label = a.loadLabel(pm);
                info.label = label != null ? label.toString().trim() : null;
                info.generatedPreviewCategories = previewCategories(info.provider);
                out.add(info);
            } catch (org.xmlpull.v1.XmlPullParserException | java.io.IOException e) {
                android.util.Log.w("AppWidgetManager", "bad widget provider " + a.name, e);
            }
        }
        return out;
    }
    public static android.appwidget.AppWidgetManager getInstance(android.content.Context p0) {
        return INSTANCE;
    }
    /** The preview stored for one of {@code widgetCategory}'s bits (lowest first), or null. */
    public android.widget.RemoteViews getWidgetPreview(android.content.ComponentName provider,
            android.os.UserHandle profile, int widgetCategory) {
        synchronized (PREVIEWS) {
            android.util.SparseArray<android.widget.RemoteViews> byCategory =
                    PREVIEWS.get(provider);
            if (byCategory == null) {
                return null;
            }
            for (int bits = widgetCategory; bits != 0; bits &= bits - 1) {
                android.widget.RemoteViews preview = byCategory.get(Integer.lowestOneBit(bits));
                if (preview != null) {
                    return preview;
                }
            }
            return null;
        }
    }

    /** The category bits with a stored preview for {@code provider}. */
    private static int previewCategories(android.content.ComponentName provider) {
        synchronized (PREVIEWS) {
            android.util.SparseArray<android.widget.RemoteViews> byCategory =
                    PREVIEWS.get(provider);
            int mask = 0;
            for (int i = 0; byCategory != null && i < byCategory.size(); i++) {
                mask |= byCategory.keyAt(i);
            }
            return mask;
        }
    }
    public boolean isRequestPinAppWidgetSupported() {
        return false;
    }
    @Deprecated public void notifyAppWidgetViewDataChanged(int[] p0, int p1) {

    }
    @Deprecated public void notifyAppWidgetViewDataChanged(int p0, int p1) {

    }
    public void partiallyUpdateAppWidget(int[] p0, android.widget.RemoteViews p1) {

    }
    public void partiallyUpdateAppWidget(int p0, android.widget.RemoteViews p1) {

    }
    public void removeWidgetPreview(android.content.ComponentName provider, int widgetCategories) {
        synchronized (PREVIEWS) {
            android.util.SparseArray<android.widget.RemoteViews> byCategory =
                    PREVIEWS.get(provider);
            if (byCategory == null) {
                return;
            }
            for (int bits = widgetCategories; bits != 0; bits &= bits - 1) {
                byCategory.remove(Integer.lowestOneBit(bits));
            }
            if (byCategory.size() == 0) {
                PREVIEWS.remove(provider);
            }
        }
    }
    public boolean requestPinAppWidget(android.content.ComponentName p0, android.os.Bundle p1, android.app.PendingIntent p2) {
        return false;
    }
    /** Stores {@code preview} for each of {@code widgetCategories}' bits; never rate-limited. */
    public boolean setWidgetPreview(android.content.ComponentName provider, int widgetCategories,
            android.widget.RemoteViews preview) {
        synchronized (PREVIEWS) {
            android.util.SparseArray<android.widget.RemoteViews> byCategory =
                    PREVIEWS.computeIfAbsent(provider, k -> new android.util.SparseArray<>());
            for (int bits = widgetCategories; bits != 0; bits &= bits - 1) {
                byCategory.put(Integer.lowestOneBit(bits), preview);
            }
        }
        return true;
    }
    public void updateAppWidget(int[] p0, android.widget.RemoteViews p1) {

    }
    public void updateAppWidget(int p0, android.widget.RemoteViews p1) {

    }
    public void updateAppWidget(android.content.ComponentName p0, android.widget.RemoteViews p1) {

    }
    public void updateAppWidgetOptions(int p0, android.os.Bundle p1) {

    }
    public void updateAppWidgetProviderInfo(android.content.ComponentName p0, String p1) {
        throw new droiduin.NotImplemented("android.appwidget.AppWidgetManager#updateAppWidgetProviderInfo(android.content.ComponentName,java.lang.String)");
    }
}
