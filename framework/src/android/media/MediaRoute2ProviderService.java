package android.media;

/**
 * A route provider service. No system media router runs here to bind it (MediaRouter2 lists
 * only the device route), so it is never asked for sessions; the sessions and routes it
 * reports are kept, as AOSP's service keeps them.
 */
public abstract class MediaRoute2ProviderService extends android.app.Service {
    public static final int REASON_INVALID_COMMAND = 4;
    public static final int REASON_NETWORK_ERROR = 2;
    public static final int REASON_REJECTED = 1;
    public static final int REASON_ROUTE_NOT_AVAILABLE = 3;
    public static final int REASON_UNKNOWN_ERROR = 0;
    public static final long REQUEST_ID_NONE = 0L;
    public static final String SERVICE_INTERFACE = "android.media.MediaRoute2ProviderService";

    private final java.util.Map<String, RoutingSessionInfo> mSessions =
            new java.util.LinkedHashMap<>();

    public MediaRoute2ProviderService() {
    }
    public final java.util.List<android.media.RoutingSessionInfo> getAllSessionInfo() {
        synchronized (mSessions) {
            return new java.util.ArrayList<>(mSessions.values());
        }
    }
    public final android.media.RoutingSessionInfo getSessionInfo(String p0) {
        if (p0 == null || p0.isEmpty()) {
            throw new IllegalArgumentException("sessionId must not be empty");
        }
        synchronized (mSessions) {
            return mSessions.get(p0);
        }
    }
    public final void notifyRequestFailed(long p0, int p1) {
        // No router waits for the request.
    }
    public final void notifyRoutes(java.util.Collection<android.media.MediaRoute2Info> p0) {
        java.util.Objects.requireNonNull(p0, "routes must not be null");
    }
    public final void notifySessionCreated(long p0, android.media.RoutingSessionInfo p1) {
        java.util.Objects.requireNonNull(p1, "sessionInfo must not be null");
        synchronized (mSessions) {
            mSessions.putIfAbsent(p1.getId(), p1);
        }
    }
    public final void notifySessionReleased(String p0) {
        if (p0 == null || p0.isEmpty()) {
            throw new IllegalArgumentException("sessionId must not be empty");
        }
        synchronized (mSessions) {
            mSessions.remove(p0);
        }
    }
    public final void notifySessionUpdated(android.media.RoutingSessionInfo p0) {
        java.util.Objects.requireNonNull(p0, "sessionInfo must not be null");
        synchronized (mSessions) {
            if (mSessions.containsKey(p0.getId())) {
                mSessions.put(p0.getId(), p0);
            }
        }
    }
    public android.os.IBinder onBind(android.content.Intent p0) {
        // Only the system router binds this, and none runs.
        return null;
    }
    public abstract void onCreateSession(long p0, String p1, String p2, android.os.Bundle p3);
    public abstract void onDeselectRoute(long p0, String p1, String p2);
    public void onDiscoveryPreferenceChanged(android.media.RouteDiscoveryPreference p0) {
    }
    public abstract void onReleaseSession(long p0, String p1);
    public abstract void onSelectRoute(long p0, String p1, String p2);
    public abstract void onSetRouteVolume(long p0, String p1, int p2);
    public abstract void onSetSessionVolume(long p0, String p1, int p2);
    public abstract void onTransferToRoute(long p0, String p1, String p2);
}
