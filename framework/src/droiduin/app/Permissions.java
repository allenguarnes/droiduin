package droiduin.app;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.util.Log;

import java.util.ArrayList;
import java.util.Set;

/**
 * Runtime permissions: the app's answer per permission group, kept in the prefix's
 * {@code permissions.toml} by the natives ({@code crates/settings}, watched live) and edited
 * in the hub.
 *
 * <p>A permission the manifest does not declare is denied. A declared one outside every group
 * is an install-time one, decided by the same rule droiduin-system applies when another app
 * checks this one ({@code system::permissions}, {@link #isInstallGranted}): granted when it is
 * normal, denied when the platform's manifest makes it a signature or internal one
 * (INSTALL_PACKAGES, SYSTEM_ALERT_WINDOW...), which Android grants only to apps signed with
 * the platform key or preinstalled, except "pre23" ones for apps targeting API 22 or lower;
 * another app's signature permission only when this app is signed by that app's key; one no
 * installed app or the platform defines, never. Droiduin's special accesses (all-files, exact alarms, overlays...) are
 * app ops, not these permissions ({@code AppOpsManager}). A grouped one is granted when the group's answer is
 * {@code allow} (real data) or {@code private} (granted, but stand-in data: the stand-in place
 * for location, empty providers for contacts and the like, silence from the microphone, a
 * stand-in camera showing a placeholder). A group not asked yet takes the answer of the "new
 * requests" default the first time the app checks or requests it, and that answer is stored;
 * with "Ask each time" it stays
 * denied until {@link #request} asks the user in Android's permission dialog, which Droiduin
 * shows outside the app (a process of its own, as Android's PermissionController) and whose
 * answer it stores: the app itself may only store answers that grant it nothing new. Apps targeting API 22 or
 * lower got their permissions at install on Android, and apps below API 33 could notify
 * without asking, so those count as answered with the default's grant (Allow privately when
 * the default asks).
 *
 * <p>Taking a group back while the app runs stops the process, as Android does
 * ({@link #onRevoked}). On a plain JVM (no natives) every declared permission is granted.
 */
public final class Permissions {
    private static final String TAG = "Permissions";
    public static final String CALENDAR = "calendar";
    public static final String CALL_LOG = "call_log";
    public static final String CAMERA = "camera";
    public static final String CONTACTS = "contacts";
    public static final String LOCATION = "location";
    public static final String MICROPHONE = "microphone";
    public static final String NOTIFICATIONS = "notifications";
    public static final String STORAGE = "storage";
    public static final String ALLOW = "allow";
    public static final String PRIVATE = "private";
    public static final String DENY = "deny";
    public static final String DENY_FIXED = "deny_fixed";

    /** How often a real access is recorded per group. */
    private static final long ACCESS_INTERVAL_MS = 60_000;
    private static final java.util.HashMap<String, Long> sLastAccess = new java.util.HashMap<>();

    private Permissions() {}

    /** The manifest's requested permissions, read on first use. */
    private static java.util.function.Supplier<Set<String>> sRequested = Set::of;

    /**
     * Names the app and where its requested permissions come from; the launcher calls this
     * before anything checks a permission.
     */
    static void init(String packageName, java.util.function.Supplier<Set<String>> requested) {
        sRequested = requested;
        try {
            nativeInit(packageName);
        } catch (UnsatisfiedLinkError e) {
            // Plain JVM.
        }
    }

    /** Records the groups the manifest's {@code requested} permissions belong to. */
    static void declare(Set<String> requested) {
        try {
            nativeDeclare(requested.toArray(new String[0]));
        } catch (UnsatisfiedLinkError e) {
            // Plain JVM.
        }
    }

    /** The group of {@code permission}; null for a normal one (and without natives). */
    public static String group(String permission) {
        try {
            return nativeGroup(permission);
        } catch (UnsatisfiedLinkError e) {
            return null;
        }
    }

    /** The stored answer for {@code group}; null when not asked. */
    public static String stored(String group) {
        try {
            return nativeGrant(group);
        } catch (UnsatisfiedLinkError e) {
            return ALLOW;
        }
    }

