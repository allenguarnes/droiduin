package android.media;

/**
 * Inert media router: no route providers run (no casting, no other outputs), so no routes are
 * listed and the only routing session is the system one, playing on the device route (the
 * PC's output); callbacks are accepted and never called.
 */
public final class MediaRouter2 {
    private static final MediaRouter2 INSTANCE = new MediaRouter2();
    /** AOSP's system session and device route ids (SystemMediaRoute2Provider). */
    private static final String SYSTEM_SESSION_ID = "SYSTEM_SESSION";
    private static final String DEVICE_ROUTE_ID = "DEVICE_ROUTE";
    private final RoutingController mSystemController = new RoutingController();
    private volatile android.media.RouteListingPreference mRouteListingPreference;

    MediaRouter2() {
    }
    public void cancelScanRequest(android.media.MediaRouter2.ScanToken p0) {
        java.util.Objects.requireNonNull(p0, "token must not be null");
    }
    public android.media.MediaRouter2.RoutingController getController(String p0) {
        java.util.Objects.requireNonNull(p0, "id must not be null");
        return p0.equals(SYSTEM_SESSION_ID) ? mSystemController : null;
    }
    public java.util.List<android.media.MediaRouter2.RoutingController> getControllers() {
        return new java.util.ArrayList<>(java.util.List.of(mSystemController));
    }

