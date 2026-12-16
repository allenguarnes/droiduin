package droiduin.credentials;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.util.Log;

import droiduin.settings.SystemSettings;

import java.util.ArrayList;
import java.util.List;

/**
 * The credential providers the user enabled, as Android 14+'s "Passwords, passkeys &
 * accounts": Settings.Secure {@code credential_service} (enabled providers, flattened
 * components separated by {@code :}) and {@code credential_service_primary} (the one
 * preferred, also enabled), which only the Hub and Droiduin's own dialog write
 * ({@code settings::Store::credential_services}); none by default.
 *
 * <p>A provider's app asks to be enabled with {@code Settings.ACTION_CREDENTIAL_PROVIDER} and
 * its own {@code package:} data: Droiduin's dialog outside the app asks the user
 * ({@code crate::consent::enable_credential_provider}), and the app gets {@code RESULT_OK}
 * when its provider is enabled. The dialog stands in for Settings' full-screen page
 * ({@code droiduin.app.ActivityTask#startOutside}): the caller stops while it is up and
 * starts again after, its result before {@code onResume}. Without that data the action opens
 * the Hub's page ({@code droiduin.app.HostIntents}).
 */
public final class CredentialProviders {
    static {
        droiduin.Native.bind(CredentialProviders.class);
    }

    private static final String TAG = "CredentialProviders";
    private static final String ACTION = "android.settings.CREDENTIAL_PROVIDER";
    private static final String BIND_PERMISSION =
            "android.permission.BIND_CREDENTIAL_PROVIDER_SERVICE";

    /** Selector kinds ({@link #select}). */
    static final int SELECT_GET = 0;
    static final int SELECT_CREATE_PASSKEY = 1;
    static final int SELECT_CREATE_PASSWORD = 2;
    static final int SELECT_CREATE_OTHER = 3;

    private CredentialProviders() {}

    /** The enabled providers, the primary first. */
    public static List<ComponentName> enabled() {
        ArrayList<ComponentName> out = new ArrayList<>();
        add(out, SystemSettings.get(SystemSettings.SECURE, "credential_service_primary"));
        add(out, SystemSettings.get(SystemSettings.SECURE, "credential_service"));
        return out;
    }

    /**
     * The system credential providers {@code context}'s app sees, as AOSP's
     * {@code CredentialProviderInfoFactory.getAvailableSystemServices}: services guarded by
     * {@code BIND_CREDENTIAL_PROVIDER_SERVICE} that take
     * {@link Wire#SYSTEM_SERVICE_INTERFACE} (microG's {@code GoogleIdService}, force-queryable).
     * Not enabled by the user: droiduin-system binds only a system package's, so another app's
     * fails to bind and is left out.
     */
    static List<ComponentName> system(Context context) {
        ArrayList<ComponentName> out = new ArrayList<>();
        for (ResolveInfo r : context.getPackageManager().queryIntentServices(
                new Intent(Wire.SYSTEM_SERVICE_INTERFACE), 0)) {
            ServiceInfo s = r.serviceInfo;
            if (s != null && BIND_PERMISSION.equals(s.permission)) {
                ComponentName c = new ComponentName(s.packageName, s.name);
                if (!out.contains(c)) {
                    out.add(c);
                }
            }
        }
        return out;
    }

    private static void add(List<ComponentName> out, String value) {
        if (value == null) {
            return;
        }
        for (String s : value.split(":")) {
            ComponentName c = ComponentName.unflattenFromString(s.trim());
            if (c != null && !out.contains(c)) {
                out.add(c);
            }
        }
    }

    /** Whether {@code intent} asks to enable the app's own provider. */
    public static boolean handles(Intent intent) {
        Uri data = intent.getData();
        return ACTION.equals(intent.getAction()) && data != null
                && "package".equals(data.getScheme());
    }

    /** Main thread: asks the user (off the main thread), then answers {@code caller}. */
    public static void start(Intent intent, Activity caller, int requestCode) {
        String own = droiduin.app.Services.application().getPackageName();
        String asked = intent.getData().getSchemeSpecificPart();
        String service = own.equals(asked) ? ownService(own) : null;
        if (service == null) {
            Log.w(TAG, "Credential provider request for " + asked + " from " + own
                    + ": not its own credential provider");
            droiduin.app.ActivityTask.postResult(caller, requestCode, Activity.RESULT_CANCELED,
                    null);
            return;
        }
        droiduin.app.ActivityTask.Outside settings =
                droiduin.app.ActivityTask.startOutside(caller, requestCode, true);
        Thread asking = new Thread(() -> {
            boolean set = nativeEnable(service);
            Log.i(TAG, "Credential provider " + (set ? "enabled" : "not enabled"));
            settings.finish(set ? Activity.RESULT_OK : Activity.RESULT_CANCELED, null);
        }, "CredentialProviders");
        asking.setDaemon(true);
        asking.start();
    }

    /** The app's credential provider service class, or null. */
    private static String ownService(String own) {
        PackageManager pm = droiduin.app.Services.application().getPackageManager();
        List<ResolveInfo> found = pm.queryIntentServices(
                new Intent(Wire.SERVICE_INTERFACE).setPackage(own), 0);
        for (ResolveInfo r : found) {
            ServiceInfo s = r.serviceInfo;
            if (s != null && BIND_PERMISSION.equals(s.permission)) {
                return s.name;
            }
        }
        return null;
    }

    /**
     * Droiduin's selector, outside the app: the entries the providers wrote under
     * {@code tokens} (provider {@code packages[i]}'s), for a request of kind {@code kind}
     * ({@code SELECT_*}). Blocks until the user answers: {provider index, entry index}, or
     * null when they cancelled.
     */
    static int[] select(int kind, String[] packages, String[] tokens) {
        return nativeSelect(kind, packages, tokens);
    }

    private static native boolean nativeEnable(String className);

    private static native int[] nativeSelect(int kind, String[] packages, String[] tokens);
}
