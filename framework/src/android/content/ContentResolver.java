package android.content;

/**
 * Droiduin: in process. {@code content://} calls go straight to the app's own provider for
 * the authority ({@code droiduin.app.Providers}), on the caller's thread; an unknown authority
 * behaves as a missing provider on Android ({@code query} and {@code getType} return null,
 * {@code insert}/{@code update}/{@code delete} throw IllegalArgumentException, opening a file
 * throws FileNotFoundException). {@code file://} and {@code android.resource://} open
 * directly. Observers registered on a URI hear {@link #notifyChange} for that URI, its
 * ancestors' changes, and (with {@code notifyForDescendants}) its descendants';
 * {@code android.provider.Settings} notifies {@code content://settings/<ns>/<key>}. Observers
 * of other apps' providers hear their changes, and those of this app's exported providers
 * reach other apps' observers, through droiduin-system ({@code droiduin.app.Providers}). Syncs
 * and sync settings are the app's own sync manager's ({@code droiduin.app.SyncManager}),
 * which runs the app's sync adapters; a change notified with {@code syncToNetwork} (the
 * default of {@code notifyChange(Uri, ContentObserver)}) schedules an upload sync of its
 * authority, as on Android. Persisted URI permissions are kept for
 * the files and folders picked from the desktop ({@code droiduin.app.HostDocuments}); for
 * other providers, all in this app, they are accepted and not recorded.
 */
public abstract class ContentResolver {
    /** Registered observers of every resolver in the process. */
    private static final java.util.ArrayList<Registration> sObservers = new java.util.ArrayList<>();

    private static final class Registration {
        final String uri;
        final boolean descendants;
        final android.database.ContentObserver observer;

        Registration(String uri, boolean descendants, android.database.ContentObserver observer) {
            this.uri = uri;
            this.descendants = descendants;
            this.observer = observer;
        }
    }

