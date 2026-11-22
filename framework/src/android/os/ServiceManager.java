package android.os;

/**
 * The hidden binder service registry ({@code @hide} on Android), which apps reach by
 * reflection (Shizuku's SystemServiceHelper, root and hidden-API libraries). There is no
 * binder here and no system service process, so it lists nothing and every lookup finds
 * nothing; such libraries take a null binder as "service unavailable". Not public API.
 */
@droiduin.Internal
public final class ServiceManager {
    private ServiceManager() {}

    /** Null: no system service is reachable as a binder. */
    public static IBinder getService(String name) {
        return null;
    }

    /** Null, as {@link #getService}, without waiting. */
    public static IBinder checkService(String name) {
        return null;
    }

    /** No services. */
    public static String[] listServices() {
        return new String[0];
    }
}
