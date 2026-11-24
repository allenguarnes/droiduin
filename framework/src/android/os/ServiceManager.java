package android.os;

import java.util.Map;

/**
 * The hidden binder service registry ({@code @hide} on Android), which apps reach by
 * reflection (Shizuku's SystemServiceHelper, root and hidden-API libraries, Instagram's
 * navigation bar check). There is no binder and no system service process. The core
 * services every Android process has ({@code activity}, {@code package}, {@code window})
 * are found, as apps assume they always are, as local placeholder binders that answer only
 * their interface descriptor; no AIDL stub for them exists here, so a caller's
 * {@code I*.Stub.asInterface} lookup fails as unavailable. Other names find nothing,
 * which such libraries take as "service unavailable". Not public API.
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

    /** A core service's placeholder binder, else null. */
    public static IBinder getService(String name) {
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

    /** The core services. */
    public static String[] listServices() {
        return CORE.keySet().stream().sorted().toArray(String[]::new);
    }
}
