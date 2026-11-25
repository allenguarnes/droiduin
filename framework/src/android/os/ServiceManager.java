package android.os;

import java.util.Map;

/**
 * The hidden binder service registry ({@code @hide} on Android), which apps reach by
 * reflection (Shizuku's SystemServiceHelper, root and hidden-API libraries, Instagram's
 * navigation bar check). There is no system service process. The core services every
 * Android process has ({@code activity}, {@code package}, {@code window}) are found, as apps
 * assume they always are, as local placeholder binders that answer only their interface
 * descriptor; no AIDL stub for them exists here, so a caller's {@code I*.Stub.asInterface}
 * lookup fails as unavailable. Other plain names find nothing, which such libraries take as
 * "service unavailable".
 *
 * <p>Droiduin's own use: {@link #addService} registers a binder of this app with
 * droiduin-system as {@code <package>/<name>}, and a name with a {@code /} finds another
 * app's ({@link BinderTransport}): app-to-app Binder until bound services across apps
 * build on it. Not public API.
 */
@droiduin.Internal
public final class ServiceManager {
    /** Service name to its AOSP interface descriptor. */
    private static final Map<String, String> CORE = Map.of(
            "activity", "android.app.IActivityManager",
            "package", "android.content.pm.IPackageManager",
            "window", "android.view.IWindowManager");
    private static final Map<String, IBinder> BINDERS =
            new java.util.concurrent.ConcurrentHashMap<>();

    private ServiceManager() {}

    /**
     * Another app's service, {@code <package>/<name>}, from droiduin-system; else a core
     * service's placeholder binder; else null.
     */
    public static IBinder getService(String name) {
        if (name != null && name.indexOf('/') > 0) {
            try {
                return BinderTransport.getService(name);
            } catch (RemoteException e) {
                android.util.Log.w("ServiceManager", "getService " + name + ": " + e);
                return null;
            }
        }
        String descriptor = name == null ? null : CORE.get(name);
        if (descriptor == null) {
            return null;
        }
        return BINDERS.computeIfAbsent(name, n -> {
            Binder b = new Binder();
            b.attachInterface(null, descriptor);
            return b;
        });
    }

    /** As {@link #getService}, without waiting. */
    public static IBinder checkService(String name) {
        return getService(name);
    }

    /**
     * Registers {@code service}, a binder of this app, with droiduin-system as
     * {@code <this package>/<name>}, for other apps' {@link #getService}. A name another
     * binder of this app holds is taken over; failures are logged, as on Android.
     */
    public static void addService(String name, IBinder service) {
        if (!(service instanceof Binder binder)) {
            throw new IllegalArgumentException("not a binder of this process: " + service);
        }
        try {
            if (!BinderTransport.addService(name, binder)) {
                android.util.Log.w("ServiceManager", "addService " + name + ": taken");
            }
        } catch (RemoteException e) {
            android.util.Log.w("ServiceManager", "addService " + name + ": " + e);
        }
    }

    /**
     * droiduin-system's counts: connections, nodes, handles, calls in flight, services, and
     * its process id.
     */
    public static int[] systemStats() throws RemoteException {
        return BinderTransport.stats();
    }

    /**
     * droiduin-system's activity manager (cross-app services, broadcasts, providers,
     * activities), connecting on first use.
     */
    public static IBinder activityManager() throws RemoteException {
        return BinderTransport.activityManager();
    }

    /** Whether this process is connected to droiduin-system already. */
    public static boolean isConnected() {
        return BinderTransport.isOpen();
    }

    /** The core services. */
    public static String[] listServices() {
        return CORE.keySet().stream().sorted().toArray(String[]::new);
    }
}
