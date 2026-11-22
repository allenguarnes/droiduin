package android.media;

/**
 * Inert media router: no route providers run (no casting, no other outputs), so there are no
 * routes and no routing sessions; callbacks are accepted and never called.
 */
public final class MediaRouter2 {
    private static final MediaRouter2 INSTANCE = new MediaRouter2();
    private volatile android.media.RouteListingPreference mRouteListingPreference;

    MediaRouter2() {
    }
    public void cancelScanRequest(android.media.MediaRouter2.ScanToken p0) {
        java.util.Objects.requireNonNull(p0, "token must not be null");
    }
    public android.media.MediaRouter2.RoutingController getController(String p0) {
        return null;
    }
    /** Empty: there are no routing sessions (AOSP lists at least the system one). */
    public java.util.List<android.media.MediaRouter2.RoutingController> getControllers() {
        return new java.util.ArrayList<>();
    }
    public static android.media.MediaRouter2 getInstance(android.content.Context p0) {
        java.util.Objects.requireNonNull(p0, "context must not be null");
        return INSTANCE;
    }
    public static android.media.MediaRouter2 getInstance(android.content.Context p0, String p1, java.util.concurrent.Executor p2, Runnable p3) {
        throw new droiduin.NotImplemented("android.media.MediaRouter2#getInstance(android.content.Context,java.lang.String,java.util.concurrent.Executor,java.lang.Runnable)");
    }
    public android.media.RouteListingPreference getRouteListingPreference() {
        return mRouteListingPreference;
    }
    public java.util.List<android.media.MediaRoute2Info> getRoutes() {
        return new java.util.ArrayList<>();
    }
    public android.media.MediaRouter2.RoutingController getSystemController() {
        throw new droiduin.NotImplemented("android.media.MediaRouter2#getSystemController()");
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
        throw new droiduin.NotImplemented("android.media.MediaRouter2#setRouteVolume(android.media.MediaRoute2Info,int)");
    }
    /** False: there is no output switcher. */
    public boolean showSystemOutputSwitcher() {
        return false;
    }
    public void stop() {
        // No controllers to release.
    }
    public void transferTo(android.media.MediaRoute2Info p0) {
        throw new droiduin.NotImplemented("android.media.MediaRouter2#transferTo(android.media.MediaRoute2Info)");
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
    public class RoutingController {
        RoutingController() {
        }
        public void deselectRoute(android.media.MediaRoute2Info p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#deselectRoute(android.media.MediaRoute2Info)");
        }
        public android.os.Bundle getControlHints() {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#getControlHints()");
        }
        public java.util.List<android.media.MediaRoute2Info> getDeselectableRoutes() {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#getDeselectableRoutes()");
        }
        public String getId() {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#getId()");
        }
        public android.media.RoutingSessionInfo getRoutingSessionInfo() {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#getRoutingSessionInfo()");
        }
        public java.util.List<android.media.MediaRoute2Info> getSelectableRoutes() {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#getSelectableRoutes()");
        }
        public java.util.List<android.media.MediaRoute2Info> getSelectedRoutes() {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#getSelectedRoutes()");
        }
        public java.util.List<android.media.MediaRoute2Info> getTransferableRoutes() {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#getTransferableRoutes()");
        }
        public int getVolume() {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#getVolume()");
        }
        public int getVolumeHandling() {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#getVolumeHandling()");
        }
        public int getVolumeMax() {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#getVolumeMax()");
        }
        public boolean isReleased() {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#isReleased()");
        }
        public void release() {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#release()");
        }
        public void selectRoute(android.media.MediaRoute2Info p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#selectRoute(android.media.MediaRoute2Info)");
        }
        public void setVolume(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#setVolume(int)");
        }
        public boolean wasTransferInitiatedBySelf() {
            throw new droiduin.NotImplemented("android.media.MediaRouter2.RoutingController#wasTransferInitiatedBySelf()");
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
