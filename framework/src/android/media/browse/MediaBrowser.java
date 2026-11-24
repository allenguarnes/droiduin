package android.media.browse;

/**
 * Browses a MediaBrowserService. Services run in the app's own process here, so the browser
 * binds the service and calls it through droiduin.media.BrowserLink (no IMediaBrowserService);
 * callbacks run on the thread that created the browser, as in AOSP. A service in another
 * process (another app) can't be reached: the connection fails.
 */
public final class MediaBrowser {
    public static final String EXTRA_PAGE = "android.media.browse.extra.PAGE";
    public static final String EXTRA_PAGE_SIZE = "android.media.browse.extra.PAGE_SIZE";

    // AOSP's CONNECT_STATE_* values.
    private static final int DISCONNECTED = 1;
    private static final int CONNECTING = 2;
    private static final int CONNECTED = 3;
    private static final int SUSPENDED = 4;

    private final android.content.Context mContext;
    private final android.content.ComponentName mServiceComponent;
    private final ConnectionCallback mCallback;
    private final android.os.Bundle mRootHints;
    private final android.os.Handler mHandler;
    private final android.os.Handler mServiceHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    /** parentId -> (options or null -> callback), in subscription order. */
    private final java.util.Map<String, java.util.Map<android.os.Bundle, SubscriptionCallback>>
            mSubscriptions = new java.util.LinkedHashMap<>();
    private final java.util.function.BiConsumer<String, android.os.Bundle> mChanged =
            this::childrenChanged;
    private int mState = DISCONNECTED;
    private android.content.ServiceConnection mConnection;
    private droiduin.media.BrowserLink mLink;
    private String mRootId;
    private android.os.Bundle mExtras;
    private android.media.session.MediaSession.Token mToken;

    public MediaBrowser(android.content.Context p0, android.content.ComponentName p1, android.media.browse.MediaBrowser.ConnectionCallback p2, android.os.Bundle p3) {
        if (p0 == null) {
            throw new IllegalArgumentException("context must not be null");
        }
        if (p1 == null) {
            throw new IllegalArgumentException("service component must not be null");
        }
        if (p2 == null) {
            throw new IllegalArgumentException("connection callback must not be null");
        }
        mContext = p0;
        mServiceComponent = p1;
        mCallback = p2;
        mRootHints = p3 == null ? null : new android.os.Bundle(p3);
        android.os.Looper looper = android.os.Looper.myLooper();
        mHandler = new android.os.Handler(looper != null ? looper
                : android.os.Looper.getMainLooper());
    }
    public void connect() {
        if (mState != DISCONNECTED) {
            throw new IllegalStateException("connect() called while neither disconnecting nor"
                    + " disconnected (state=" + mState + ")");
        }
        mState = CONNECTING;
        android.content.ServiceConnection connection = new android.content.ServiceConnection() {
            @Override
            public void onServiceConnected(android.content.ComponentName name,
                    android.os.IBinder service) {
                mHandler.post(() -> linked(this, service));
            }

            @Override
            public void onServiceDisconnected(android.content.ComponentName name) {
                mHandler.post(() -> {
                    if (mConnection == this && mState == CONNECTED) {
                        dropLink();
                        mState = SUSPENDED;
                        mCallback.onConnectionSuspended();
                    }
                });
            }
        };
        mConnection = connection;
        android.content.Intent intent =
                new android.content.Intent(android.service.media.MediaBrowserService.SERVICE_INTERFACE)
                        .setComponent(mServiceComponent);
        boolean bound;
        try {
            bound = mContext.bindService(intent, connection, android.content.Context.BIND_AUTO_CREATE);
        } catch (RuntimeException e) {
            bound = false;
        }
        if (!bound) {
            mHandler.post(() -> {
                if (mConnection == connection) {
                    failed();
                }
            });
        }
    }

    /** The service bound: ask it for a root on its main thread. */
    private void linked(android.content.ServiceConnection connection, android.os.IBinder binder) {
        if (mConnection != connection || mState != CONNECTING) {
            return;
        }
        if (!(binder instanceof droiduin.media.BrowserLink link)) {
            failed();
            return;
        }
        mServiceHandler.post(() -> {
            android.service.media.MediaBrowserService.BrowserRoot root =
                    link.connect(mContext.getPackageName(), mRootHints);
            android.media.session.MediaSession.Token token = link.sessionToken();
            mHandler.post(() -> {
                if (mConnection != connection || mState != CONNECTING) {
                    return;
                }
                if (root == null) {
                    failed();
                    return;
                }
                mLink = link;
                mRootId = root.getRootId();
                mExtras = root.getExtras();
                mToken = token;
                mState = CONNECTED;
                link.addChildrenChangedListener(mChanged);
                // Subscriptions made before connecting load now; ones onConnected makes load
                // themselves.
                java.util.List<Runnable> pending = new java.util.ArrayList<>();
                mSubscriptions.forEach((parent, subs) -> subs.forEach(
                        (options, cb) -> pending.add(() -> load(parent, options, cb))));
                mCallback.onConnected();
                pending.forEach(Runnable::run);
            });
        });
    }

