package com.example.system;

import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.util.Log;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A widget host with no bound widgets (ids allocated and deleted, binding refused, the app's
 * own provider listed with its XML values, a host view, generated previews) and the media scanner without a
 * service (connect, scanFile and the static scan call back off the main thread, with null
 * URIs).
 */
final class Widgets {
    /** The app's own widget provider (res/xml/widget.xml). */
    public static final class Provider extends AppWidgetProvider {
    }

    static void host(Context context) {
        AppWidgetHost host = new AppWidgetHost(context, 7);
        host.startListening();
        int a = host.allocateAppWidgetId();
        int b = host.allocateAppWidgetId();
        host.deleteAppWidgetId(a);
        int[] ids = host.getAppWidgetIds();
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        ComponentName own = new ComponentName(context, Provider.class);
        boolean bound = manager.bindAppWidgetIdIfAllowed(b, own);
        List<AppWidgetProviderInfo> providers = manager.getInstalledProviders();
        AppWidgetProviderInfo info = providers.isEmpty() ? null : providers.get(0);
        float density = context.getResources().getDisplayMetrics().density;
        AppWidgetHostView view = host.createView(context, b, info);
        host.stopListening();
        host.deleteHost();
        Log.d(MainActivity.TAG, "widgetHost ids=" + ids.length + "," + (ids[0] == b)
                + " bound=" + bound + " providers=" + providers.size()
                + (info == null ? "" : " provider=" + info.provider.equals(own) + " min="
                        + Math.round(info.minWidth / density) + "x"
                        + Math.round(info.minHeight / density) + " period="
                        + info.updatePeriodMillis + " resize=" + info.resizeMode + " category="
                        + info.widgetCategory + " configure=" + info.configure.getShortClassName()
                        + " label=" + info.loadLabel(context.getPackageManager()))
                + " view=" + view.getAppWidgetId() + "," + (view.getAppWidgetInfo() == info)
                + "," + view.getChildCount() + " padding=" + Math.round(view.getPaddingLeft()
                        / density)
                + " forPackage=" + manager.getInstalledProvidersForPackage("other.app", null)
                        .size()
                + " afterDelete=" + host.getAppWidgetIds().length);
        previews(context, manager, own);
    }

    /** Generated previews: stored per category, listed in the provider info, removed. */
    private static void previews(Context context, AppWidgetManager manager, ComponentName own) {
        android.widget.RemoteViews preview = new android.widget.RemoteViews(
                context.getPackageName(), android.R.layout.simple_list_item_1);
        int home = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN;
        int keyguard = AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD;
        boolean set = manager.setWidgetPreview(own, home | keyguard, preview);
        boolean both = manager.getWidgetPreview(own, null, home) == preview
                && manager.getWidgetPreview(own, null, keyguard) == preview;
        int listed = manager.getInstalledProviders().get(0).generatedPreviewCategories;
        manager.removeWidgetPreview(own, home);
        boolean afterRemove = manager.getWidgetPreview(own, null, home) == null
                && manager.getWidgetPreview(own, null, home | keyguard) == preview;
        manager.removeWidgetPreview(own, keyguard);
        Log.d(MainActivity.TAG, "widgetPreview set=" + set + " both=" + both + " listed="
                + listed + " afterRemove=" + afterRemove + " empty="
                + manager.getInstalledProviders().get(0).generatedPreviewCategories);
    }

    static void mediaScanner(Context context) throws InterruptedException {
        List<String> events = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        CountDownLatch done = new CountDownLatch(3);
        Thread main = Thread.currentThread();
        MediaScannerConnection[] holder = new MediaScannerConnection[1];
        holder[0] = new MediaScannerConnection(context,
                new MediaScannerConnection.MediaScannerConnectionClient() {
                    @Override
                    public void onMediaScannerConnected() {
                        events.add("connected main=" + (Thread.currentThread() == main));
                        holder[0].scanFile("/sdcard/a.png", "image/png");
                        done.countDown();
                    }

                    @Override
                    public void onScanCompleted(String path, Uri uri) {
                        events.add("scanned " + path + ',' + uri);
                        done.countDown();
                    }
                });
        String notConnected;
        try {
            holder[0].scanFile("/sdcard/a.png", null);
            notConnected = "none";
        } catch (IllegalStateException e) {
            notConnected = "IllegalState";
        }
        holder[0].connect();
        MediaScannerConnection.scanFile(context, new String[] {"/sdcard/b.mp3"}, null,
                (path, uri) -> {
                    events.add("static " + path + ',' + uri);
                    done.countDown();
                });
        boolean finished = done.await(5, TimeUnit.SECONDS);
        boolean connected = holder[0].isConnected();
        holder[0].disconnect();
        // Callback order between the two scans is not fixed: log them sorted.
        String[] parts = events.toArray(new String[0]);
        java.util.Arrays.sort(parts);
        Log.d(MainActivity.TAG, "mediaScanner notConnected=" + notConnected + " finished="
                + finished + " connected=" + connected + "," + holder[0].isConnected() + " "
                + String.join(" ", parts));
    }
}
