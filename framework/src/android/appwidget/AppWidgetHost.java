package android.appwidget;

/**
 * A widget host with nothing to host: binding is never allowed (see {@link AppWidgetManager}),
 * so allocated ids stay unbound, listening delivers no updates and views show nothing until
 * the app gives them {@code RemoteViews}. Ids are unique per process.
 */
public class AppWidgetHost {
    private static final java.util.concurrent.atomic.AtomicInteger sNextId =
            new java.util.concurrent.atomic.AtomicInteger(1);
    private static final java.util.Map<Integer, java.util.TreeSet<Integer>> sHostIds =
            new java.util.HashMap<>();

    private final int mHostId;

    public AppWidgetHost(android.content.Context context, int hostId) {
        mHostId = hostId;
    }

    public int allocateAppWidgetId() {
        int id = sNextId.getAndIncrement();
        synchronized (sHostIds) {
            sHostIds.computeIfAbsent(mHostId, k -> new java.util.TreeSet<>()).add(id);
        }
        return id;
    }

    protected void clearViews() {
        // No views are tracked: no update can reach them.
    }

    public final android.appwidget.AppWidgetHostView createView(android.content.Context context, int appWidgetId, android.appwidget.AppWidgetProviderInfo appWidget) {
        AppWidgetHostView view = onCreateView(context, appWidgetId, appWidget);
        view.setAppWidget(appWidgetId, appWidget);
        view.updateAppWidget(null);
        return view;
    }

    public static void deleteAllHosts() {
        synchronized (sHostIds) {
            sHostIds.clear();
        }
    }

    public void deleteAppWidgetId(int appWidgetId) {
        synchronized (sHostIds) {
            java.util.TreeSet<Integer> ids = sHostIds.get(mHostId);
            if (ids != null) {
                ids.remove(appWidgetId);
            }
        }
    }

    public void deleteHost() {
        synchronized (sHostIds) {
            sHostIds.remove(mHostId);
        }
    }

    public int[] getAppWidgetIds() {
        synchronized (sHostIds) {
            java.util.TreeSet<Integer> ids = sHostIds.get(mHostId);
            return ids == null ? new int[0]
                    : ids.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    public void onAppWidgetRemoved(int appWidgetId) {
        // No views are tracked.
    }

    protected android.appwidget.AppWidgetHostView onCreateView(android.content.Context context, int appWidgetId, android.appwidget.AppWidgetProviderInfo appWidget) {
        return new AppWidgetHostView(context);
    }

    protected void onProviderChanged(int appWidgetId, android.appwidget.AppWidgetProviderInfo appWidget) {
        // No views are tracked.
    }

    protected void onProvidersChanged() {
        // Does nothing (AOSP's default too).
    }

    public final void startAppWidgetConfigureActivityForResult(android.app.Activity p0, int p1, int p2, int p3, android.os.Bundle p4) {
        throw new droiduin.NotImplemented("android.appwidget.AppWidgetHost#startAppWidgetConfigureActivityForResult(android.app.Activity,int,int,int,android.os.Bundle)");
    }

    /** No provider ever updates a widget, so there is nothing to listen to. */
    public void startListening() {
    }

    public void stopListening() {
    }
}
