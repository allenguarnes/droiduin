package android.widget;

/**
 * A service whose {@link RemoteViewsFactory} fills a remote collection
 * ({@link RemoteViews#setRemoteAdapter(int, android.content.Intent)}). Collections are applied in
 * the app's own process, so binding returns a local binder holding the factory; one factory is
 * made per distinct intent (as AOSP, by {@link android.content.Intent#filterEquals}) and created
 * once. The factory runs on the main thread, not a binder thread.
 */
public abstract class RemoteViewsService extends android.app.Service {
    private static final java.util.HashMap<android.content.Intent.FilterComparison,
            RemoteViewsFactory> sFactories = new java.util.HashMap<>();

    public RemoteViewsService() {
    }

    public android.os.IBinder onBind(android.content.Intent p0) {
        android.content.Intent.FilterComparison key = new android.content.Intent.FilterComparison(p0);
        RemoteViewsFactory factory;
        synchronized (sFactories) {
            factory = sFactories.get(key);
            if (factory == null) {
                factory = onGetViewFactory(p0);
                sFactories.put(key, factory);
                factory.onCreate();
            }
        }
        return new FactoryBinder(factory);
    }

    public abstract android.widget.RemoteViewsService.RemoteViewsFactory onGetViewFactory(android.content.Intent p0);

    /** The factory behind a binder from {@link #onBind}; null for another binder. */
    static RemoteViewsFactory factoryOf(android.os.IBinder binder) {
        return binder instanceof FactoryBinder f ? f.mFactory : null;
    }

    private static final class FactoryBinder extends android.os.Binder {
        final RemoteViewsFactory mFactory;

        FactoryBinder(RemoteViewsFactory factory) {
            mFactory = factory;
        }
    }

    public static interface RemoteViewsFactory {
        public int getCount();
        public long getItemId(int p0);
        public android.widget.RemoteViews getLoadingView();
        public android.widget.RemoteViews getViewAt(int p0);
        public int getViewTypeCount();
        public boolean hasStableIds();
        public void onCreate();
        public void onDataSetChanged();
        public void onDestroy();
    }
}
