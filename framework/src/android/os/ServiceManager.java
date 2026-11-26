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
 * build on it. Registrations are registered again when the connection to droiduin-system is
 * opened again after it ended (the broker restarted). Not public API.
 */
@droiduin.Internal
public final class ServiceManager {
    /** Service name to its AOSP interface descriptor. */
    private static final Map<String, String> CORE = Map.of(
            "activity", "android.app.IActivityManager",
            "package", "android.content.pm.IPackageManager",
            "window", "android.view.IWindowManager");
    /**
     * Binders {@link #getService} answers before anything else, by name: the core services'
     * placeholders once made. AOSP's field of this name, which apps replace entries of by
     * reflection (microG's DroidGuard puts a proxy blocking {@code dump()} in place).
     */
    private static final Map<String, IBinder> sCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** This app's registrations with droiduin-system, by name. */
    private static final Map<String, Binder> ADDED =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * A binder of this process that goes to other processes as another binder (a
     * PendingIntent's local token as its droiduin-system record's).
     */
    @droiduin.Internal
    public interface RemoteForm {
        /** The binder a parcel to another process carries in place of this one. */
        IBinder remoteForm();
    }

    private ServiceManager() {}

    /**
     * The binder {@code sCache} holds for {@code name}; else another app's service,
     * {@code <package>/<name>}, from droiduin-system; else a core service's placeholder
     * binder; else null.
     */
    public static IBinder getService(String name) {
        IBinder cached = name == null ? null : sCache.get(name);
        if (cached != null) {
            return cached;
        }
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
        return sCache.computeIfAbsent(name, n -> {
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
                return;
            }
            ADDED.put(name, binder);
        } catch (RemoteException e) {
            android.util.Log.w("ServiceManager", "addService " + name + ": " + e);
        }
    }

    /** Registers this app's services again (a new connection to droiduin-system). */
    static void reregister() {
        for (Map.Entry<String, Binder> e : ADDED.entrySet()) {
            try {
                if (!BinderTransport.addService(e.getKey(), e.getValue())) {
                    ADDED.remove(e.getKey(), e.getValue());
                }
            } catch (RemoteException ex) {
                android.util.Log.w("ServiceManager", "addService " + e.getKey() + " again: " + ex);
            }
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
