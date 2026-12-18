package android.net.http;

/**
 * The HTTP response cache for {@link java.net.HttpURLConnection}. {@link #install} makes it the
 * default {@link java.net.ResponseCache}, as on Android, but it stores nothing: every lookup
 * misses and every response goes to the network, so its counts and size stay 0.
 * {@link #getInstalled} is the installed one, or null (AOSP).
 */
public final class HttpResponseCache extends java.net.ResponseCache implements java.io.Closeable {
    private final long mMaxSize;
    private int mRequestCount;
    private int mNetworkCount;

    HttpResponseCache() {
        this(0);
    }

    private HttpResponseCache(long maxSize) {
        mMaxSize = maxSize;
    }

    /** The installed cache, or null when the default ResponseCache is none or another kind. */
    public static android.net.http.HttpResponseCache getInstalled() {
        java.net.ResponseCache installed = java.net.ResponseCache.getDefault();
        return installed instanceof HttpResponseCache ? (HttpResponseCache) installed : null;
    }

    /** Installs a cache of {@code maxSize} bytes in {@code directory} as the default. */
    public static synchronized android.net.http.HttpResponseCache install(java.io.File directory,
            long maxSize) throws java.io.IOException {
        HttpResponseCache installed = getInstalled();
        if (installed != null && installed.mMaxSize == maxSize) {
            return installed;
        }
        HttpResponseCache cache = new HttpResponseCache(maxSize);
        java.net.ResponseCache.setDefault(cache);
        return cache;
    }

    @Override
    public synchronized java.net.CacheResponse get(java.net.URI uri, String requestMethod,
            java.util.Map<java.lang.String, java.util.List<java.lang.String>> requestHeaders)
            throws java.io.IOException {
        mRequestCount++;
        mNetworkCount++;
        return null;
    }

    @Override
    public java.net.CacheRequest put(java.net.URI uri, java.net.URLConnection connection)
            throws java.io.IOException {
        return null;
    }

    public long size() {
        return 0;
    }

    public long maxSize() {
        return mMaxSize;
    }

    public void flush() {
    }

    public int getHitCount() {
        return 0;
    }

    public synchronized int getNetworkCount() {
        return mNetworkCount;
    }

    public synchronized int getRequestCount() {
        return mRequestCount;
    }

    /** Uninstalls this cache if it is the default. */
    public void close() throws java.io.IOException {
        synchronized (HttpResponseCache.class) {
            if (java.net.ResponseCache.getDefault() == this) {
                java.net.ResponseCache.setDefault(null);
            }
        }
    }

    /** Uninstalls this cache; it keeps no files to delete. */
    public void delete() throws java.io.IOException {
        close();
    }
}