    static boolean isGranted(String answer) {
        return ALLOW.equals(answer) || PRIVATE.equals(answer);
    }

    /**
     * The answer for {@code group} that checks use: the stored one, else the default's for an
     * app that never asks (see the class comment), which is then stored. Null while the user
     * is still to be asked.
     */
    public static String answer(String group, int targetSdk) {
        String stored = stored(group);
        if (stored != null) {
            return stored;
        }
        String auto;
        try {
            auto = nativeDefaultGrant(group, targetSdk);
        } catch (UnsatisfiedLinkError e) {
            return ALLOW;
        }
        if (auto != null) {
            store(group, auto);
        }
        return auto;
    }

    /** {@code PERMISSION_GRANTED} or {@code PERMISSION_DENIED} for the app itself. */
    static int check(String permission, int targetSdk) {
        if (!sRequested.get().contains(permission)) {
            return PackageManager.PERMISSION_DENIED;
        }
        String group = group(permission);
        if (group == null ? isInstallGranted(permission, targetSdk)
                : isGranted(answer(group, targetSdk))) {
            return PackageManager.PERMISSION_GRANTED;
        }
        return PackageManager.PERMISSION_DENIED;
    }

    /** Whether the manifest requests {@code permission}. */
    public static boolean requested(String permission) {
        return sRequested.get().contains(permission);
    }

    /** Install-time answers by permission: they change only with the installed packages. */
    private static final java.util.concurrent.ConcurrentHashMap<String, Boolean> sInstalled =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Whether the app, which requests install-time {@code permission}, holds it: AOSP
     * {@code PermissionManagerServiceImpl.restorePermissionState} for a third-party app, in
     * the natives' {@code system::permissions}, which droiduin-system shares. Without natives,
     * granted.
     */
    private static boolean isInstallGranted(String permission, int targetSdk) {
        return sInstalled.computeIfAbsent(permission, p -> {
            try {
                return nativeHoldsInstalled(System.getProperty("droiduin.framework_res"), p,
                        targetSdk);
            } catch (UnsatisfiedLinkError e) {
                return true;
            }
        });
    }

    /** Whether the app sees stand-in data for {@code group} (Allow privately). */
    public static boolean isPrivate(android.content.Context context, String group) {
        return PRIVATE.equals(answer(group, context.getApplicationInfo().targetSdkVersion));
    }

    /** Whether the app may post notifications: not denied in the hub or the dialog. */
    public static boolean notificationsAllowed(android.content.Context context) {
        return isGranted(answer(NOTIFICATIONS, context.getApplicationInfo().targetSdkVersion));
    }

    /** {@code [latitude, longitude]} of the stand-in place the user set in the hub. */
    public static double[] standInPlace() {
        try {
            return nativeStandIn();
        } catch (UnsatisfiedLinkError e) {
            return new double[] {48.8566, 2.3522};
        }
    }

    /** Notes a real (not stand-in) access to {@code group} for the hub, once a minute. */
    public static void recordAccess(String group) {
        long now = System.currentTimeMillis();
        synchronized (sLastAccess) {
            Long last = sLastAccess.get(group);
            if (last != null && now - last < ACCESS_INTERVAL_MS) {
                return;
            }
            sLastAccess.put(group, now);
        }
        try {
            nativeRecordAccess(group);
        } catch (UnsatisfiedLinkError e) {
            // Plain JVM.
        }
    }

    /** Android's {@code shouldShowRequestPermissionRationale}. */
    public static boolean shouldShowRationale(String permission) {
        String group = sRequested.get().contains(permission) ? group(permission) : null;
        return group != null && DENY.equals(stored(group));
    }

    private static void store(String group, String answer) {
        try {
            if (!nativeSetGrant(group, answer)) {
                Log.w(TAG, "Could not store " + group + "=" + answer);
            }
        } catch (UnsatisfiedLinkError e) {
            // Plain JVM.
        }
    }

