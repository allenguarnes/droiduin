package droiduin.app;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.util.Log;

import java.util.List;

/**
 * An autofill service's app asking to be the one apps fill with
 * ({@code Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE} with its {@code package:} data, which
 * password managers start on first run), and giving it up
 * ({@code AutofillManager.disableAutofillServices}). As Android's Settings: an app may ask
 * only for its own service (the intent's package must be the app's, else
 * {@code RESULT_CANCELED}); it gets {@code RESULT_OK} at once when its service is the one
 * already, else when the user says OK in Droiduin's dialog outside the app (natives:
 * {@code crate::consent::set_autofill_service}), which stores Settings.Secure
 * {@code autofill_service}; apps never write it themselves. The dialog stands in for
 * Settings' full-screen picker ({@link ActivityTask#startOutside}): the caller stops while it
 * is up and starts again after, so an app that checks its service when it comes back to the
 * foreground (Bitwarden, through the process lifecycle) sees the answer.
 */
public final class AutofillServices {
    static {
        droiduin.Native.bind(AutofillServices.class);
    }

    private static final String TAG = "AutofillServices";
    private static final String ACTION = "android.settings.REQUEST_SET_AUTOFILL_SERVICE";
    private static final String SERVICE_INTERFACE = "android.service.autofill.AutofillService";
    private static final String BIND_PERMISSION = "android.permission.BIND_AUTOFILL_SERVICE";

    private AutofillServices() {}

    static boolean handles(Intent intent) {
        return ACTION.equals(intent.getAction());
    }

    /** Main thread: asks the user (off the main thread), then answers {@code caller}. */
    static void start(Intent intent, Activity caller, int requestCode) {
        String own = Services.application().getPackageName();
        Uri data = intent.getData();
        String asked = data != null && "package".equals(data.getScheme())
                ? data.getSchemeSpecificPart() : null;
        String service = own.equals(asked) ? ownService(own) : null;
        if (service == null) {
            Log.w(TAG, "Autofill service request for " + asked + " from " + own
                    + ": not its own autofill service");
            Log.i(TAG, "Autofill service not set");
            ActivityTask.postResult(caller, requestCode, Activity.RESULT_CANCELED, null);
            return;
        }
        ActivityTask.Outside settings = ActivityTask.startOutside(caller, requestCode, true);
        Thread asking = new Thread(() -> {
            boolean set = nativeRequest(service);
            Log.i(TAG, "Autofill service " + (set ? "set" : "not set"));
            settings.finish(set ? Activity.RESULT_OK : Activity.RESULT_CANCELED, null);
        }, "AutofillServices");
        asking.setDaemon(true);
        asking.start();
    }

    /** The app gives up autofill: no service is chosen any more if its own was. */
    public static void disable() {
        nativeDisable();
    }

    /** The app's autofill service class (Android's {@code AutofillServiceInfo}), or null. */
    private static String ownService(String own) {
        PackageManager pm = Services.application().getPackageManager();
        List<ResolveInfo> found = pm.queryIntentServices(
                new Intent(SERVICE_INTERFACE).setPackage(own), PackageManager.GET_META_DATA);
        for (ResolveInfo r : found) {
            ServiceInfo s = r.serviceInfo;
            if (s != null && BIND_PERMISSION.equals(s.permission)) {
                return s.name;
            }
        }
        return null;
    }

    /** Asks the user to make the app's service {@code className} the autofill service. */
    private static native boolean nativeRequest(String className);

    private static native void nativeDisable();
}