    /** The device route at the music stream's current volume. */
    private static MediaRoute2Info deviceRoute() {
        AudioManager am = AudioManager.get();
        return new MediaRoute2Info.Builder(DEVICE_ROUTE_ID, android.os.Build.MODEL)
                .setType(MediaRoute2Info.TYPE_BUILTIN_SPEAKER)
                .addFeature(MediaRoute2Info.FEATURE_LIVE_AUDIO)
                .addFeature(MediaRoute2Info.FEATURE_LIVE_VIDEO)
                .setConnectionState(MediaRoute2Info.CONNECTION_STATE_CONNECTED)
                .setVolumeHandling(MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE)
                .setVolume(am.getStreamVolume(AudioManager.STREAM_MUSIC))
                .setVolumeMax(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
                .build();
    }
    public static android.media.MediaRouter2 getInstance(android.content.Context p0) {
        java.util.Objects.requireNonNull(p0, "context must not be null");
        return INSTANCE;
    }
    public static android.media.MediaRouter2 getInstance(android.content.Context p0, String p1, java.util.concurrent.Executor p2, Runnable p3) {
        // Routing another app's media needs a privileged permission no app holds here.
        throw new SecurityException("Requires MEDIA_ROUTING_CONTROL or MEDIA_CONTENT_CONTROL");
    }
    public android.media.RouteListingPreference getRouteListingPreference() {
        return mRouteListingPreference;
    }
    public java.util.List<android.media.MediaRoute2Info> getRoutes() {
        return new java.util.ArrayList<>();
    }
    public android.media.MediaRouter2.RoutingController getSystemController() {
        return mSystemController;
    }
    public void registerControllerCallback(java.util.concurrent.Executor p0, android.media.MediaRouter2.ControllerCallback p1) {
        java.util.Objects.requireNonNull(p0, "executor must not be null");
        java.util.Objects.requireNonNull(p1, "callback must not be null");
    }
    public void registerRouteCallback(java.util.concurrent.Executor p0, android.media.MediaRouter2.RouteCallback p1, android.media.RouteDiscoveryPreference p2) {
        java.util.Objects.requireNonNull(p0, "executor must not be null");
        java.util.Objects.requireNonNull(p1, "callback must not be null");
    }
    public void registerRouteListingPreferenceUpdatedCallback(java.util.concurrent.Executor p0, java.util.function.Consumer<android.media.RouteListingPreference> p1) {
        java.util.Objects.requireNonNull(p0, "executor must not be null");
        java.util.Objects.requireNonNull(p1, "callback must not be null");
    }
    public void registerTransferCallback(java.util.concurrent.Executor p0, android.media.MediaRouter2.TransferCallback p1) {
        java.util.Objects.requireNonNull(p0, "executor must not be null");
        java.util.Objects.requireNonNull(p1, "callback must not be null");
    }
    public android.media.MediaRouter2.ScanToken requestScan(android.media.MediaRouter2.ScanRequest p0) {
        java.util.Objects.requireNonNull(p0, "scanRequest must not be null");
        return new ScanToken();
    }
    public void setOnGetControllerHintsListener(android.media.MediaRouter2.OnGetControllerHintsListener p0) {
    }
    public void setRouteListingPreference(android.media.RouteListingPreference p0) {
        mRouteListingPreference = p0;
    }
    public void setRouteVolume(android.media.MediaRoute2Info p0, int p1) {
        java.util.Objects.requireNonNull(p0, "route must not be null");
        // No provider owns the route: nothing to change (AOSP ignores unknown routes).
    }
    /** False: there is no output switcher. */
    public boolean showSystemOutputSwitcher() {
        return false;
    }
    public void stop() {
        // No controllers to release.
    }
    public void transferTo(android.media.MediaRoute2Info p0) {
        java.util.Objects.requireNonNull(p0, "route must not be null");
        // The device route is the only one and already plays: nothing to transfer.
    }
    public void unregisterControllerCallback(android.media.MediaRouter2.ControllerCallback p0) {
        java.util.Objects.requireNonNull(p0, "callback must not be null");
    }
    public void unregisterRouteCallback(android.media.MediaRouter2.RouteCallback p0) {
        java.util.Objects.requireNonNull(p0, "callback must not be null");
    }
    public void unregisterRouteListingPreferenceUpdatedCallback(java.util.function.Consumer<android.media.RouteListingPreference> p0) {
        java.util.Objects.requireNonNull(p0, "callback must not be null");
    }
    public void unregisterTransferCallback(android.media.MediaRouter2.TransferCallback p0) {
        java.util.Objects.requireNonNull(p0, "callback must not be null");
    }
    public abstract static class ControllerCallback {
        public ControllerCallback() {
        }
        public void onControllerUpdated(android.media.MediaRouter2.RoutingController p0) {
        }
    }
    public static interface OnGetControllerHintsListener {
        public android.os.Bundle onGetControllerHints(android.media.MediaRoute2Info p0);
    }
    public abstract static class RouteCallback {
        public RouteCallback() {
        }
        @Deprecated public void onRoutesAdded(java.util.List<android.media.MediaRoute2Info> p0) {
        }
        @Deprecated public void onRoutesChanged(java.util.List<android.media.MediaRoute2Info> p0) {
        }
        @Deprecated public void onRoutesRemoved(java.util.List<android.media.MediaRoute2Info> p0) {
        }
        public void onRoutesUpdated(java.util.List<android.media.MediaRoute2Info> p0) {
        }
    }
    /** The system routing session's controller; AOSP never releases it. */
    public class RoutingController {
        RoutingController() {
        }
        public void deselectRoute(android.media.MediaRoute2Info p0) {
            java.util.Objects.requireNonNull(p0, "route must not be null");
            // Not deselectable (AOSP logs and ignores it).
        }
        public android.os.Bundle getControlHints() {
            return null;
        }
        public java.util.List<android.media.MediaRoute2Info> getDeselectableRoutes() {
            return new java.util.ArrayList<>();
        }
        public String getId() {
            return SYSTEM_SESSION_ID;
        }
        public android.media.RoutingSessionInfo getRoutingSessionInfo() {
            return new RoutingSessionInfo.Builder(SYSTEM_SESSION_ID, "")
                    .addSelectedRoute(DEVICE_ROUTE_ID)
                    .setVolumeHandling(MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE)
                    .setVolume(getVolume())
                    .setVolumeMax(getVolumeMax())
                    .build();
        }
        public java.util.List<android.media.MediaRoute2Info> getSelectableRoutes() {
            return new java.util.ArrayList<>();
        }
        public java.util.List<android.media.MediaRoute2Info> getSelectedRoutes() {
            return new java.util.ArrayList<>(java.util.List.of(deviceRoute()));
        }
        public java.util.List<android.media.MediaRoute2Info> getTransferableRoutes() {
            return new java.util.ArrayList<>();
        }
        public int getVolume() {
            return AudioManager.get().getStreamVolume(AudioManager.STREAM_MUSIC);
        }
        public int getVolumeHandling() {
            return MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE;
        }
        public int getVolumeMax() {
            return AudioManager.get().getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        }
        public boolean isReleased() {
            return false;
        }
        public void release() {
            // The system controller is never released.
        }
        public void selectRoute(android.media.MediaRoute2Info p0) {
            java.util.Objects.requireNonNull(p0, "route must not be null");
            // Not selectable (AOSP logs and ignores it).
        }
        public void setVolume(int p0) {
            // AOSP's system provider ignores session volume: apps use AudioManager.
        }
        public boolean wasTransferInitiatedBySelf() {
            return false;
        }
    }
    public static final class ScanRequest {
        private final boolean mScreenOffScan;
        ScanRequest(boolean screenOffScan) {
            mScreenOffScan = screenOffScan;
        }
        public boolean isScreenOffScan() {
            return mScreenOffScan;
        }
        public static final class Builder {
            private boolean mScreenOffScan;
            public Builder() {
            }
            public android.media.MediaRouter2.ScanRequest build() {
                return new ScanRequest(mScreenOffScan);
            }
            public android.media.MediaRouter2.ScanRequest.Builder setScreenOffScan(boolean p0) {
                mScreenOffScan = p0;
                return this;
            }
        }
    }
    public static final class ScanToken {
        ScanToken() {
        }
    }
    public abstract static class TransferCallback {
        public TransferCallback() {
        }
        public void onStop(android.media.MediaRouter2.RoutingController p0) {
        }
        public void onTransfer(android.media.MediaRouter2.RoutingController p0, android.media.MediaRouter2.RoutingController p1) {
        }
        public void onTransferFailure(android.media.MediaRoute2Info p0) {
        }
    }
}
