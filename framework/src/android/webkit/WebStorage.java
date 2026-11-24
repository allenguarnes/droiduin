package android.webkit;

/**
 * The web storage of the app's pages (local storage, IndexedDB, Web SQL, the Cache API,
 * service workers, file systems), kept in the WebView profile.
 *
 * <p>Deleting goes through Chromium while the helper runs: {@link #deleteOrigin} deletes that
 * origin's storage, {@link #deleteAllData} the storage of every origin a page used since the
 * helper started (Chromium cannot list the origins stored by earlier runs). Before the helper
 * starts, {@link #deleteAllData} deletes the profile's storage directories instead. Listing
 * origins and their usage or quota (Chromium's quota manager) still throws.
 */
public class WebStorage {
    WebStorage() {
    }
    public void deleteAllData() {
        if (WebViewHost.running()) {
            WebViewHost.nDeleteStorage("");
            return;
        }
        java.io.File profile = WebViewHost.profileDir();
        if (profile == null) {
            return;
        }
        for (java.io.File dir : new java.io.File[] {profile, new java.io.File(profile, "Default")}) {
            for (String name : STORAGE_DIRS) {
                deleteTree(new java.io.File(dir, name));
            }
        }
    }
    public void deleteOrigin(String p0) {
        String origin = GeolocationPermissions.origin(p0);
        if (origin != null && WebViewHost.running()) {
            WebViewHost.nDeleteStorage(origin.substring(0, origin.length() - 1));
        }
    }
    public static android.webkit.WebStorage getInstance() {
        return INSTANCE;
    }
    public void getOrigins(android.webkit.ValueCallback<java.util.Map> p0) {
        throw new droiduin.NotImplemented("android.webkit.WebStorage#getOrigins(android.webkit.ValueCallback)");
    }
    public void getQuotaForOrigin(String p0, android.webkit.ValueCallback<java.lang.Long> p1) {
        throw new droiduin.NotImplemented("android.webkit.WebStorage#getQuotaForOrigin(java.lang.String,android.webkit.ValueCallback)");
    }
    public void getUsageForOrigin(String p0, android.webkit.ValueCallback<java.lang.Long> p1) {
        throw new droiduin.NotImplemented("android.webkit.WebStorage#getUsageForOrigin(java.lang.String,android.webkit.ValueCallback)");
    }
    /** Ignored: Chromium has no per-origin quota to set (deprecated on Android too). */
    @Deprecated public void setQuotaForOrigin(String p0, long p1) {
    }
    public static class Origin {
        Origin() {
        }
        public String getOrigin() {
            throw new droiduin.NotImplemented("android.webkit.WebStorage.Origin#getOrigin()");
        }
        public long getQuota() {
            throw new droiduin.NotImplemented("android.webkit.WebStorage.Origin#getQuota()");
        }
        public long getUsage() {
            throw new droiduin.NotImplemented("android.webkit.WebStorage.Origin#getUsage()");
        }
    }
    @Deprecated public static interface QuotaUpdater {
        @Deprecated public void updateQuota(long p0);
    }

    private static final WebStorage INSTANCE = new WebStorage();

    /** The profile's storage directories, deleted while no helper uses them. */
    private static final String[] STORAGE_DIRS = {"Local Storage", "Session Storage",
            "IndexedDB", "databases", "Service Worker", "File System", "WebStorage",
            "blob_storage"};

    private static void deleteTree(java.io.File file) {
        java.io.File[] children = file.isDirectory() ? file.listFiles() : null;
        if (children != null) {
            for (java.io.File child : children) {
                deleteTree(child);
            }
        }
        file.delete();
    }
}
