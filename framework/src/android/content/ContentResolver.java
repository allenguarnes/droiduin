package android.content;

/**
 * Droiduin: in process. {@code content://} calls go straight to the app's own provider for
 * the authority ({@code droiduin.app.Providers}), on the caller's thread; an unknown authority
 * behaves as a missing provider on Android ({@code query} and {@code getType} return null,
 * {@code insert}/{@code update}/{@code delete} throw IllegalArgumentException, opening a file
 * throws FileNotFoundException). {@code file://} and {@code android.resource://} open
 * directly. Observers registered on a URI hear {@link #notifyChange} for that URI, its
 * ancestors' changes, and (with {@code notifyForDescendants}) its descendants';
 * {@code android.provider.Settings} notifies {@code content://settings/<ns>/<key>}.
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
        ContentProvider provider = droiduin.app.Providers.get(p0);
        return provider != null ? new ContentProviderClient(provider) : null;
    }
    public final android.content.ContentProviderClient acquireUnstableContentProviderClient(android.net.Uri p0) {
        return acquireContentProviderClient(p0.getAuthority());
    }
    public final android.content.ContentProviderClient acquireUnstableContentProviderClient(String p0) {
        return acquireContentProviderClient(p0);
    }
    public static void addPeriodicSync(android.accounts.Account p0, String p1, android.os.Bundle p2, long p3) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#addPeriodicSync(android.accounts.Account,java.lang.String,android.os.Bundle,long)");
    }
    public static Object addStatusChangeListener(int p0, android.content.SyncStatusObserver p1) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#addStatusChangeListener(int,android.content.SyncStatusObserver)");
    }
    public android.content.ContentProviderResult[] applyBatch(String p0, java.util.ArrayList<android.content.ContentProviderOperation> p1) throws android.content.OperationApplicationException, android.os.RemoteException {
        throw new droiduin.NotImplemented("android.content.ContentResolver#applyBatch(java.lang.String,java.util.ArrayList)");
    }
    public final int bulkInsert(android.net.Uri p0, android.content.ContentValues[] p1) {
        return provider(p0).bulkInsert(p0, p1);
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
        return provider.call(p0, p1, p2, p3);
    }
    @Deprecated public void cancelSync(android.net.Uri p0) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#cancelSync(android.net.Uri)");
    }
    public static void cancelSync(android.accounts.Account p0, String p1) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#cancelSync(android.accounts.Account,java.lang.String)");
    }
    public static void cancelSync(android.content.SyncRequest p0) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#cancelSync(android.content.SyncRequest)");
    }
    public final android.net.Uri canonicalize(android.net.Uri p0) {
        ContentProvider provider = droiduin.app.Providers.get(p0.getAuthority());
        return provider != null ? provider.canonicalize(p0) : null;
    }
    public final int delete(android.net.Uri p0, String p1, String[] p2) {
        return provider(p0).delete(p0, p1, p2);
    }
    public final int delete(android.net.Uri p0, android.os.Bundle p1) {
        return provider(p0).delete(p0, p1);
    }
    @Deprecated public static android.content.SyncInfo getCurrentSync() {
        throw new droiduin.NotImplemented("android.content.ContentResolver#getCurrentSync()");
    }
    public static java.util.List<android.content.SyncInfo> getCurrentSyncs() {
        throw new droiduin.NotImplemented("android.content.ContentResolver#getCurrentSyncs()");
    }
    public static int getIsSyncable(android.accounts.Account p0, String p1) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#getIsSyncable(android.accounts.Account,java.lang.String)");
    }
    public static boolean getMasterSyncAutomatically() {
        throw new droiduin.NotImplemented("android.content.ContentResolver#getMasterSyncAutomatically()");
    }
    public java.util.List<android.content.UriPermission> getOutgoingPersistedUriPermissions() {
        throw new droiduin.NotImplemented("android.content.ContentResolver#getOutgoingPersistedUriPermissions()");
    }
    public static java.util.List<android.content.PeriodicSync> getPeriodicSyncs(android.accounts.Account p0, String p1) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#getPeriodicSyncs(android.accounts.Account,java.lang.String)");
    }
    public java.util.List<android.content.UriPermission> getPersistedUriPermissions() {
        throw new droiduin.NotImplemented("android.content.ContentResolver#getPersistedUriPermissions()");
    }
    public String[] getStreamTypes(android.net.Uri p0, String p1) {
        ContentProvider provider = droiduin.app.Providers.get(p0.getAuthority());
        return provider != null ? provider.getStreamTypes(p0, p1) : null;
    }
    public static android.content.SyncAdapterType[] getSyncAdapterTypes() {
        throw new droiduin.NotImplemented("android.content.ContentResolver#getSyncAdapterTypes()");
    }
    public static boolean getSyncAutomatically(android.accounts.Account p0, String p1) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#getSyncAutomatically(android.accounts.Account,java.lang.String)");
    }
    public final String getType(android.net.Uri p0) {
        java.util.Objects.requireNonNull(p0, "url");
        if (!SCHEME_CONTENT.equals(p0.getScheme())) {
            return null;
        }
        ContentProvider provider = droiduin.app.Providers.get(p0.getAuthority());
        return provider != null ? provider.getType(p0) : null;
    }
    public final android.content.ContentResolver.MimeTypeInfo getTypeInfo(String p0) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#getTypeInfo(java.lang.String)");
    }
    public final android.net.Uri insert(android.net.Uri p0, android.content.ContentValues p1) {
        return provider(p0).insert(p0, p1);
    }
    public final android.net.Uri insert(android.net.Uri p0, android.content.ContentValues p1, android.os.Bundle p2) {
        return provider(p0).insert(p0, p1, p2);
    }
    public static boolean isSyncActive(android.accounts.Account p0, String p1) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#isSyncActive(android.accounts.Account,java.lang.String)");
    }
    public static boolean isSyncPending(android.accounts.Account p0, String p1) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#isSyncPending(android.accounts.Account,java.lang.String)");
    }
    public android.graphics.Bitmap loadThumbnail(android.net.Uri p0, android.util.Size p1, android.os.CancellationSignal p2) throws java.io.IOException {
        throw new droiduin.NotImplemented("android.content.ContentResolver#loadThumbnail(android.net.Uri,android.util.Size,android.os.CancellationSignal)");
    }
    public void notifyChange(android.net.Uri p0, android.database.ContentObserver p1) {
        notifyChange(p0, p1, 0);
    }
    @Deprecated public void notifyChange(android.net.Uri p0, android.database.ContentObserver p1, boolean p2) {
        notifyChange(p0, p1, 0);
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
    }
    public void notifyChange(java.util.Collection<android.net.Uri> p0, android.database.ContentObserver p1, int p2) {
        for (android.net.Uri uri : p0) {
            notifyChange(uri, p1, p2);
        }
    }
    public final android.content.res.AssetFileDescriptor openAssetFile(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.content.ContentResolver#openAssetFile(android.net.Uri,java.lang.String,android.os.CancellationSignal)");
    }
    public final android.content.res.AssetFileDescriptor openAssetFileDescriptor(android.net.Uri p0, String p1) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.content.ContentResolver#openAssetFileDescriptor(android.net.Uri,java.lang.String)");
    }
    public final android.content.res.AssetFileDescriptor openAssetFileDescriptor(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.content.ContentResolver#openAssetFileDescriptor(android.net.Uri,java.lang.String,android.os.CancellationSignal)");
    }
    public final android.os.ParcelFileDescriptor openFile(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException {
        return openFileDescriptor(p0, p1, p2);
    }
    public final android.os.ParcelFileDescriptor openFileDescriptor(android.net.Uri p0, String p1) throws java.io.FileNotFoundException {
        return openFileDescriptor(p0, p1, null);
    }
    public final android.os.ParcelFileDescriptor openFileDescriptor(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException {
        java.util.Objects.requireNonNull(p0, "uri");
        java.util.Objects.requireNonNull(p1, "mode");
        String scheme = p0.getScheme();
        if (SCHEME_FILE.equals(scheme)) {
            return android.os.ParcelFileDescriptor.open(new java.io.File(p0.getPath()),
                    android.os.ParcelFileDescriptor.parseMode(p1));
        }
        if (!SCHEME_CONTENT.equals(scheme)) {
            throw new java.io.FileNotFoundException("Unsupported scheme: " + p0);
        }
        ContentProvider provider = droiduin.app.Providers.get(p0.getAuthority());
        if (provider == null) {
            throw new java.io.FileNotFoundException("No content provider: " + p0);
        }
        return provider.openFile(p0, p1, p2);
    }
    public final java.io.InputStream openInputStream(android.net.Uri p0) throws java.io.FileNotFoundException {
        java.util.Objects.requireNonNull(p0, "uri");
        String scheme = p0.getScheme();
        if (SCHEME_ANDROID_RESOURCE.equals(scheme)) {
            android.content.res.Resources res = mContext.getResources();
            android.util.TypedValue value = new android.util.TypedValue();
            try {
                res.getValue(resourceId(p0, res), value, true);
            } catch (android.content.res.Resources.NotFoundException e) {
                throw new java.io.FileNotFoundException("Resource does not exist: " + p0);
            }
            if (value.string == null) {
                throw new java.io.FileNotFoundException("Resource is not a file: " + p0);
            }
            return apkEntry(value.string.toString());
        }
        if (SCHEME_FILE.equals(scheme)) {
            return new java.io.FileInputStream(p0.getPath());
        }
        android.os.ParcelFileDescriptor fd = openFileDescriptor(p0, "r", null);
        return fd != null ? new android.os.ParcelFileDescriptor.AutoCloseInputStream(fd) : null;
    }
    public final java.io.OutputStream openOutputStream(android.net.Uri p0) throws java.io.FileNotFoundException {
        return openOutputStream(p0, "w");
    }
    public final java.io.OutputStream openOutputStream(android.net.Uri p0, String p1) throws java.io.FileNotFoundException {
        android.os.ParcelFileDescriptor fd = openFileDescriptor(p0, p1, null);
        return fd != null ? new android.os.ParcelFileDescriptor.AutoCloseOutputStream(fd) : null;
    }
    public final android.content.res.AssetFileDescriptor openTypedAssetFile(android.net.Uri p0, String p1, android.os.Bundle p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.content.ContentResolver#openTypedAssetFile(android.net.Uri,java.lang.String,android.os.Bundle,android.os.CancellationSignal)");
    }
    public final android.content.res.AssetFileDescriptor openTypedAssetFileDescriptor(android.net.Uri p0, String p1, android.os.Bundle p2) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.content.ContentResolver#openTypedAssetFileDescriptor(android.net.Uri,java.lang.String,android.os.Bundle)");
    }
    public final android.content.res.AssetFileDescriptor openTypedAssetFileDescriptor(android.net.Uri p0, String p1, android.os.Bundle p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException {
        throw new droiduin.NotImplemented("android.content.ContentResolver#openTypedAssetFileDescriptor(android.net.Uri,java.lang.String,android.os.Bundle,android.os.CancellationSignal)");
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
        return provider != null ? provider.query(p0, p1, p2, p3) : null;
    }
    public final boolean refresh(android.net.Uri p0, android.os.Bundle p1, android.os.CancellationSignal p2) {
        ContentProvider provider = droiduin.app.Providers.get(p0.getAuthority());
        return provider != null && provider.refresh(p0, p1, p2);
    }
    public final void registerContentObserver(android.net.Uri p0, boolean p1, android.database.ContentObserver p2) {
        synchronized (sObservers) {
            sObservers.add(new Registration(p0.toString(), p1, p2));
        }
    }
    public void releasePersistableUriPermission(android.net.Uri p0, int p1) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#releasePersistableUriPermission(android.net.Uri,int)");
    }
    public static void removePeriodicSync(android.accounts.Account p0, String p1, android.os.Bundle p2) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#removePeriodicSync(android.accounts.Account,java.lang.String,android.os.Bundle)");
    }
    public static void removeStatusChangeListener(Object p0) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#removeStatusChangeListener(java.lang.Object)");
    }
    public static void requestSync(android.accounts.Account p0, String p1, android.os.Bundle p2) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#requestSync(android.accounts.Account,java.lang.String,android.os.Bundle)");
    }
    public static void requestSync(android.content.SyncRequest p0) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#requestSync(android.content.SyncRequest)");
    }
    public static void setIsSyncable(android.accounts.Account p0, String p1, int p2) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#setIsSyncable(android.accounts.Account,java.lang.String,int)");
    }
    public static void setMasterSyncAutomatically(boolean p0) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#setMasterSyncAutomatically(boolean)");
    }
    public static void setSyncAutomatically(android.accounts.Account p0, String p1, boolean p2) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#setSyncAutomatically(android.accounts.Account,java.lang.String,boolean)");
    }
    @Deprecated public void startSync(android.net.Uri p0, android.os.Bundle p1) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#startSync(android.net.Uri,android.os.Bundle)");
    }
    public void takePersistableUriPermission(android.net.Uri p0, int p1) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#takePersistableUriPermission(android.net.Uri,int)");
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
    }
    public final int update(android.net.Uri p0, android.content.ContentValues p1, String p2, String[] p3) {
        return provider(p0).update(p0, p1, p2, p3);
    }
    public final int update(android.net.Uri p0, android.content.ContentValues p1, android.os.Bundle p2) {
        return provider(p0).update(p0, p1, p2);
    }
    public static void validateSyncExtrasBundle(android.os.Bundle p0) {
        throw new droiduin.NotImplemented("android.content.ContentResolver#validateSyncExtrasBundle(android.os.Bundle)");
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
     * A file of the app's APK (a raw resource). ponytail: reads the zip directly because
     * {@code Resources.openRawResource} is not implemented yet; use it once it is.
     */
    private java.io.InputStream apkEntry(String name) throws java.io.FileNotFoundException {
        try {
            final java.util.zip.ZipFile zip =
                    new java.util.zip.ZipFile(mContext.getPackageResourcePath());
            java.util.zip.ZipEntry entry = zip.getEntry(name);
            if (entry == null) {
                zip.close();
                throw new java.io.FileNotFoundException(name);
            }
            return new java.io.FilterInputStream(zip.getInputStream(entry)) {
                @Override
                public void close() throws java.io.IOException {
                    try {
                        super.close();
                    } finally {
                        zip.close();
                    }
                }
            };
        } catch (java.io.FileNotFoundException e) {
            throw e;
        } catch (java.io.IOException e) {
            throw new java.io.FileNotFoundException(name + ": " + e.getMessage());
        }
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
