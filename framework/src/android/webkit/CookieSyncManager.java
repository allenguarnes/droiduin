package android.webkit;

/**
 * Deprecated since API 21, as on Android: one instance, and syncing is
 * {@link CookieManager#flush}; the timer methods do nothing.
 */
@Deprecated public final class CookieSyncManager implements java.lang.Runnable {
    private static CookieSyncManager sInstance;

    CookieSyncManager() {
    }
    @Deprecated public static synchronized android.webkit.CookieSyncManager createInstance(android.content.Context p0) {
        if (p0 == null) {
            throw new IllegalArgumentException("Invalid context argument");
        }
        if (sInstance == null) {
            sInstance = new CookieSyncManager();
        }
        return sInstance;
    }
    @Deprecated public static synchronized android.webkit.CookieSyncManager getInstance() {
        if (sInstance == null) {
            throw new IllegalStateException("CookieSyncManager::createInstance() needs to be "
                    + "called before CookieSyncManager::getInstance()");
        }
        return sInstance;
    }
    @Deprecated public void resetSync() {
    }
    @Deprecated public void run() {
        throw new UnsupportedOperationException("Not implemented: CookieSyncManager#run");
    }
    @Deprecated public void startSync() {
    }
    @Deprecated public void stopSync() {
    }
    @Deprecated public void sync() {
        CookieManager.getInstance().flush();
    }
    @Deprecated protected void syncFromRamToFlash() {
        CookieManager.getInstance().flush();
    }
}
