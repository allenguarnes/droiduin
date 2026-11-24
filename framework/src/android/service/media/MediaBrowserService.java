package android.service.media;

/**
 * A media browser service. Browsers live in the app's own process here, so {@link #onBind}
 * returns an in-process link (droiduin.media.BrowserLink) that MediaBrowser calls directly on
 * this service's main thread, with AOSP's result and paging rules.
 */
public abstract class MediaBrowserService extends android.app.Service {
    public static final String SERVICE_INTERFACE = "android.media.browse.MediaBrowserService";
    private static final String TAG = "MediaBrowserService";

    private final java.util.List<java.util.function.BiConsumer<String, android.os.Bundle>>
            mListeners = new java.util.concurrent.CopyOnWriteArrayList<>();
    private android.media.session.MediaSession.Token mSession;
    /** The connecting browser during onGetRoot/onLoad* (AOSP's mCurConnection). */
    private android.os.Bundle mCurHints;
    private android.media.session.MediaSessionManager.RemoteUserInfo mCurInfo;

    private final droiduin.media.BrowserLink mLink = new droiduin.media.BrowserLink() {
        @Override
        public BrowserRoot connect(String packageName, android.os.Bundle hints) {
            mCurHints = hints;
            mCurInfo = new android.media.session.MediaSessionManager.RemoteUserInfo(
                    packageName, android.os.Process.myPid(), android.os.Process.myUid());
            // ponytail: the browser info stays set after connecting (one process, AOSP keeps
            // it per connection); getBrowserRootHints works inside onGetRoot only.
            try {
                return onGetRoot(packageName, android.os.Process.myUid(), hints);
            } finally {
                mCurHints = null;
            }
        }

        @Override
        public android.media.session.MediaSession.Token sessionToken() {
            return mSession;
        }

        @Override
        public void loadChildren(String parentId, android.os.Bundle options,
                java.util.function.Consumer<java.util.List<android.media.browse.MediaBrowser.MediaItem>> done) {
            boolean[] handled = {true};
            Result<java.util.List<android.media.browse.MediaBrowser.MediaItem>> result =
                    new Result<>(parentId, list -> done.accept(
                            list != null && options != null && !handled[0]
                                    ? page(list, options) : list));
            mPagingHandled = handled;
            try {
                if (options == null) {
                    onLoadChildren(parentId, result);
                } else {
                    onLoadChildren(parentId, result, options);
                }
            } finally {
                mPagingHandled = null;
            }
            result.checkHandled("onLoadChildren");
        }

        @Override
        public void loadItem(String mediaId,
                java.util.function.Consumer<android.media.browse.MediaBrowser.MediaItem> done) {
            Result<android.media.browse.MediaBrowser.MediaItem> result =
                    new Result<>(mediaId, done);
            onLoadItem(mediaId, result);
            result.checkHandled("onLoadItem");
        }

        @Override
        public void addChildrenChangedListener(
                java.util.function.BiConsumer<String, android.os.Bundle> listener) {
            mListeners.add(listener);
        }

        @Override
        public void removeChildrenChangedListener(
                java.util.function.BiConsumer<String, android.os.Bundle> listener) {
            mListeners.remove(listener);
        }
    };

    /** The loading call's flag, cleared when the default onLoadChildren leaves paging to us. */
    private boolean[] mPagingHandled;

    /** AOSP's applyOptions: the requested page of {@code list}, or null past its end. */
    private static java.util.List<android.media.browse.MediaBrowser.MediaItem> page(
            java.util.List<android.media.browse.MediaBrowser.MediaItem> list,
            android.os.Bundle options) {
        int page = options.getInt(android.media.browse.MediaBrowser.EXTRA_PAGE, -1);
        int size = options.getInt(android.media.browse.MediaBrowser.EXTRA_PAGE_SIZE, -1);
        if (page == -1 && size == -1) {
            return list;
        }
        int from = size * page;
        int to = from + size;
        if (page < 0 || size < 1 || from >= list.size()) {
            return java.util.Collections.emptyList();
        }
        return list.subList(from, Math.min(to, list.size()));
    }