    /**
     * {@code Activity.requestPermissions}: answers what is already answered, asks the user
     * for each remaining group in turn (one dialog per group, as Android does), then
     * delivers the results on the main thread. While it asks, the dialogs stand in for
     * Android's GrantPermissionsActivity, a dialog activity over {@code activity}
     * ({@link ActivityTask#startOutside}): it pauses, and gets the results before
     * {@code onResume}.
     */
    public static void request(Activity activity, String[] names, ResultCallback callback) {
        Set<String> requested = sRequested.get();
        int targetSdk = activity.getApplicationInfo().targetSdkVersion;
        ArrayList<String> ask = new ArrayList<>();
        for (String name : names) {
            String group = requested.contains(name) ? group(name) : null;
            if (group == null || ask.contains(group)) {
                continue;
            }
            String answer = answer(group, targetSdk);
            if (answer == null || DENY.equals(answer)) {
                ask.add(group);
            }
        }
        Runnable results = () -> {
            int[] grants = new int[names.length];
            for (int i = 0; i < names.length; i++) {
                grants[i] = check(names[i], targetSdk);
            }
            callback.onResult(names, grants);
        };
        Runnable deliver = results;
        if (!ask.isEmpty()) {
            ActivityTask.Outside dialog = ActivityTask.startOutside(activity, -1, false);
            deliver = () -> dialog.finish(results);
        }
        Runnable first = deliver;
        new android.os.Handler(activity.getMainLooper()).post(
                () -> askNext(activity, ask, 0, first));
    }

    /** Called with the final results of {@link #request}. */
    public interface ResultCallback {
        void onResult(String[] permissions, int[] grantResults);
    }

    /**
     * Asks for {@code groups[i]}, then the next on the main thread once answered. Droiduin's
     * dialog asks, outside the app ({@link #nativeAsk}), and stores the answer: the app can't
     * answer for the user.
     */
    private static void askNext(Activity activity, ArrayList<String> groups, int i,
            Runnable deliver) {
        if (i == groups.size() || activity.isFinishing() || activity.isDestroyed()) {
            deliver.run();
            return;
        }
        String group = groups.get(i);
        Log.i(TAG, "Asking for " + group + ": " + String.join(", ", choices(group)));
        android.os.Handler main = new android.os.Handler(activity.getMainLooper());
        Thread asking = new Thread(() -> {
            String answer = ask(group);
            Log.i(TAG, "Answered " + group + ": " + (answer != null ? answer : "dismissed"));
            main.post(() -> askNext(activity, groups, i + 1, deliver));
        }, "PermissionRequest");
        asking.setDaemon(true);
        asking.start();
    }

    /** The user's answer for {@code group}, stored; null when dismissed. */
    private static String ask(String group) {
        try {
            return nativeAsk(group);
        } catch (UnsatisfiedLinkError e) {
            return ALLOW;
        }
    }

    private static String[] choices(String group) {
        try {
            return nativeChoices(group);
        } catch (UnsatisfiedLinkError e) {
            return new String[] {ALLOW, DENY};
        }
    }

    /** Upcall from the natives' watcher thread: the user took back {@code group}. */
    static void onRevoked(String group) {
        Log.i(TAG, "Permission " + group + " revoked; stopping the app");
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    /**
     * The runtime calls this when the user changed the app's device identity in the hub: it
     * is fixed at launch ({@link android.os.Build}), so the app stops like after a revoke.
     */
    static void onIdentityChanged() {
        Log.i(TAG, "Device identity changed; stopping the app");
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    private static native void nativeInit(String packageName);

    private static native void nativeDeclare(String[] permissions);

    private static native String nativeGroup(String permission);

    private static native String nativeGrant(String group);

    private static native String nativeDefaultGrant(String group, int targetSdk);

    private static native String[] nativeChoices(String group);

    private static native String nativeAsk(String group);

    private static native boolean nativeSetGrant(String group, String answer);

    private static native double[] nativeStandIn();

    private static native void nativeRecordAccess(String group);

    private static native boolean nativeHoldsInstalled(String frameworkRes, String permission,
            int targetSdk);
}