    private void failed() {
        unbind();
        mState = DISCONNECTED;
        mCallback.onConnectionFailed();
    }

    private void dropLink() {
        if (mLink != null) {
            mLink.removeChildrenChangedListener(mChanged);
            mLink = null;
        }
        mRootId = null;
        mExtras = null;
        mToken = null;
    }

    private void unbind() {
        android.content.ServiceConnection c = mConnection;
        mConnection = null;
        if (c != null) {
            try {
                mContext.unbindService(c);
            } catch (RuntimeException ignored) {
                // Never bound.
            }
        }
    }

    /** Loads {@code parentId}'s children for one subscription. */
    private void load(String parentId, android.os.Bundle options, SubscriptionCallback cb) {
        droiduin.media.BrowserLink link = mLink;
        mServiceHandler.post(() -> link.loadChildren(parentId, options, items -> mHandler.post(
                () -> {
                    java.util.Map<android.os.Bundle, SubscriptionCallback> subs =
                            mSubscriptions.get(parentId);
                    if (mLink != link || subs == null || subs.get(options) != cb) {
                        return;
                    }
                    if (items == null) {
                        if (options == null) {
                            cb.onError(parentId);
                        } else {
                            cb.onError(parentId, options);
                        }
                    } else if (options == null) {
                        cb.onChildrenLoaded(parentId, items);
                    } else {
                        cb.onChildrenLoaded(parentId, items, options);
                    }
                })));
    }

    private void childrenChanged(String parentId, android.os.Bundle options) {
        mHandler.post(() -> {
            java.util.Map<android.os.Bundle, SubscriptionCallback> subs =
                    mSubscriptions.get(parentId);
            if (mState == CONNECTED && subs != null) {
                subs.forEach((o, cb) -> load(parentId, o, cb));
            }
        });
    }

    private void checkConnected(String call) {
        if (mState != CONNECTED) {
            throw new IllegalStateException(call + " called while not connected (state="
                    + mState + ")");
        }
    }
    public void disconnect() {
        dropLink();
        unbind();
        mState = DISCONNECTED;
    }
    public android.os.Bundle getExtras() {
        checkConnected("getExtras()");
        return mExtras;
    }
    public void getItem(String p0, android.media.browse.MediaBrowser.ItemCallback p1) {
        if (p0 == null || p0.isEmpty()) {
            throw new IllegalArgumentException("mediaId cannot be empty.");
        }
        if (p1 == null) {
            throw new IllegalArgumentException("cb cannot be null.");
        }
        droiduin.media.BrowserLink link = mLink;
        if (mState != CONNECTED || link == null) {
            mHandler.post(() -> p1.onError(p0));
            return;
        }
        mServiceHandler.post(() -> link.loadItem(p0, item -> mHandler.post(() -> {
            if (item == null) {
                p1.onError(p0);
            } else {
                p1.onItemLoaded(item);
            }
        })));
    }
    public String getRoot() {
        checkConnected("getRoot()");
        return mRootId;
    }
    public android.content.ComponentName getServiceComponent() {
        checkConnected("getServiceComponent()");
        return mServiceComponent;
    }
    public android.media.session.MediaSession.Token getSessionToken() {
        checkConnected("getSessionToken()");
        return mToken;
    }
    public boolean isConnected() {
        return mState == CONNECTED;
    }
    public void subscribe(String p0, android.media.browse.MediaBrowser.SubscriptionCallback p1) {
        subscribe(p0, null, p1, false);
    }
    public void subscribe(String p0, android.os.Bundle p1, android.media.browse.MediaBrowser.SubscriptionCallback p2) {
        subscribe(p0, p1, p2, true);
    }