    public MediaBrowserService() {
    }
    public void dump(java.io.FileDescriptor p0, java.io.PrintWriter p1, String[] p2) {
    }
    public final android.os.Bundle getBrowserRootHints() {
        if (mCurInfo == null) {
            throw new IllegalStateException("This should be called inside of onGetRoot or"
                    + " onLoadChildren or onLoadItem methods");
        }
        return mCurHints == null ? null : new android.os.Bundle(mCurHints);
    }
    public final android.media.session.MediaSessionManager.RemoteUserInfo getCurrentBrowserInfo() {
        if (mCurInfo == null) {
            throw new IllegalStateException("This should be called inside of onGetRoot or"
                    + " onLoadChildren or onLoadItem methods");
        }
        return mCurInfo;
    }
    public android.media.session.MediaSession.Token getSessionToken() {
        return mSession;
    }
    public void notifyChildrenChanged(String p0) {
        notifyChildrenChanged(p0, null);
    }
    public void notifyChildrenChanged(String p0, android.os.Bundle p1) {
        if (p0 == null) {
            throw new IllegalArgumentException("parentId cannot be null in notifyChildrenChanged");
        }
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            for (java.util.function.BiConsumer<String, android.os.Bundle> l : mListeners) {
                l.accept(p0, p1);
            }
        });
    }
    public android.os.IBinder onBind(android.content.Intent p0) {
        return SERVICE_INTERFACE.equals(p0.getAction()) ? mLink : null;
    }
    public abstract android.service.media.MediaBrowserService.BrowserRoot onGetRoot(String p0, int p1, android.os.Bundle p2);
    public abstract void onLoadChildren(String p0, android.service.media.MediaBrowserService.Result<java.util.List<android.media.browse.MediaBrowser.MediaItem>> p1);
    public void onLoadChildren(String p0, android.service.media.MediaBrowserService.Result<java.util.List<android.media.browse.MediaBrowser.MediaItem>> p1, android.os.Bundle p2) {
        // Paging is applied to the full list (AOSP's RESULT_FLAG_OPTION_NOT_HANDLED).
        if (mPagingHandled != null) {
            mPagingHandled[0] = false;
        }
        onLoadChildren(p0, p1);
    }
    public void onLoadItem(String p0, android.service.media.MediaBrowserService.Result<android.media.browse.MediaBrowser.MediaItem> p1) {
        p1.sendResult(null);
    }
    public void setSessionToken(android.media.session.MediaSession.Token p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("Session token may not be null.");
        }
        if (mSession != null) {
            throw new IllegalStateException("The session token has already been set.");
        }
        mSession = p0;
    }
    public static final class BrowserRoot {
        public static final String EXTRA_OFFLINE = "android.service.media.extra.OFFLINE";
        public static final String EXTRA_RECENT = "android.service.media.extra.RECENT";
        public static final String EXTRA_SUGGESTED = "android.service.media.extra.SUGGESTED";
        private final String mRootId;
        private final android.os.Bundle mExtras;

        public BrowserRoot(String p0, android.os.Bundle p1) {
            if (p0 == null) {
                throw new IllegalArgumentException("The root id in BrowserRoot cannot be null. "
                        + "Use null for BrowserRoot instead.");
            }
            mRootId = p0;
            mExtras = p1;
        }
        public android.os.Bundle getExtras() {
            return mExtras;
        }
        public String getRootId() {
            return mRootId;
        }
    }
    public class Result<T> {
        private final Object mDebug;
        private final java.util.function.Consumer<T> mSink;
        private boolean mDetached;
        private boolean mSent;

        Result(Object debug, java.util.function.Consumer<T> sink) {
            mDebug = debug;
            mSink = sink;
        }

        void checkHandled(String method) {
            if (!mDetached && !mSent) {
                throw new IllegalStateException(method + " must call detach() or sendResult()"
                        + " before returning for package=" + getPackageName() + " id=" + mDebug);
            }
        }
        public void detach() {
            if (mDetached) {
                throw new IllegalStateException("detach() called when detach() had already"
                        + " been called for: " + mDebug);
            }
            if (mSent) {
                throw new IllegalStateException("detach() called when sendResult() had already"
                        + " been called for: " + mDebug);
            }
            mDetached = true;
        }
        public void sendResult(T p0) {
            if (mSent) {
                throw new IllegalStateException("sendResult() called twice for: " + mDebug);
            }
            mSent = true;
            mSink.accept(p0);
        }
    }
}
