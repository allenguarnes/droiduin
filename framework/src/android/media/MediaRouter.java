package android.media;

/**
 * Minimal media router: one system category holding one route, the device's own output.
 * No other system routes are ever discovered. Apps may add user routes (their own remote
 * playback targets, such as Spotify Connect devices) in their own categories, select them and
 * forward volume requests to them, with the callbacks AOSP sends; route groups are not
 * available.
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

    /** User routes the app added, in order. */
    private final java.util.ArrayList<UserRouteInfo> mUserRoutes = new java.util.ArrayList<>();
    private final java.util.concurrent.CopyOnWriteArrayList<CallbackRecord> mCallbacks =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    private RouteInfo mSelected = mDefaultRoute;

    /** A callback and the route types it wants (AOSP CallbackInfo). */
    private record CallbackRecord(int types, int flags, Callback cb) {
        boolean wants(RouteInfo route) {
            return (flags & CALLBACK_FLAG_UNFILTERED_EVENTS) != 0
                    || (types & route.mSupportedTypes) != 0;
        }
    }

    MediaRouter() {
    }

    private interface Dispatch {
        void to(Callback cb);
    }

    private void dispatch(RouteInfo route, Dispatch d) {
        for (CallbackRecord r : mCallbacks) {
            if (r.wants(route)) {
                d.to(r.cb());
            }
        }
    }

    /** {@code onRouteChanged} for a user route's new attributes, when it was added. */
    private void routeChanged(RouteInfo route) {
        boolean added;
        synchronized (this) {
            added = route instanceof UserRouteInfo u && mUserRoutes.contains(u);
        }
        if (added) {
            dispatch(route, cb -> cb.onRouteChanged(this, route));
        }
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
        for (CallbackRecord r : mCallbacks) {
            if (r.cb() == p1) {
                mCallbacks.remove(r);
                p0 |= r.types();
                p2 |= r.flags();
            }
        }
        mCallbacks.add(new CallbackRecord(p0, p2, p1));
    }
    public void addUserRoute(android.media.MediaRouter.UserRouteInfo p0) {
        synchronized (this) {
            if (mUserRoutes.contains(p0)) {
                return;
            }
            mUserRoutes.add(p0);
        }
        dispatch(p0, cb -> cb.onRouteAdded(this, p0));
    }
    public void clearUserRoutes() {
        java.util.List<UserRouteInfo> routes;
        synchronized (this) {
            routes = new java.util.ArrayList<>(mUserRoutes);
        }
        for (UserRouteInfo route : routes) {
            removeUserRoute(route);
        }
    }
    public android.media.MediaRouter.RouteCategory createRouteCategory(CharSequence p0, boolean p1) {
        return new RouteCategory(p0, 0, ROUTE_TYPE_USER, p1);
    }
    public android.media.MediaRouter.RouteCategory createRouteCategory(int p0, boolean p1) {
        return new RouteCategory(null, p0, ROUTE_TYPE_USER, p1);
    }
    public android.media.MediaRouter.UserRouteInfo createUserRoute(android.media.MediaRouter.RouteCategory p0) {
        return new UserRouteInfo(p0);
    }
    /** The categories with routes: the system one, then those of the user routes. */
    private synchronized java.util.List<RouteCategory> categories() {
        java.util.ArrayList<RouteCategory> out = new java.util.ArrayList<>();
        out.add(mSystemCategory);
        for (UserRouteInfo route : mUserRoutes) {
            if (!out.contains(route.mCategory)) {
                out.add(route.mCategory);
            }
        }
        return out;
    }
    public android.media.MediaRouter.RouteCategory getCategoryAt(int p0) {
        return categories().get(p0);
    }
    public int getCategoryCount() {
        return categories().size();
    }
    public android.media.MediaRouter.RouteInfo getDefaultRoute() {
        return mDefaultRoute;
    }
    public synchronized android.media.MediaRouter.RouteInfo getRouteAt(int p0) {
        return p0 == 0 ? mDefaultRoute : mUserRoutes.get(p0 - 1);
    }
    public synchronized int getRouteCount() {
        return 1 + mUserRoutes.size();
    }
    /** AOSP: the selected route if it has one of the types, else the device route (none for user routes). */
    public synchronized android.media.MediaRouter.RouteInfo getSelectedRoute(int p0) {
        if ((mSelected.mSupportedTypes & p0) != 0) {
            return mSelected;
        }
        return p0 == ROUTE_TYPE_USER ? null : mDefaultRoute;
    }
    public void removeCallback(android.media.MediaRouter.Callback p0) {
        for (CallbackRecord r : mCallbacks) {
            if (r.cb() == p0) {
                mCallbacks.remove(r);
            }
        }
    }
    public void removeUserRoute(android.media.MediaRouter.UserRouteInfo p0) {
        boolean selected;
        synchronized (this) {
            if (!mUserRoutes.remove(p0)) {
                return;
            }
            selected = mSelected == p0;
        }
        if (selected) {
            selectRoute(ROUTE_TYPE_LIVE_AUDIO | ROUTE_TYPE_LIVE_VIDEO | ROUTE_TYPE_USER,
                    mDefaultRoute);
        }
        dispatch(p0, cb -> cb.onRouteRemoved(this, p0));
    }
    public void selectRoute(int p0, android.media.MediaRouter.RouteInfo p1) {
        if (p1 == null) {
            throw new IllegalArgumentException("Route cannot be null.");
        }
        RouteInfo old;
        synchronized (this) {
            if (p1 != mDefaultRoute && !mUserRoutes.contains(p1)) {
                return; // Not a route of this router.
            }
            if (mSelected == p1) {
                return;
            }
            old = mSelected;
            mSelected = p1;
        }
        int types = old.mSupportedTypes & p0;
        dispatch(old, cb -> cb.onRouteUnselected(this, types, old));
        dispatch(p1, cb -> cb.onRouteSelected(this, p1.mSupportedTypes & p0, p1));
    }
    public abstract static class Callback {
        public Callback() {
        }
        public abstract void onRouteAdded(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1);
        public abstract void onRouteChanged(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1);
        public abstract void onRouteGrouped(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1, android.media.MediaRouter.RouteGroup p2, int p3);
        public void onRoutePresentationDisplayChanged(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1) {
        }
        public abstract void onRouteRemoved(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1);
        public abstract void onRouteSelected(android.media.MediaRouter p0, int p1, android.media.MediaRouter.RouteInfo p2);
        public abstract void onRouteUngrouped(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1, android.media.MediaRouter.RouteGroup p2);
        public abstract void onRouteUnselected(android.media.MediaRouter p0, int p1, android.media.MediaRouter.RouteInfo p2);
        public abstract void onRouteVolumeChanged(android.media.MediaRouter p0, android.media.MediaRouter.RouteInfo p1);
    }
    public static class RouteCategory {
        private final CharSequence mName;
        private final int mNameResId;
        private final int mTypes;
        private final boolean mGroupable;
        RouteCategory(CharSequence name, int types) {
            this(name, 0, types, false);
        }
        RouteCategory(CharSequence name, int nameResId, int types, boolean groupable) {
            mName = name;
            mNameResId = nameResId;
            mTypes = types;
            mGroupable = groupable;
        }
        public CharSequence getName() {
            return getName(android.app.ActivityThread.currentApplication());
        }
        public CharSequence getName(android.content.Context p0) {
            return mNameResId != 0 && p0 != null ? p0.getText(mNameResId) : mName;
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
            synchronized (INSTANCE) {
                for (UserRouteInfo route : INSTANCE.mUserRoutes) {
                    if (route.mCategory == this) {
                        p0.add(route);
                    }
                }
            }
            return p0;
        }
        public int getSupportedTypes() {
            return mTypes;
        }
        public boolean isGroupable() {
            return mGroupable;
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
        RouteCategory mCategory;
        CharSequence mName;
        int mNameResId;
        int mSupportedTypes;
        private volatile Object mTag;
        CharSequence mDescription;
        CharSequence mStatus;
        android.graphics.drawable.Drawable mIcon;
        int mPlaybackType = PLAYBACK_TYPE_LOCAL;
        int mPlaybackStream = AudioManager.STREAM_MUSIC;
        int mVolume;
        int mVolumeMax;
        int mVolumeHandling = PLAYBACK_VOLUME_FIXED;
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
            return mDescription;
        }
        public int getDeviceType() {
            return DEVICE_TYPE_SPEAKER;
        }
        public android.media.MediaRouter.RouteGroup getGroup() {
            return null;
        }
        public android.graphics.drawable.Drawable getIconDrawable() {
            return mIcon;
        }
        public CharSequence getName() {
            return getName(android.app.ActivityThread.currentApplication());
        }
        public CharSequence getName(android.content.Context p0) {
            return mNameResId != 0 && p0 != null ? p0.getText(mNameResId) : mName;
        }
        public int getPlaybackStream() {
            return mPlaybackStream;
        }
        public int getPlaybackType() {
            return mPlaybackType;
        }
        public android.view.Display getPresentationDisplay() {
            return null;
        }
        public CharSequence getStatus() {
            return mStatus;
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
            return mVolume;
        }
        public int getVolumeHandling() {
            return mVolumeHandling;
        }
        public int getVolumeMax() {
            return mVolumeMax;
        }
        public boolean isConnecting() {
            return false;
        }
        public boolean isEnabled() {
            return true;
        }
        /** A user route forwards it to its volume callback; the device route is fixed. */
        public void requestSetVolume(int p0) {
            if (this instanceof UserRouteInfo u && u.mVolumeCallback != null) {
                u.mVolumeCallback.onVolumeSetRequest(this, p0);
            }
        }
        public void requestUpdateVolume(int p0) {
            if (this instanceof UserRouteInfo u && u.mVolumeCallback != null) {
                u.mVolumeCallback.onVolumeUpdateRequest(this, p0);
            }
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
        private android.media.RemoteControlClient mRcc;
        VolumeCallback mVolumeCallback;
        UserRouteInfo() {
        }
        UserRouteInfo(RouteCategory category) {
            // AOSP: a user route plays remotely, at fixed volume until told otherwise.
            super(category, null, ROUTE_TYPE_USER);
            mPlaybackType = PLAYBACK_TYPE_REMOTE;
        }
        private void changed() {
            INSTANCE.routeChanged(this);
        }
        public android.media.RemoteControlClient getRemoteControlClient() {
            return mRcc;
        }
        public void setDescription(CharSequence p0) {
            mDescription = p0;
            changed();
        }
        public void setIconDrawable(android.graphics.drawable.Drawable p0) {
            mIcon = p0;
        }
        public void setIconResource(int p0) {
            android.app.Application app = android.app.ActivityThread.currentApplication();
            setIconDrawable(app != null ? app.getDrawable(p0) : null);
        }
        public void setName(CharSequence p0) {
            mName = p0;
            mNameResId = 0;
            changed();
        }
        public void setName(int p0) {
            mNameResId = p0;
            mName = null;
            changed();
        }
        public void setPlaybackStream(int p0) {
            mPlaybackStream = p0;
        }
        public void setPlaybackType(int p0) {
            mPlaybackType = p0;
        }
        public void setRemoteControlClient(android.media.RemoteControlClient p0) {
            mRcc = p0;
        }
        public void setStatus(CharSequence p0) {
            mStatus = p0;
            changed();
        }
        public void setVolume(int p0) {
            int volume = Math.max(0, Math.min(p0, mVolumeMax));
            if (volume != mVolume) {
                mVolume = volume;
                INSTANCE.dispatch(this, cb -> cb.onRouteVolumeChanged(INSTANCE, this));
            }
        }
        public void setVolumeCallback(android.media.MediaRouter.VolumeCallback p0) {
            mVolumeCallback = p0;
        }
        public void setVolumeHandling(int p0) {
            mVolumeHandling = p0;
        }
        public void setVolumeMax(int p0) {
            mVolumeMax = p0;
        }
    }
    public abstract static class VolumeCallback {
        public VolumeCallback() {
        }
        public abstract void onVolumeSetRequest(android.media.MediaRouter.RouteInfo p0, int p1);
        public abstract void onVolumeUpdateRequest(android.media.MediaRouter.RouteInfo p0, int p1);
    }
}