    public static final String ANY_CURSOR_ITEM_TYPE = "vnd.android.cursor.item/*";
    public static final String CURSOR_DIR_BASE_TYPE = "vnd.android.cursor.dir";
    public static final String CURSOR_ITEM_BASE_TYPE = "vnd.android.cursor.item";
    public static final String EXTRA_HONORED_ARGS = "android.content.extra.HONORED_ARGS";
    public static final String EXTRA_REFRESH_SUPPORTED = "android.content.extra.REFRESH_SUPPORTED";
    public static final String EXTRA_SIZE = "android.content.extra.SIZE";
    public static final String EXTRA_TOTAL_COUNT = "android.content.extra.TOTAL_COUNT";
    public static final int NOTIFY_DELETE = 16;
    public static final int NOTIFY_INSERT = 4;
    public static final int NOTIFY_SKIP_NOTIFY_FOR_DESCENDANTS = 2;
    public static final int NOTIFY_SYNC_TO_NETWORK = 1;
    public static final int NOTIFY_UPDATE = 8;
    public static final String QUERY_ARG_GROUP_COLUMNS = "android:query-arg-group-columns";
    public static final String QUERY_ARG_LIMIT = "android:query-arg-limit";
    public static final String QUERY_ARG_OFFSET = "android:query-arg-offset";
    public static final String QUERY_ARG_SORT_COLLATION = "android:query-arg-sort-collation";
    public static final String QUERY_ARG_SORT_COLUMNS = "android:query-arg-sort-columns";
    public static final String QUERY_ARG_SORT_DIRECTION = "android:query-arg-sort-direction";
    public static final String QUERY_ARG_SORT_LOCALE = "android:query-arg-sort-locale";
    public static final String QUERY_ARG_SQL_GROUP_BY = "android:query-arg-sql-group-by";
    public static final String QUERY_ARG_SQL_HAVING = "android:query-arg-sql-having";
    public static final String QUERY_ARG_SQL_LIMIT = "android:query-arg-sql-limit";
    public static final String QUERY_ARG_SQL_SELECTION = "android:query-arg-sql-selection";
    public static final String QUERY_ARG_SQL_SELECTION_ARGS = "android:query-arg-sql-selection-args";
    public static final String QUERY_ARG_SQL_SORT_ORDER = "android:query-arg-sql-sort-order";
    public static final int QUERY_SORT_DIRECTION_ASCENDING = 0;
    public static final int QUERY_SORT_DIRECTION_DESCENDING = 1;
    public static final String SCHEME_ANDROID_RESOURCE = "android.resource";
    public static final String SCHEME_CONTENT = "content";
    /** The key of an asynchronous provider call's result ({@code @hide}). Not public API. */
    @droiduin.Internal
    public static final String REMOTE_CALLBACK_RESULT = "result";
    public static final String SCHEME_FILE = "file";
    @Deprecated public static final String SYNC_EXTRAS_ACCOUNT = "account";
    public static final String SYNC_EXTRAS_DISCARD_LOCAL_DELETIONS = "discard_deletions";
    public static final String SYNC_EXTRAS_DO_NOT_RETRY = "do_not_retry";
    public static final String SYNC_EXTRAS_EXPEDITED = "expedited";
    @Deprecated public static final String SYNC_EXTRAS_FORCE = "force";
    public static final String SYNC_EXTRAS_IGNORE_BACKOFF = "ignore_backoff";
    public static final String SYNC_EXTRAS_IGNORE_SETTINGS = "ignore_settings";
    public static final String SYNC_EXTRAS_INITIALIZE = "initialize";
    public static final String SYNC_EXTRAS_MANUAL = "force";
    public static final String SYNC_EXTRAS_OVERRIDE_TOO_MANY_DELETIONS = "deletions_override";
    public static final String SYNC_EXTRAS_REQUIRE_CHARGING = "require_charging";
    public static final String SYNC_EXTRAS_SCHEDULE_AS_EXPEDITED_JOB = "schedule_as_expedited_job";
    public static final String SYNC_EXTRAS_UPLOAD = "upload";
    public static final int SYNC_OBSERVER_TYPE_ACTIVE = 4;
    public static final int SYNC_OBSERVER_TYPE_PENDING = 2;
    public static final int SYNC_OBSERVER_TYPE_SETTINGS = 1;
    public ContentResolver(android.content.Context p0) {
        mContext = p0;
    }
    public final android.content.ContentProviderClient acquireContentProviderClient(android.net.Uri p0) {
        return acquireContentProviderClient(p0.getAuthority());
    }
    public final android.content.ContentProviderClient acquireContentProviderClient(String p0) {
        ContentProvider provider = droiduin.app.Providers.acquire(p0);
        return provider != null ? new ContentProviderClient(provider, p0) : null;
    }
    /**
     * The provider for {@code uri}'s authority as AOSP's hidden {@link IContentProvider}
     * (its transport, {@link ContentProvider#getIContentProvider}), or null. As
     * {@link #acquireContentProviderClient}, another app's provider is held until
     * {@link #releaseProvider}. Not public API.
     */
    @droiduin.Internal
    public final IContentProvider acquireProvider(android.net.Uri uri) {
        if (!SCHEME_CONTENT.equals(uri.getScheme())) {
            return null;
        }
        final String auth = uri.getAuthority();
        return auth != null ? acquireProvider(mContext, auth) : null;
    }
    /** {@link #acquireProvider(android.net.Uri)} when one is held: any is here. */
    @droiduin.Internal
    public final IContentProvider acquireExistingProvider(android.net.Uri uri) {
        if (!SCHEME_CONTENT.equals(uri.getScheme())) {
            return null;
        }
        final String auth = uri.getAuthority();
        return auth != null ? acquireExistingProvider(mContext, auth) : null;
    }
    @droiduin.Internal
    public final IContentProvider acquireProvider(String name) {
        return name != null ? acquireProvider(mContext, name) : null;
    }
    @droiduin.Internal
    public final IContentProvider acquireUnstableProvider(android.net.Uri uri) {
        if (!SCHEME_CONTENT.equals(uri.getScheme())) {
            return null;
        }
        final String auth = uri.getAuthority();
        return auth != null ? acquireUnstableProvider(mContext, auth) : null;
    }
    @droiduin.Internal
    public final IContentProvider acquireUnstableProvider(String name) {
        return name != null ? acquireUnstableProvider(mContext, name) : null;
    }
    /**
     * AOSP's abstract hook ({@code ApplicationContentResolver} asks {@code ActivityThread}):
     * the app's, private, built-in or another app's provider ({@code droiduin.app.Providers}).
     */
    @droiduin.Internal
    protected IContentProvider acquireProvider(android.content.Context c, String name) {
        ContentProvider provider = droiduin.app.Providers.acquire(name);
        return provider != null ? provider.getIContentProvider() : null;
    }
    @droiduin.Internal
    protected IContentProvider acquireExistingProvider(android.content.Context c, String name) {
        return acquireProvider(c, name);
    }
    /** Stable and unstable references are the same here. */
    @droiduin.Internal
    protected IContentProvider acquireUnstableProvider(android.content.Context c, String name) {
        return acquireProvider(c, name);
    }
    /** Ends the hold an {@code acquire*Provider} gave; false for a foreign interface. */
    @droiduin.Internal
    public boolean releaseProvider(IContentProvider icp) {
        ContentProvider provider = ContentProvider.coerceToLocalContentProvider(icp);
        if (provider == null) {
            return false;
        }
        droiduin.app.Providers.release(provider);
        return true;
    }
    @droiduin.Internal
    public boolean releaseUnstableProvider(IContentProvider icp) {
        return releaseProvider(icp);
    }
    /** Nothing to do: a dead provider's proxy reconnects on its next use. */
    @droiduin.Internal
    public void unstableProviderDied(IContentProvider icp) {
    }
    /** AOSP's hidden SQL-arguments bundle; null when there are none. Not public API. */
    @droiduin.Internal
    public static android.os.Bundle createSqlQueryBundle(String selection,
            String[] selectionArgs) {
        return createSqlQueryBundle(selection, selectionArgs, null);
    }
    @droiduin.Internal
    public static android.os.Bundle createSqlQueryBundle(String selection,
            String[] selectionArgs, String sortOrder) {
        if (selection == null && selectionArgs == null && sortOrder == null) {
            return null;
        }
        android.os.Bundle queryArgs = new android.os.Bundle();
        if (selection != null) {
            queryArgs.putString(QUERY_ARG_SQL_SELECTION, selection);
        }
        if (selectionArgs != null) {
            queryArgs.putStringArray(QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs);
        }
        if (sortOrder != null) {
            queryArgs.putString(QUERY_ARG_SQL_SORT_ORDER, sortOrder);
        }
        return queryArgs;
    }
    public final android.content.ContentProviderClient acquireUnstableContentProviderClient(android.net.Uri p0) {
        return acquireContentProviderClient(p0.getAuthority());
    }
    public final android.content.ContentProviderClient acquireUnstableContentProviderClient(String p0) {
        return acquireContentProviderClient(p0);
    }
    public static void addPeriodicSync(android.accounts.Account p0, String p1, android.os.Bundle p2, long p3) {
        validateSyncExtrasBundle(p2);
        if (invalidPeriodicExtras(p2)) {
            throw new IllegalArgumentException("illegal extras were set");
        }
        requireTarget(p0, p1);
        droiduin.app.SyncManager.addPeriodicSync(p0, p1, p2, p3);
    }
    public static Object addStatusChangeListener(int p0, android.content.SyncStatusObserver p1) {
        return droiduin.app.SyncManager.addStatusChangeListener(p0, p1);
    }
    public android.content.ContentProviderResult[] applyBatch(String p0, java.util.ArrayList<android.content.ContentProviderOperation> p1) throws android.content.OperationApplicationException, android.os.RemoteException {
        java.util.Objects.requireNonNull(p0, "authority");
        java.util.Objects.requireNonNull(p1, "operations");
        ContentProvider provider = droiduin.app.Providers.get(p0);
        if (provider == null) {
            throw new IllegalArgumentException("Unknown authority " + p0);
        }
        return provider.applyBatch(p0, p1);
    }
    public final int bulkInsert(android.net.Uri p0, android.content.ContentValues[] p1) {
        try {
            return provider(p0).bulkInsert(p0, p1);
        } catch (droiduin.app.DeadProviderException e) {
            return 0; // AOSP: the provider's process died
        }
    }
    public final android.os.Bundle call(android.net.Uri p0, String p1, String p2, android.os.Bundle p3) {
        return call(p0.getAuthority(), p1, p2, p3);
    }
    public final android.os.Bundle call(String p0, String p1, String p2, android.os.Bundle p3) {
        java.util.Objects.requireNonNull(p0, "authority");
        java.util.Objects.requireNonNull(p1, "method");
        ContentProvider provider = droiduin.app.Providers.get(p0);
        if (provider == null) {
            throw new IllegalArgumentException("Unknown authority " + p0);
        }
        try {
            return provider.call(p0, p1, p2, p3);
        } catch (droiduin.app.DeadProviderException e) {
            return null; // AOSP: the provider's process died
        }
    }
    @Deprecated public void cancelSync(android.net.Uri p0) {
        cancelSync(null, p0 != null ? p0.getAuthority() : null);
    }
    public static void cancelSync(android.accounts.Account p0, String p1) {
        if (p1 != null && p1.isEmpty()) {
            throw new IllegalArgumentException("Authority must be non-empty");
        }
        droiduin.app.SyncManager.cancel(p0, p1);
    }
    public static void cancelSync(android.content.SyncRequest p0) {
        if (p0 == null) throw new IllegalArgumentException("request cannot be null");
        droiduin.app.SyncManager.cancel(p0);
    }
    public final android.net.Uri canonicalize(android.net.Uri p0) {
        ContentProvider provider = droiduin.app.Providers.get(p0.getAuthority());
        try {
            return provider != null ? provider.canonicalize(p0) : null;
        } catch (droiduin.app.DeadProviderException e) {
            return null; // AOSP: the provider's process died
        }
    }
    public final int delete(android.net.Uri p0, String p1, String[] p2) {
        try {
            return provider(p0).delete(p0, p1, p2);
        } catch (droiduin.app.DeadProviderException e) {
            return -1; // AOSP: the provider's process died
        }
    }
    public final int delete(android.net.Uri p0, android.os.Bundle p1) {
        try {
            return provider(p0).delete(p0, p1);
        } catch (droiduin.app.DeadProviderException e) {
            return -1; // AOSP: the provider's process died
        }
    }
    @Deprecated public static android.content.SyncInfo getCurrentSync() {
        java.util.List<android.content.SyncInfo> syncs = getCurrentSyncs();
        return syncs.isEmpty() ? null : syncs.get(0);
    }
    public static java.util.List<android.content.SyncInfo> getCurrentSyncs() {
        return droiduin.app.SyncManager.getCurrentSyncs();
    }
    public static int getIsSyncable(android.accounts.Account p0, String p1) {
        return droiduin.app.SyncManager.getIsSyncable(p0, p1);
    }
    public static boolean getMasterSyncAutomatically() {
        return droiduin.app.SyncManager.getMasterSyncAutomatically();
    }
    /** Empty: URI grants are not tracked (see {@link #takePersistableUriPermission}). */
    public java.util.List<android.content.UriPermission> getOutgoingPersistedUriPermissions() {
        return java.util.Collections.emptyList();
    }
    public static java.util.List<android.content.PeriodicSync> getPeriodicSyncs(android.accounts.Account p0, String p1) {
        requireTarget(p0, p1);
        return droiduin.app.SyncManager.getPeriodicSyncs(p0, p1);
    }
    /** The files and folders picked from the desktop that the app kept. */
    public java.util.List<android.content.UriPermission> getPersistedUriPermissions() {
        return droiduin.app.HostDocuments.persisted();
    }
    public String[] getStreamTypes(android.net.Uri p0, String p1) {
        ContentProvider provider = droiduin.app.Providers.get(p0.getAuthority());
        try {
            return provider != null ? provider.getStreamTypes(p0, p1) : null;
        } catch (droiduin.app.DeadProviderException e) {
            return null; // AOSP: the provider's process died
        }
    }
    public static android.content.SyncAdapterType[] getSyncAdapterTypes() {
        return droiduin.app.SyncManager.getSyncAdapterTypes();
    }
    public static boolean getSyncAutomatically(android.accounts.Account p0, String p1) {
        return droiduin.app.SyncManager.getSyncAutomatically(p0, p1);
    }
    public final String getType(android.net.Uri p0) {
        java.util.Objects.requireNonNull(p0, "url");
        if (!SCHEME_CONTENT.equals(p0.getScheme())) {
            return null;
        }
        ContentProvider provider = droiduin.app.Providers.get(p0.getAuthority());
        try {
            return provider != null ? provider.getType(p0) : null;
        } catch (droiduin.app.DeadProviderException e) {
            return null; // AOSP: the provider's process died
        } catch (RuntimeException e) {
            // AOSP: a provider's failure (an unknown URI) is no type.
            android.util.Log.w("ContentResolver", "Failed to get type for: " + p0 + " ("
                    + e.getMessage() + ")");
            return null;
        }
    }
    public final android.content.ContentResolver.MimeTypeInfo getTypeInfo(String p0) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#getTypeInfo(java.lang.String)");
    }
    public final android.net.Uri insert(android.net.Uri p0, android.content.ContentValues p1) {
        try {
            return provider(p0).insert(p0, p1);
        } catch (droiduin.app.DeadProviderException e) {
            return null; // AOSP: the provider's process died
        }
    }
    public final android.net.Uri insert(android.net.Uri p0, android.content.ContentValues p1, android.os.Bundle p2) {
        try {
            return provider(p0).insert(p0, p1, p2);
        } catch (droiduin.app.DeadProviderException e) {
            return null; // AOSP: the provider's process died
        }
    }
    public static boolean isSyncActive(android.accounts.Account p0, String p1) {
        if (p1 == null) throw new IllegalArgumentException("authority must not be null");
        return droiduin.app.SyncManager.isSyncActive(p0, p1);
    }
    public static boolean isSyncPending(android.accounts.Account p0, String p1) {
        return droiduin.app.SyncManager.isSyncPending(p0, p1);
    }
    public android.graphics.Bitmap loadThumbnail(android.net.Uri p0, android.util.Size p1, android.os.CancellationSignal p2) throws java.io.IOException {
        java.util.Objects.requireNonNull(p0);
        java.util.Objects.requireNonNull(p1);
        // AOSP ContentResolver.loadThumbnail: a typed "image/*" open with the size as a hint,
        // decoded down to about that size and turned by the provider's orientation extra.
        android.os.Bundle opts = new android.os.Bundle();
        opts.putParcelable(EXTRA_SIZE, new android.graphics.Point(p1.getWidth(), p1.getHeight()));
        int[] orientation = new int[1];
        android.graphics.Bitmap bitmap = android.graphics.ImageDecoder.decodeBitmap(
                android.graphics.ImageDecoder.createSource(() -> {
                    android.content.res.AssetFileDescriptor afd = openTypedAssetFile(p0, "image/*", opts, p2);
                    android.os.Bundle extras = afd.getExtras();
                    orientation[0] = extras != null ? extras.getInt(EXTRA_ORIENTATION, 0) : 0;
                    return afd;
                }), (decoder, info, source) -> {
                    decoder.setAllocator(android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE);
                    if (p2 != null) p2.throwIfCanceled();
                    int sample = Math.max(info.getSize().getWidth() / p1.getWidth(),
                            info.getSize().getHeight() / p1.getHeight());
                    if (sample > 1) decoder.setTargetSampleSize(sample);
                });
        if (orientation[0] != 0) {
            int width = bitmap.getWidth();
            int height = bitmap.getHeight();
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setRotate(orientation[0], width / 2, height / 2);
            bitmap = android.graphics.Bitmap.createBitmap(bitmap, 0, 0, width, height, m, false);
        }
        return bitmap;
    }
    public void notifyChange(android.net.Uri p0, android.database.ContentObserver p1) {
        notifyChange(p0, p1, true /* sync to network */);
    }
    @Deprecated public void notifyChange(android.net.Uri p0, android.database.ContentObserver p1, boolean p2) {
        notifyChange(p0, p1, p2 ? NOTIFY_SYNC_TO_NETWORK : 0);
    }
    public void notifyChange(android.net.Uri p0, android.database.ContentObserver p1, int p2) {
        String changed = p0.toString();
        java.util.ArrayList<android.database.ContentObserver> targets = new java.util.ArrayList<>();
        synchronized (sObservers) {
            for (Registration r : sObservers) {
                boolean match = r.uri.equals(changed) || r.uri.startsWith(changed + "/")
                        || (r.descendants && changed.startsWith(r.uri + "/"));
                if (match && !targets.contains(r.observer)) {
                    targets.add(r.observer);
                }
            }
        }
        for (android.database.ContentObserver observer : targets) {
            if (observer != p1 || observer.deliverSelfNotifications()) {
                observer.dispatchChange(observer == p1, p0);
            }
        }
        droiduin.app.Providers.notifyOthers(p0, p2);
        if ((p2 & NOTIFY_SYNC_TO_NETWORK) != 0) {
            droiduin.app.SyncManager.contentChanged(p0.getAuthority());
        }
    }
    public void notifyChange(java.util.Collection<android.net.Uri> p0, android.database.ContentObserver p1, int p2) {
        for (android.net.Uri uri : p0) {
            notifyChange(uri, p1, p2);
        }
    }
    public final android.content.res.AssetFileDescriptor openAssetFile(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException {
        return openAssetFileDescriptor(p0, p1, p2);
    }
    public final android.content.res.AssetFileDescriptor openAssetFileDescriptor(android.net.Uri p0, String p1) throws java.io.FileNotFoundException {
        return openAssetFileDescriptor(p0, p1, null);
    }
    public final android.content.res.AssetFileDescriptor openAssetFileDescriptor(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException {
        java.util.Objects.requireNonNull(p0, "uri");
        java.util.Objects.requireNonNull(p1, "mode");
        String scheme = p0.getScheme();
        if (SCHEME_ANDROID_RESOURCE.equals(scheme)) {
            if (!"r".equals(p1)) {
                throw new java.io.FileNotFoundException("Can't write resources: " + p0);
            }
            android.content.res.Resources res = mContext.getResources();
            try {
                return res.openRawResourceFd(resourceId(p0, res));
            } catch (android.content.res.Resources.NotFoundException e) {
                throw new java.io.FileNotFoundException("Resource does not exist: " + p0);
            }
        }
        if (SCHEME_FILE.equals(scheme)) {
            android.os.ParcelFileDescriptor pfd = android.os.ParcelFileDescriptor.open(
                    new java.io.File(p0.getPath()), android.os.ParcelFileDescriptor.parseMode(p1));
            return new android.content.res.AssetFileDescriptor(pfd, 0, -1);
        }
        if ("r".equals(p1)) {
            return openTypedAssetFileDescriptor(p0, "*/*", null, p2);
        }
        return fileProvider(p0).openAssetFile(p0, p1, p2);
    }
    public final android.os.ParcelFileDescriptor openFile(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException {
        return openFileDescriptor(p0, p1, p2);
    }
    public final android.os.ParcelFileDescriptor openFileDescriptor(android.net.Uri p0, String p1) throws java.io.FileNotFoundException {
        return openFileDescriptor(p0, p1, null);
    }
    public final android.os.ParcelFileDescriptor openFileDescriptor(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException {
        // AOSP: through openAssetFileDescriptor, so a provider's openAssetFile (or, for "r",
        // openTypedAssetFile) override serves it; only a whole file can be returned.
        android.content.res.AssetFileDescriptor afd = openAssetFileDescriptor(p0, p1, p2);
        if (afd == null) {
            return null;
        }
        if (afd.getDeclaredLength() < 0) {
            return afd.getParcelFileDescriptor();
        }
        try {
            afd.close();
        } catch (java.io.IOException e) {
        }
        throw new java.io.FileNotFoundException("Not a whole file");
    }
    public final java.io.InputStream openInputStream(android.net.Uri p0) throws java.io.FileNotFoundException {
        java.util.Objects.requireNonNull(p0, "uri");
        String scheme = p0.getScheme();
        if (SCHEME_ANDROID_RESOURCE.equals(scheme)) {
            android.content.res.Resources res = mContext.getResources();
            int id = resourceId(p0, res);
            try {
                return res.openRawResource(id);
            } catch (android.content.res.Resources.NotFoundException e) {
                throw new java.io.FileNotFoundException("Resource does not exist: " + p0);
            }
        }
        if (SCHEME_FILE.equals(scheme)) {
            return new java.io.FileInputStream(p0.getPath());
        }
        android.content.res.AssetFileDescriptor fd = openAssetFileDescriptor(p0, "r", null);
        try {
            return fd != null ? fd.createInputStream() : null;
        } catch (java.io.IOException e) {
            throw new java.io.FileNotFoundException("Unable to create stream");
        }
    }
    public final java.io.OutputStream openOutputStream(android.net.Uri p0) throws java.io.FileNotFoundException {
        return openOutputStream(p0, "w");
    }
    public final java.io.OutputStream openOutputStream(android.net.Uri p0, String p1) throws java.io.FileNotFoundException {
        android.content.res.AssetFileDescriptor fd = openAssetFileDescriptor(p0, p1, null);
        try {
            return fd != null ? fd.createOutputStream() : null;
        } catch (java.io.IOException e) {
            throw new java.io.FileNotFoundException("Unable to create stream");
        }
    }
    public final android.content.res.AssetFileDescriptor openTypedAssetFile(android.net.Uri p0, String p1, android.os.Bundle p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException {
        return openTypedAssetFileDescriptor(p0, p1, p2, p3);
    }
    public final android.content.res.AssetFileDescriptor openTypedAssetFileDescriptor(android.net.Uri p0, String p1, android.os.Bundle p2) throws java.io.FileNotFoundException {
        return openTypedAssetFileDescriptor(p0, p1, p2, null);
    }
    public final android.content.res.AssetFileDescriptor openTypedAssetFileDescriptor(android.net.Uri p0, String p1, android.os.Bundle p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException {
        java.util.Objects.requireNonNull(p0, "uri");
        java.util.Objects.requireNonNull(p1, "mimeType");
        return fileProvider(p0).openTypedAssetFile(p0, p1, p2, p3);
    }
    public final android.database.Cursor query(android.net.Uri p0, String[] p1, String p2, String[] p3, String p4) {
        return query(p0, p1, p2, p3, p4, null);
    }
    public final android.database.Cursor query(android.net.Uri p0, String[] p1, String p2, String[] p3, String p4, android.os.CancellationSignal p5) {
        android.os.Bundle args = new android.os.Bundle();
        if (p2 != null) {
            args.putString(QUERY_ARG_SQL_SELECTION, p2);
        }
        if (p3 != null) {
            args.putStringArray(QUERY_ARG_SQL_SELECTION_ARGS, p3);
        }
        if (p4 != null) {
            args.putString(QUERY_ARG_SQL_SORT_ORDER, p4);
        }
        return query(p0, p1, args, p5);
    }
    public final android.database.Cursor query(android.net.Uri p0, String[] p1, android.os.Bundle p2, android.os.CancellationSignal p3) {
        java.util.Objects.requireNonNull(p0, "uri");
        ContentProvider provider = droiduin.app.Providers.get(p0.getAuthority());
        try {
            return provider != null ? provider.query(p0, p1, p2, p3) : null;
        } catch (droiduin.app.DeadProviderException e) {
            return null; // AOSP: the provider's process died
        }
    }
    public final boolean refresh(android.net.Uri p0, android.os.Bundle p1, android.os.CancellationSignal p2) {
        ContentProvider provider = droiduin.app.Providers.get(p0.getAuthority());
        try {
            return provider != null && provider.refresh(p0, p1, p2);
        } catch (droiduin.app.DeadProviderException e) {
            return false; // AOSP: the provider's process died
        }
    }
    public final void registerContentObserver(android.net.Uri p0, boolean p1, android.database.ContentObserver p2) {
        synchronized (sObservers) {
            sObservers.add(new Registration(p0.toString(), p1, p2));
        }
        droiduin.app.Providers.observeOthers(p0, p1, p2);
    }
    /** Forgets a kept file or folder picked from the desktop (from the next launch on). */
    public void releasePersistableUriPermission(android.net.Uri uri, int modeFlags) {
        java.util.Objects.requireNonNull(uri, "uri");
        droiduin.app.HostDocuments.release(uri);
    }
    public static void removePeriodicSync(android.accounts.Account p0, String p1, android.os.Bundle p2) {
        requireTarget(p0, p1);
        if (p2 == null) throw new IllegalArgumentException("extras must not be null");
        validateSyncExtrasBundle(p2);
        droiduin.app.SyncManager.removePeriodicSync(p0, p1, p2);
    }
    public static void removeStatusChangeListener(Object p0) {
        droiduin.app.SyncManager.removeStatusChangeListener(p0);
    }
    public static void requestSync(android.accounts.Account p0, String p1, android.os.Bundle p2) {
        if (p2 == null) throw new IllegalArgumentException("Must specify extras.");
        validateSyncExtrasBundle(p2);
        if (hasInvalidScheduleAsEjExtras(p2)) {
            throw new IllegalArgumentException("Cannot run an expedited job as a sync");
        }
        droiduin.app.SyncManager.request(p0, p1, p2, 0);
    }
    public static void requestSync(android.content.SyncRequest p0) {
        if (p0 == null) throw new IllegalArgumentException("request cannot be null");
        if (p0.isPeriodic()) {
            // AOSP ContentService.sync: a periodic request is a periodic sync.
            droiduin.app.SyncManager.addPeriodicSync(p0.getAccount(), p0.getProvider(),
                    p0.getBundle(), p0.getSyncRunTime());
        } else {
            droiduin.app.SyncManager.request(p0.getAccount(), p0.getProvider(), p0.getBundle(),
                    0);
        }
    }
    public static void setIsSyncable(android.accounts.Account p0, String p1, int p2) {
        droiduin.app.SyncManager.setIsSyncable(p0, p1, p2);
    }
    public static void setMasterSyncAutomatically(boolean p0) {
        droiduin.app.SyncManager.setMasterSyncAutomatically(p0);
    }
    public static void setSyncAutomatically(android.accounts.Account p0, String p1, boolean p2) {
        droiduin.app.SyncManager.setSyncAutomatically(p0, p1, p2);
    }
    @Deprecated public void startSync(android.net.Uri p0, android.os.Bundle p1) {
        requestSync(null, p0 != null ? p0.getAuthority() : null, p1);
    }
    /**
     * Keeps a file or folder picked from the desktop for the next launches (a
     * {@code SecurityException} when it wasn't picked, as on Android). Other URIs are accepted
     * and not recorded: one process per app, so a URI the app could open once stays openable.
     */
    public void takePersistableUriPermission(android.net.Uri uri, int modeFlags) {
        java.util.Objects.requireNonNull(uri, "uri");
        droiduin.app.HostDocuments.persist(uri, modeFlags);
    }
    public final android.net.Uri uncanonicalize(android.net.Uri p0) {
        ContentProvider provider = droiduin.app.Providers.get(p0.getAuthority());
        return provider != null ? provider.uncanonicalize(p0) : null;
    }
    public final void unregisterContentObserver(android.database.ContentObserver p0) {
        synchronized (sObservers) {
            for (int i = sObservers.size() - 1; i >= 0; i--) {
                if (sObservers.get(i).observer == p0) {
                    sObservers.remove(i);
                }
            }
        }
        droiduin.app.Providers.stopObservingOthers(p0);
    }
    public final int update(android.net.Uri p0, android.content.ContentValues p1, String p2, String[] p3) {
        try {
            return provider(p0).update(p0, p1, p2, p3);
        } catch (droiduin.app.DeadProviderException e) {
            return -1; // AOSP: the provider's process died
        }
    }
    public final int update(android.net.Uri p0, android.content.ContentValues p1, android.os.Bundle p2) {
        try {
            return provider(p0).update(p0, p1, p2);
        } catch (droiduin.app.DeadProviderException e) {
            return -1; // AOSP: the provider's process died
        }
    }
    public static void validateSyncExtrasBundle(android.os.Bundle p0) {
        for (String key : p0.keySet()) {
            Object value = p0.get(key);
            if (value != null && !(value instanceof Long || value instanceof Integer
                    || value instanceof Boolean || value instanceof Float
                    || value instanceof Double || value instanceof String
                    || value instanceof android.accounts.Account)) {
                throw new IllegalArgumentException("unexpected value type: "
                        + value.getClass().getName());
            }
        }
    }
    public static android.content.ContentResolver wrap(android.content.ContentProvider p0) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#wrap(android.content.ContentProvider)");
    }
    public static android.content.ContentResolver wrap(android.content.ContentProviderClient p0) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#wrap(android.content.ContentProviderClient)");
    }
    public static final class MimeTypeInfo {
        MimeTypeInfo() {
        }
        public CharSequence getContentDescription() {
            throw new droiduin.NotImplemented("android.content.ContentResolver.MimeTypeInfo#getContentDescription()");
        }
        public android.graphics.drawable.Icon getIcon() {
            throw new droiduin.NotImplemented("android.content.ContentResolver.MimeTypeInfo#getIcon()");
        }
        public CharSequence getLabel() {
            throw new droiduin.NotImplemented("android.content.ContentResolver.MimeTypeInfo#getLabel()");
        }
    }

    private final android.content.Context mContext;
    /** AOSP's hidden extra: the degrees a thumbnail's provider asks to turn it. */
    private static final String EXTRA_ORIENTATION = "android.content.extra.ORIENTATION";

    /** AOSP's hidden {@code SYNC_EXTRAS_DISALLOW_METERED}. */
    static final String SYNC_EXTRAS_DISALLOW_METERED = "allow_metered";

    /** AOSP: extras a periodic sync may not have. */
    static boolean invalidPeriodicExtras(android.os.Bundle extras) {
        return extras.getBoolean(SYNC_EXTRAS_MANUAL, false)
                || extras.getBoolean(SYNC_EXTRAS_DO_NOT_RETRY, false)
                || extras.getBoolean(SYNC_EXTRAS_IGNORE_BACKOFF, false)
                || extras.getBoolean(SYNC_EXTRAS_IGNORE_SETTINGS, false)
                || extras.getBoolean(SYNC_EXTRAS_INITIALIZE, false)
                || extras.getBoolean(SYNC_EXTRAS_FORCE, false)
                || extras.getBoolean(SYNC_EXTRAS_EXPEDITED, false);
    }

    /** AOSP: an expedited sync can't also be scheduled as an expedited job. */
    static boolean hasInvalidScheduleAsEjExtras(android.os.Bundle extras) {
        return extras.getBoolean(SYNC_EXTRAS_SCHEDULE_AS_EXPEDITED_JOB)
                && extras.getBoolean(SYNC_EXTRAS_EXPEDITED);
    }

    /** AOSP's checks of a periodic sync's account and authority. */
    private static void requireTarget(android.accounts.Account account, String authority) {
        if (account == null) throw new IllegalArgumentException("account must not be null");
        if (authority == null) throw new IllegalArgumentException("authority must not be null");
    }

    /** The app's provider for a file open: FileNotFoundException for a missing one. */
    private static ContentProvider fileProvider(android.net.Uri uri)
            throws java.io.FileNotFoundException {
        if (!SCHEME_CONTENT.equals(uri.getScheme())) {
            throw new java.io.FileNotFoundException("Unsupported scheme: " + uri);
        }
        ContentProvider provider = droiduin.app.Providers.get(uri.getAuthority());
        if (provider == null) {
            throw new java.io.FileNotFoundException("No content provider: " + uri);
        }
        return provider;
    }

    /** The app's provider for {@code uri}'s authority; Android's error for a missing one. */
    private static ContentProvider provider(android.net.Uri uri) {
        java.util.Objects.requireNonNull(uri, "url");
        ContentProvider provider = droiduin.app.Providers.get(uri.getAuthority());
        if (provider == null) {
            throw new IllegalArgumentException("Unknown URL " + uri);
        }
        return provider;
    }

    /**
     * The resource an {@code android.resource://<package>/<id>} or
     * {@code android.resource://<package>/<type>/<name>} URI names, in this app's resources
     * (AOSP ContentResolver.getResourceId).
     */
    private int resourceId(android.net.Uri uri, android.content.res.Resources res)
            throws java.io.FileNotFoundException {
        String pkg = uri.getAuthority();
        if (pkg == null || pkg.isEmpty()) {
            throw new java.io.FileNotFoundException("No authority: " + uri);
        }
        if (!pkg.equals(mContext.getPackageName())) {
            throw new java.io.FileNotFoundException("No package found for authority: " + uri);
        }
        java.util.List<String> path = uri.getPathSegments();
        int id = 0;
        if (path.size() == 1) {
            try {
                id = Integer.parseInt(path.get(0));
            } catch (NumberFormatException e) {
                throw new java.io.FileNotFoundException("Single path segment is not a resource ID: "
                        + uri);
            }
        } else if (path.size() == 2) {
            id = res.getIdentifier(path.get(1), path.get(0), pkg);
        } else {
            throw new java.io.FileNotFoundException("More than two path segments: " + uri);
        }
        if (id == 0) {
            throw new java.io.FileNotFoundException("No resource found for: " + uri);
        }
        return id;
    }
}
