package android.media;

/**
 * Minimal media router: one system category holding one route, the device's own output,
 * always selected. No other routes are ever discovered, so callbacks are never called; user
 * routes and groups are not available.
 */
public class MediaRouter {
    public static final int CALLBACK_FLAG_PERFORM_ACTIVE_SCAN = 1;
    public static final int CALLBACK_FLAG_UNFILTERED_EVENTS = 2;
    public static final int ROUTE_TYPE_LIVE_AUDIO = 1;
    public static final int ROUTE_TYPE_LIVE_VIDEO = 2;
    public static final int ROUTE_TYPE_USER = 8388608;
    private static final MediaRouter INSTANCE = new MediaRouter();
    private final RouteCategory mSystemCategory = new RouteCategory("System",
            ROUTE_TYPE_LIVE_AUDIO | ROUTE_TYPE_LIVE_VIDEO);
    private final RouteInfo mDefaultRoute = new RouteInfo(mSystemCategory, "Device",
            ROUTE_TYPE_LIVE_AUDIO | ROUTE_TYPE_LIVE_VIDEO);

    MediaRouter() {
    }

    /** The process's router, for the {@code media_router} service. */
    @droiduin.Internal
    public static MediaRouter get() {
        return INSTANCE;
    }
    public void addCallback(int p0, android.media.MediaRouter.Callback p1) {
        addCallback(p0, p1, 0);
    }
    public void addCallback(int p0, android.media.MediaRouter.Callback p1, int p2) {
        // The routes never change.
    }
    public void addUserRoute(android.media.MediaRouter.UserRouteInfo p0) {
        throw new droiduin.NotImplemented("android.media.MediaRouter#addUserRoute(android.media.MediaRouter.UserRouteInfo)");
    }
    public void clearUserRoutes() {
        throw new droiduin.NotImplemented("android.media.MediaRouter#clearUserRoutes()");
    }
    public android.media.MediaRouter.RouteCategory createRouteCategory(CharSequence p0, boolean p1) {
        throw new droiduin.NotImplemented("android.media.MediaRouter#createRouteCategory(java.lang.CharSequence,boolean)");
    }
    public android.media.MediaRouter.RouteCategory createRouteCategory(int p0, boolean p1) {
        throw new droiduin.NotImplemented("android.media.MediaRouter#createRouteCategory(int,boolean)");
    }
    public android.media.MediaRouter.UserRouteInfo createUserRoute(android.media.MediaRouter.RouteCategory p0) {
        throw new droiduin.NotImplemented("android.media.MediaRouter#createUserRoute(android.media.MediaRouter.RouteCategory)");
    }
    public android.media.MediaRouter.RouteCategory getCategoryAt(int p0) {
        if (p0 != 0) {
            throw new IndexOutOfBoundsException("index " + p0 + ", size 1");
        }
        return mSystemCategory;
    }
    public int getCategoryCount() {
        return 1;
    }
    public android.media.MediaRouter.RouteInfo getDefaultRoute() {
        return mDefaultRoute;
    }
    public android.media.MediaRouter.RouteInfo getRouteAt(int p0) {
        if (p0 != 0) {
            throw new IndexOutOfBoundsException("index " + p0 + ", size 1");
        }
        return mDefaultRoute;
    }
    public int getRouteCount() {
        return 1;
    }
    /** AOSP: the device route, except for user routes (there are none). */
    public android.media.MediaRouter.RouteInfo getSelectedRoute(int p0) {
        return p0 == ROUTE_TYPE_USER ? null : mDefaultRoute;
    }
    public void removeCallback(android.media.MediaRouter.Callback p0) {
    }
    public void removeUserRoute(android.media.MediaRouter.UserRouteInfo p0) {
        throw new droiduin.NotImplemented("android.media.MediaRouter#removeUserRoute(android.media.MediaRouter.UserRouteInfo)");
    }
    public void selectRoute(int p0, android.media.MediaRouter.RouteInfo p1) {
        if (p1 == null) {
            throw new IllegalArgumentException("Route cannot be null.");
        }
        // The device route is the only route and always selected.
    }
    public abstract static class Callback {
        public Callback() {
        }
        public abstract void onRouteAdded(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1);
        public abstract void onRouteChanged(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1);
        public abstract void onRouteGrouped(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1, android.media.MediaRouter.RouteGroup p2, int p3);
        public void onRoutePresentationDisplayChanged(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.Callback#onRoutePresentationDisplayChanged(android.media.MediaRouter,android.media.MediaRouter.RouteInfo)");
        }
        public abstract void onRouteRemoved(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1);
        public abstract void onRouteSelected(android.media.MediaRouter p0, int p1, android.media.MediaRouter.RouteInfo p2);
        public abstract void onRouteUngrouped(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1, android.media.MediaRouter.RouteGroup p2);
        public abstract void onRouteUnselected(android.media.MediaRouter p0, int p1, android.media.MediaRouter.RouteInfo p2);
        public abstract void onRouteVolumeChanged(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1);
    }
    public static class RouteCategory {
        private final CharSequence mName;
        private final int mTypes;
        RouteCategory(CharSequence name, int types) {
            mName = name;
            mTypes = types;
        }
        public CharSequence getName() {
            return mName;
        }
        public CharSequence getName(android.content.Context p0) {
            return mName;
        }
        public java.util.List<android.media.MediaRouter.RouteInfo> getRoutes(java.util.List<android.media.MediaRouter.RouteInfo> p0) {
            if (p0 == null) {
                p0 = new java.util.ArrayList<>();
            } else {
                p0.clear();
            }
            if (this == INSTANCE.mSystemCategory) {
                p0.add(INSTANCE.mDefaultRoute);
            }
            return p0;
        }
        public int getSupportedTypes() {
            return mTypes;
        }
        public boolean isGroupable() {
            return false;
        }
    }
    public static class RouteGroup extends android.media.MediaRouter.RouteInfo {
        RouteGroup() {
        }
        public void addRoute(android.media.MediaRouter.RouteInfo p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.RouteGroup#addRoute(android.media.MediaRouter.RouteInfo)");
        }
        public void addRoute(android.media.MediaRouter.RouteInfo p0, int p1) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.RouteGroup#addRoute(android.media.MediaRouter.RouteInfo,int)");
        }
        public android.media.MediaRouter.RouteInfo getRouteAt(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.RouteGroup#getRouteAt(int)");
        }
        public int getRouteCount() {
            throw new droiduin.NotImplemented("android.media.MediaRouter.RouteGroup#getRouteCount()");
        }
        public void removeRoute(android.media.MediaRouter.RouteInfo p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.RouteGroup#removeRoute(android.media.MediaRouter.RouteInfo)");
        }
        public void removeRoute(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.RouteGroup#removeRoute(int)");
        }
        public void setIconDrawable(android.graphics.drawable.Drawable p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.RouteGroup#setIconDrawable(android.graphics.drawable.Drawable)");
        }
        public void setIconResource(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.RouteGroup#setIconResource(int)");
        }
    }
    public static class RouteInfo {
        public static final int DEVICE_TYPE_BLUETOOTH = 3;
        public static final int DEVICE_TYPE_SPEAKER = 2;
        public static final int DEVICE_TYPE_TV = 1;
        public static final int DEVICE_TYPE_UNKNOWN = 0;
        public static final int PLAYBACK_TYPE_LOCAL = 0;
        public static final int PLAYBACK_TYPE_REMOTE = 1;
        public static final int PLAYBACK_VOLUME_FIXED = 0;
        public static final int PLAYBACK_VOLUME_VARIABLE = 1;
        private RouteCategory mCategory;
        private CharSequence mName;
        private int mSupportedTypes;
        private volatile Object mTag;
        RouteInfo() {
        }
        RouteInfo(RouteCategory category, CharSequence name, int supportedTypes) {
            mCategory = category;
            mName = name;
            mSupportedTypes = supportedTypes;
        }
        public android.media.MediaRouter.RouteCategory getCategory() {
            return mCategory;
        }
        public CharSequence getDescription() {
            return null;
        }
        public int getDeviceType() {
            return DEVICE_TYPE_SPEAKER;
        }
        public android.media.MediaRouter.RouteGroup getGroup() {
            return null;
        }
        public android.graphics.drawable.Drawable getIconDrawable() {
            return null;
        }
        public CharSequence getName() {
            return mName;
        }
        public CharSequence getName(android.content.Context p0) {
            return mName;
        }
        public int getPlaybackStream() {
            return AudioManager.STREAM_MUSIC;
        }
        public int getPlaybackType() {
            return PLAYBACK_TYPE_LOCAL;
        }
        public android.view.Display getPresentationDisplay() {
            return null;
        }
        public CharSequence getStatus() {
            return null;
        }
        public int getSupportedTypes() {
            return mSupportedTypes;
        }
        public Object getTag() {
            return mTag;
        }
        // ponytail: the device route reports fixed volume; tie it to AudioManager's music
        // stream (AOSP: variable) when apps need a route volume slider.
        public int getVolume() {
            return 0;
        }
        public int getVolumeHandling() {
            return PLAYBACK_VOLUME_FIXED;
        }
        public int getVolumeMax() {
            return 0;
        }
        public boolean isConnecting() {
            return false;
        }
        public boolean isEnabled() {
            return true;
        }
        public void requestSetVolume(int p0) {
            // Fixed volume.
        }
        public void requestUpdateVolume(int p0) {
            // Fixed volume.
        }
        public void setTag(Object p0) {
            mTag = p0;
        }
    }
    public static class SimpleCallback extends android.media.MediaRouter.Callback {
        public SimpleCallback() {
        }
        public void onRouteAdded(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1) {
        }
        public void onRouteChanged(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1) {
        }
        public void onRouteGrouped(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1, android.media.MediaRouter.RouteGroup p2, int p3) {
        }
        public void onRouteRemoved(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1) {
        }
        public void onRouteSelected(android.media.MediaRouter p0, int p1, android.media.MediaRouter.RouteInfo p2) {
        }
        public void onRouteUngrouped(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1, android.media.MediaRouter.RouteGroup p2) {
        }
        public void onRouteUnselected(android.media.MediaRouter p0, int p1, android.media.MediaRouter.RouteInfo p2) {
        }
        public void onRouteVolumeChanged(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1) {
        }
    }
    public static class UserRouteInfo extends android.media.MediaRouter.RouteInfo {
        UserRouteInfo() {
        }
        public android.media.RemoteControlClient getRemoteControlClient() {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#getRemoteControlClient()");
        }
        public void setDescription(CharSequence p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#setDescription(java.lang.CharSequence)");
        }
        public void setIconDrawable(android.graphics.drawable.Drawable p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#setIconDrawable(android.graphics.drawable.Drawable)");
        }
        public void setIconResource(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#setIconResource(int)");
        }
        public void setName(CharSequence p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#setName(java.lang.CharSequence)");
        }
        public void setName(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#setName(int)");
        }
        public void setPlaybackStream(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#setPlaybackStream(int)");
        }
        public void setPlaybackType(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#setPlaybackType(int)");
        }
        public void setRemoteControlClient(android.media.RemoteControlClient p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#setRemoteControlClient(android.media.RemoteControlClient)");
        }
        public void setStatus(CharSequence p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#setStatus(java.lang.CharSequence)");
        }
        public void setVolume(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#setVolume(int)");
        }
        public void setVolumeCallback(android.media.MediaRouter.VolumeCallback p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#setVolumeCallback(android.media.MediaRouter.VolumeCallback)");
        }
        public void setVolumeHandling(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#setVolumeHandling(int)");
        }
        public void setVolumeMax(int p0) {
            throw new droiduin.NotImplemented("android.media.MediaRouter.UserRouteInfo#setVolumeMax(int)");
        }
    }
    public abstract static class VolumeCallback {
        public VolumeCallback() {
        }
        public abstract void onVolumeSetRequest(android.media.MediaRouter.RouteInfo p0, int p1);
        public abstract void onVolumeUpdateRequest(android.media.MediaRouter.RouteInfo p0, int p1);
    }
}
