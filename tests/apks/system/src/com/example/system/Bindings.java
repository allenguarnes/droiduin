package com.example.system;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.IBinder;
import android.util.Log;

/**
 * Service bindings across Context wrappers: bound through a wrapper of the application
 * context, unbound through the Activity (the binding belongs to the connection, not the
 * wrapper); a second unbind is refused as on Android. Also the WebView feature, reported only
 * with the WebView component installed (Jellyfin binds its service only then and unbinds
 * unconditionally). A binding with an executor connects there; an isolated-process service is
 * refused, through bindService and bindIsolatedService alike (no isolated processes exist).
 */
final class Bindings {
    /** A bound-only service. */
    public static final class Bound extends Service {
        @Override
        public IBinder onBind(Intent intent) {
            return new Binder();
        }
    }

    /** An isolated-process service; never created. */
    public static final class Isolated extends Service {
        @Override
        public IBinder onBind(Intent intent) {
            throw new AssertionError("isolated service bound in the app's process");
        }
    }

    private Bindings() {}

    static void wrappers(Context activity) {
        ServiceConnection connection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
            }
        };
        Context wrapper = new ContextWrapper(activity.getApplicationContext());
        boolean bound = wrapper.bindService(new Intent(activity, Bound.class), connection,
                Context.BIND_AUTO_CREATE);
        activity.unbindService(connection);
        String again;
        try {
            activity.unbindService(connection);
            again = "none";
        } catch (IllegalArgumentException e) {
            again = "IllegalArgument";
        }
        boolean webview = activity.getPackageManager()
                .hasSystemFeature(PackageManager.FEATURE_WEBVIEW);
        Context app = activity.getApplicationContext();
        boolean executor = new ContextWrapper(app).bindService(new Intent(activity, Bound.class),
                Context.BIND_AUTO_CREATE, Runnable::run, connection);
        app.unbindService(connection);
        boolean isolated = app.bindIsolatedService(new Intent(activity, Isolated.class),
                Context.BIND_AUTO_CREATE, "one", Runnable::run, connection);
        boolean plain = app.bindService(new Intent(activity, Isolated.class), connection,
                Context.BIND_AUTO_CREATE);
        Log.d(MainActivity.TAG, "bindWrappers bound=" + bound + " again=" + again
                + " executor=" + executor + " isolated=" + isolated + "," + plain
                + " webview=" + webview + "," + (android.webkit.WebView
                        .getCurrentWebViewPackage() != null));
    }
}