    private void subscribe(String parentId, android.os.Bundle options, SubscriptionCallback cb,
            boolean withOptions) {
        if (parentId == null || parentId.isEmpty()) {
            throw new IllegalArgumentException("parentId cannot be empty.");
        }
        if (cb == null) {
            throw new IllegalArgumentException("callback cannot be null");
        }
        if (withOptions && options == null) {
            throw new IllegalArgumentException("options cannot be null");
        }
        android.os.Bundle key = options == null ? null : new android.os.Bundle(options);
        java.util.Map<android.os.Bundle, SubscriptionCallback> subs =
                mSubscriptions.computeIfAbsent(parentId, k -> new java.util.LinkedHashMap<>());
        // A Bundle has no value equality: an equal-looking options bundle replaces its entry.
        subs.keySet().removeIf(o -> o == null ? key == null
                : key != null && o.toString().equals(key.toString()));
        subs.put(key, cb);
        if (mState == CONNECTED) {
            load(parentId, key, cb);
        }
    }
    public void unsubscribe(String p0) {
        if (p0 == null || p0.isEmpty()) {
            throw new IllegalArgumentException("parentId cannot be empty.");
        }
        mSubscriptions.remove(p0);
    }
    public void unsubscribe(String p0, android.media.browse.MediaBrowser.SubscriptionCallback p1) {
        if (p0 == null || p0.isEmpty()) {
            throw new IllegalArgumentException("parentId cannot be empty.");
        }
        if (p1 == null) {
            throw new IllegalArgumentException("callback cannot be null");
        }
        java.util.Map<android.os.Bundle, SubscriptionCallback> subs = mSubscriptions.get(p0);
        if (subs != null) {
            subs.values().removeIf(cb -> cb == p1);
            if (subs.isEmpty()) {
                mSubscriptions.remove(p0);
            }
        }
    }
    public static class ConnectionCallback {
        public ConnectionCallback() {
        }
        public void onConnected() {
        }
        public void onConnectionFailed() {
        }
        public void onConnectionSuspended() {
        }
    }
    public abstract static class ItemCallback {
        public ItemCallback() {
        }
        public void onError(String p0) {
        }
        public void onItemLoaded(android.media.browse.MediaBrowser.MediaItem p0) {
        }
    }
    public static class MediaItem implements android.os.Parcelable {
        public static final android.os.Parcelable.Creator<android.media.browse.MediaBrowser.MediaItem> CREATOR =
                new android.os.Parcelable.Creator<MediaItem>() {
                    @Override
                    public MediaItem createFromParcel(android.os.Parcel in) {
                        int flags = in.readInt();
                        return new MediaItem(
                                android.media.MediaDescription.CREATOR.createFromParcel(in), flags);
                    }

                    @Override
                    public MediaItem[] newArray(int size) {
                        return new MediaItem[size];
                    }
                };
        public static final int FLAG_BROWSABLE = 1;
        public static final int FLAG_PLAYABLE = 2;
        private final int mFlags;
        private final android.media.MediaDescription mDescription;

        public MediaItem(android.media.MediaDescription p0, int p1) {
            if (p0 == null) {
                throw new IllegalArgumentException("description cannot be null");
            }
            if (p0.getMediaId() == null || p0.getMediaId().isEmpty()) {
                throw new IllegalArgumentException("description must have a non-empty media id");
            }
            mFlags = p1;
            mDescription = p0;
        }
        public int describeContents() {
            return 0;
        }
        public android.media.MediaDescription getDescription() {
            return mDescription;
        }
        public int getFlags() {
            return mFlags;
        }
        public String getMediaId() {
            return mDescription.getMediaId();
        }
        public boolean isBrowsable() {
            return (mFlags & FLAG_BROWSABLE) != 0;
        }
        public boolean isPlayable() {
            return (mFlags & FLAG_PLAYABLE) != 0;
        }
        public void writeToParcel(android.os.Parcel p0, int p1) {
            p0.writeInt(mFlags);
            mDescription.writeToParcel(p0, p1);
        }
        @Override
        public String toString() {
            return "MediaItem{mFlags=" + mFlags + ", mDescription=" + mDescription + "}";
        }
    }
    public abstract static class SubscriptionCallback {
        public SubscriptionCallback() {
        }
        public void onChildrenLoaded(String p0, java.util.List<android.media.browse.MediaBrowser.MediaItem> p1) {
        }
        public void onChildrenLoaded(String p0, java.util.List<android.media.browse.MediaBrowser.MediaItem> p1, android.os.Bundle p2) {
        }
        public void onError(String p0) {
        }
        public void onError(String p0, android.os.Bundle p1) {
        }
    }
}
