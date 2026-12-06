package android.content;

/**
 * Base class of the app's content providers. The bootstrap ({@code droiduin.app.Providers})
 * creates each enabled provider of the manifest and calls {@link #attachInfo}, which calls
 * {@link #onCreate}, before {@code Application.onCreate}. {@link ContentResolver} calls the
 * instance directly: there is no binder and no other process, so the caller is always this
 * app, permissions are not checked, and calls run on the caller's thread.
 *
 * <p>Its hidden {@link IContentProvider} face ({@link #getIContentProvider}, AOSP's
 * {@code Transport}) calls the same instance, for apps that reach or proxy it to hook provider
 * calls.
 */
public abstract class ContentProvider implements android.content.ComponentCallbacks2 {
    public ContentProvider() {
    }
    public android.content.ContentProviderResult[] applyBatch(String p0, java.util.ArrayList<android.content.ContentProviderOperation> p1) throws android.content.OperationApplicationException {
        return applyBatch(p1);
    }
    public android.content.ContentProviderResult[] applyBatch(java.util.ArrayList<android.content.ContentProviderOperation> p0) throws android.content.OperationApplicationException {
        ContentProviderResult[] results = new ContentProviderResult[p0.size()];
        for (int i = 0; i < results.length; i++) {
            results[i] = p0.get(i).apply(this, results, i);
        }
        return results;
    }
    public void attachInfo(android.content.Context p0, android.content.pm.ProviderInfo p1) {
        // AOSP: only the first attach counts.
        if (mContext != null) {
            return;
        }
        mContext = p0;
        if (p1 != null) {
            mReadPermission = p1.readPermission;
            mWritePermission = p1.writePermission;
            mPathPermissions = p1.pathPermissions;
        }
        onCreate();
    }
    public int bulkInsert(android.net.Uri p0, android.content.ContentValues[] p1) {
        for (android.content.ContentValues values : p1) {
            insert(p0, values);
        }
        return p1.length;
    }
    public android.os.Bundle call(String p0, String p1, String p2, android.os.Bundle p3) {
        return call(p1, p2, p3);
    }
    public android.os.Bundle call(String p0, String p1, android.os.Bundle p2) {
        return null;
    }
    public android.net.Uri canonicalize(android.net.Uri p0) {
        return null;
    }
    /**
     * The provider behind {@code abstractInterface} when it is a provider's transport of this
     * process ({@code @hide} on Android), else null. Not public API.
     */
    @droiduin.Internal
    public static ContentProvider coerceToLocalContentProvider(
            IContentProvider abstractInterface) {
        if (abstractInterface instanceof Transport) {
            return ((Transport) abstractInterface).getContentProvider();
        }
        return null;
    }
    public final android.content.ContentProvider.CallingIdentity clearCallingIdentity() {
        return new CallingIdentity();
    }
    public abstract int delete(android.net.Uri p0, String p1, String[] p2);
    public int delete(android.net.Uri p0, android.os.Bundle p1) {
        android.os.Bundle args = p1 != null ? p1 : android.os.Bundle.EMPTY;
        return delete(p0, args.getString(ContentResolver.QUERY_ARG_SQL_SELECTION),
                args.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS));
    }
    public void dump(java.io.FileDescriptor p0, java.io.PrintWriter p1, String[] p2) {
        p1.println("nothing to dump");
    }
    public final android.content.AttributionSource getCallingAttributionSource() {
        return null;
    }
    public final String getCallingAttributionTag() {
        return null;
    }
    public final String getCallingPackage() {
        return droiduin.app.Providers.callingPackage(mContext);
    }
    public final String getCallingPackageUnchecked() {
        return getCallingPackage();
    }
    /** This provider's transport ({@code @hide} on Android). Not public API. */
    @droiduin.Internal
    public IContentProvider getIContentProvider() {
        return mTransport;
    }
    public final android.content.Context getContext() {
        return mContext;
    }
    public final android.content.pm.PathPermission[] getPathPermissions() {
        return mPathPermissions;
    }
    public final String getReadPermission() {
        return mReadPermission;
    }
    public String[] getStreamTypes(android.net.Uri p0, String p1) {
        return null;
    }
    public abstract String getType(android.net.Uri p0);
    public String getTypeAnonymous(android.net.Uri p0) {
        return getType(p0);
    }
    public final String getWritePermission() {
        return mWritePermission;
    }
    public abstract android.net.Uri insert(android.net.Uri p0, android.content.ContentValues p1);
    public android.net.Uri insert(android.net.Uri p0, android.content.ContentValues p1, android.os.Bundle p2) {
        return insert(p0, p1);
    }
    protected boolean isTemporary() {
        return false;
    }
    public void onCallingPackageChanged() {
    }
    public void onConfigurationChanged(android.content.res.Configuration p0) {
    }
    public abstract boolean onCreate();
    public void onLowMemory() {
    }
    public void onTrimMemory(int p0) {
    }
    public android.content.res.AssetFileDescriptor openAssetFile(android.net.Uri p0, String p1) throws java.io.FileNotFoundException {
        android.os.ParcelFileDescriptor fd = openFile(p0, p1);
        return fd != null ? new android.content.res.AssetFileDescriptor(fd, 0, -1) : null;
    }
    public android.content.res.AssetFileDescriptor openAssetFile(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException {
        return openAssetFile(p0, p1);
    }
    public android.os.ParcelFileDescriptor openFile(android.net.Uri p0, String p1) throws java.io.FileNotFoundException {
        throw new java.io.FileNotFoundException("No files supported by provider at " + p0);
    }
    public android.os.ParcelFileDescriptor openFile(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException {
        return openFile(p0, p1);
    }
    protected final android.os.ParcelFileDescriptor openFileHelper(android.net.Uri p0, String p1) throws java.io.FileNotFoundException {
        // AOSP: the file is the single row's "_data" column.
        String path = null;
        int count = 0;
        try (android.database.Cursor c = query(p0, new String[] {"_data"}, null, null, null)) {
            count = c != null ? c.getCount() : 0;
            if (count == 1 && c.moveToFirst()) {
                int i = c.getColumnIndex("_data");
                path = i >= 0 ? c.getString(i) : null;
            }
        }
        if (count != 1) {
            throw new java.io.FileNotFoundException(count == 0 ? "No entry for " + p0
                    : "Multiple items at " + p0);
        }
        if (path == null) {
            throw new java.io.FileNotFoundException("Column _data not found.");
        }
        return android.os.ParcelFileDescriptor.open(new java.io.File(path),
                android.os.ParcelFileDescriptor.parseMode(p1));
    }
    public <T> android.os.ParcelFileDescriptor openPipeHelper(android.net.Uri p0, String p1, android.os.Bundle p2, T p3, android.content.ContentProvider.PipeDataWriter<T> p4) throws java.io.FileNotFoundException {
        try {
            android.os.ParcelFileDescriptor[] fds = android.os.ParcelFileDescriptor.createPipe();
            android.os.AsyncTask.THREAD_POOL_EXECUTOR.execute(() -> {
                p4.writeDataToPipe(fds[1], p0, p1, p2, p3);
                try {
                    fds[1].close();
                } catch (java.io.IOException e) {
                    android.util.Log.w("ContentProvider", "Failure closing pipe", e);
                }
            });
            return fds[0];
        } catch (java.io.IOException e) {
            throw new java.io.FileNotFoundException("failure making pipe");
        }
    }
    public android.content.res.AssetFileDescriptor openTypedAssetFile(android.net.Uri p0, String p1, android.os.Bundle p2) throws java.io.FileNotFoundException {
        if ("*/*".equals(p1)) {
            return openAssetFile(p0, "r");
        }
        String baseType = getType(p0);
        if (baseType != null && ClipDescription.compareMimeTypes(baseType, p1)) {
            return openAssetFile(p0, "r");
        }
        throw new java.io.FileNotFoundException("Can't open " + p0 + " as type " + p1);
    }
    public android.content.res.AssetFileDescriptor openTypedAssetFile(android.net.Uri p0, String p1, android.os.Bundle p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException {
        return openTypedAssetFile(p0, p1, p2);
    }
    public abstract android.database.Cursor query(android.net.Uri p0, String[] p1, String p2, String[] p3, String p4);
    public android.database.Cursor query(android.net.Uri p0, String[] p1, String p2, String[] p3, String p4, android.os.CancellationSignal p5) {
        return query(p0, p1, p2, p3, p4);
    }
    public android.database.Cursor query(android.net.Uri p0, String[] p1, android.os.Bundle p2, android.os.CancellationSignal p3) {
        android.os.Bundle args = p2 != null ? p2 : android.os.Bundle.EMPTY;
        String sort = args.getString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER);
        String[] columns = args.getStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS);
        if (sort == null && columns != null && columns.length > 0) {
            // AOSP ContentResolver.createSqlSortClause.
            sort = String.join(", ", columns);
            int direction = args.getInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, -1);
            if (direction == ContentResolver.QUERY_SORT_DIRECTION_ASCENDING) {
                sort += " ASC";
            } else if (direction == ContentResolver.QUERY_SORT_DIRECTION_DESCENDING) {
                sort += " DESC";
            }
        }
        return query(p0, p1, args.getString(ContentResolver.QUERY_ARG_SQL_SELECTION),
                args.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS), sort, p3);
    }
    public boolean refresh(android.net.Uri p0, android.os.Bundle p1, android.os.CancellationSignal p2) {
        return false;
    }
    public final android.content.Context requireContext() {
        if (mContext == null) {
            throw new IllegalStateException("Cannot find context from the provider.");
        }
        return mContext;
    }
    public final void restoreCallingIdentity(android.content.ContentProvider.CallingIdentity p0) {
    }
    protected final void setPathPermissions(android.content.pm.PathPermission[] p0) {
        mPathPermissions = p0;
    }
    protected final void setReadPermission(String p0) {
        mReadPermission = p0;
    }
    protected final void setWritePermission(String p0) {
        mWritePermission = p0;
    }
    public void shutdown() {
    }
    public android.net.Uri uncanonicalize(android.net.Uri p0) {
        return p0;
    }
    public abstract int update(android.net.Uri p0, android.content.ContentValues p1, String p2, String[] p3);
    public int update(android.net.Uri p0, android.content.ContentValues p1, android.os.Bundle p2) {
        android.os.Bundle args = p2 != null ? p2 : android.os.Bundle.EMPTY;
        return update(p0, p1, args.getString(ContentResolver.QUERY_ARG_SQL_SELECTION),
                args.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS));
    }
    public final class CallingIdentity {
        CallingIdentity() {
        }
    }
    public static interface PipeDataWriter<T> {
        public void writeDataToPipe(android.os.ParcelFileDescriptor p0, android.net.Uri p1, String p2, android.os.Bundle p3, T p4);
    }

    /**
     * AOSP {@code ContentProvider.Transport}: {@link IContentProvider} calls on this provider,
     * on the caller's thread. Nothing is checked here: a call from another app reaches this
     * instance through {@code droiduin.app.RemoteProviders}, which checks it first, and a call
     * to another app's provider goes through its proxy, so it is checked there. A dead
     * provider process throws {@code DeadObjectException}, as AOSP's proxy does.
     */
    class Transport extends ContentProviderNative {
        ContentProvider getContentProvider() {
            return ContentProvider.this;
        }

        @Override
        public String getProviderName() {
            return getContentProvider().getClass().getName();
        }

        @Override
        public android.database.Cursor query(AttributionSource attributionSource,
                android.net.Uri uri, String[] projection, android.os.Bundle queryArgs,
                android.os.ICancellationSignal cancellationSignal)
                throws android.os.RemoteException {
            try {
                return ContentProvider.this.query(uri, projection, queryArgs,
                        fromTransport(cancellationSignal));
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public String getType(AttributionSource attributionSource, android.net.Uri uri)
                throws android.os.RemoteException {
            try {
                return ContentProvider.this.getType(uri);
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public void getTypeAsync(AttributionSource attributionSource, android.net.Uri uri,
                android.os.RemoteCallback callback) throws android.os.RemoteException {
            sendResult(callback, getType(attributionSource, uri));
        }

        @Override
        public void getTypeAnonymousAsync(android.net.Uri uri, android.os.RemoteCallback callback)
                throws android.os.RemoteException {
            try {
                sendResult(callback, ContentProvider.this.getTypeAnonymous(uri));
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public android.net.Uri insert(AttributionSource attributionSource, android.net.Uri uri,
                ContentValues initialValues, android.os.Bundle extras)
                throws android.os.RemoteException {
            try {
                return ContentProvider.this.insert(uri, initialValues, extras);
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public int bulkInsert(AttributionSource attributionSource, android.net.Uri uri,
                ContentValues[] initialValues) throws android.os.RemoteException {
            try {
                return ContentProvider.this.bulkInsert(uri, initialValues);
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public int delete(AttributionSource attributionSource, android.net.Uri uri,
                android.os.Bundle extras) throws android.os.RemoteException {
            try {
                return ContentProvider.this.delete(uri, extras);
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public int update(AttributionSource attributionSource, android.net.Uri uri,
                ContentValues values, android.os.Bundle extras)
                throws android.os.RemoteException {
            try {
                return ContentProvider.this.update(uri, values, extras);
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public android.os.ParcelFileDescriptor openFile(AttributionSource attributionSource,
                android.net.Uri uri, String mode, android.os.ICancellationSignal signal)
                throws android.os.RemoteException, java.io.FileNotFoundException {
            try {
                return ContentProvider.this.openFile(uri, mode, fromTransport(signal));
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public android.content.res.AssetFileDescriptor openAssetFile(
                AttributionSource attributionSource, android.net.Uri uri, String mode,
                android.os.ICancellationSignal signal)
                throws android.os.RemoteException, java.io.FileNotFoundException {
            try {
                return ContentProvider.this.openAssetFile(uri, mode, fromTransport(signal));
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public ContentProviderResult[] applyBatch(AttributionSource attributionSource,
                String authority, java.util.ArrayList<ContentProviderOperation> operations)
                throws android.os.RemoteException, OperationApplicationException {
            try {
                return ContentProvider.this.applyBatch(authority, operations);
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public android.os.Bundle call(AttributionSource attributionSource, String authority,
                String method, String arg, android.os.Bundle extras)
                throws android.os.RemoteException {
            try {
                return ContentProvider.this.call(authority, method, arg, extras);
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        /** AOSP {@code ContentProvider.checkUriPermission}'s default: denied. */
        @Override
        public int checkUriPermission(AttributionSource attributionSource, android.net.Uri uri,
                int uid, int modeFlags) {
            return android.content.pm.PackageManager.PERMISSION_DENIED;
        }

        @Override
        public android.os.ICancellationSignal createCancellationSignal() {
            return new CancellationTransport();
        }

        @Override
        public android.net.Uri canonicalize(AttributionSource attributionSource,
                android.net.Uri uri) throws android.os.RemoteException {
            try {
                return ContentProvider.this.canonicalize(uri);
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public void canonicalizeAsync(AttributionSource attributionSource, android.net.Uri uri,
                android.os.RemoteCallback callback) throws android.os.RemoteException {
            sendResult(callback, canonicalize(attributionSource, uri));
        }

        @Override
        public android.net.Uri uncanonicalize(AttributionSource attributionSource,
                android.net.Uri uri) throws android.os.RemoteException {
            try {
                return ContentProvider.this.uncanonicalize(uri);
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public void uncanonicalizeAsync(AttributionSource attributionSource,
                android.net.Uri uri, android.os.RemoteCallback callback)
                throws android.os.RemoteException {
            sendResult(callback, uncanonicalize(attributionSource, uri));
        }

        @Override
        public boolean refresh(AttributionSource attributionSource, android.net.Uri uri,
                android.os.Bundle extras, android.os.ICancellationSignal cancellationSignal)
                throws android.os.RemoteException {
            try {
                return ContentProvider.this.refresh(uri, extras,
                        fromTransport(cancellationSignal));
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public String[] getStreamTypes(AttributionSource attributionSource, android.net.Uri uri,
                String mimeTypeFilter) throws android.os.RemoteException {
            try {
                return ContentProvider.this.getStreamTypes(uri, mimeTypeFilter);
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        @Override
        public android.content.res.AssetFileDescriptor openTypedAssetFile(
                AttributionSource attributionSource, android.net.Uri uri, String mimeType,
                android.os.Bundle opts, android.os.ICancellationSignal signal)
                throws android.os.RemoteException, java.io.FileNotFoundException {
            try {
                return ContentProvider.this.openTypedAssetFile(uri, mimeType, opts,
                        fromTransport(signal));
            } catch (droiduin.app.DeadProviderException e) {
                throw e.remote();
            }
        }

        /** AOSP's asynchronous calls answer in a bundle under {@code "result"}. */
        private void sendResult(android.os.RemoteCallback callback, Object result) {
            android.os.Bundle bundle = new android.os.Bundle();
            if (result instanceof android.net.Uri u) {
                bundle.putParcelable(ContentResolver.REMOTE_CALLBACK_RESULT, u);
            } else {
                bundle.putString(ContentResolver.REMOTE_CALLBACK_RESULT, (String) result);
            }
            callback.sendResult(bundle);
        }
    }

    /** AOSP {@code CancellationSignal.Transport}: cancels its local signal. */
    private static final class CancellationTransport extends android.os.Binder
            implements android.os.ICancellationSignal {
        final android.os.CancellationSignal mSignal = new android.os.CancellationSignal();

        @Override
        public void cancel() {
            mSignal.cancel();
        }

        @Override
        public android.os.IBinder asBinder() {
            return this;
        }
    }

    /**
     * AOSP {@code CancellationSignal.fromTransport}: the signal behind a transport this process
     * made, else null.
     */
    private static android.os.CancellationSignal fromTransport(
            android.os.ICancellationSignal transport) {
        return transport instanceof CancellationTransport t ? t.mSignal : null;
    }

    private Transport mTransport = new Transport();
    private android.content.Context mContext;
    private String mReadPermission;
    private String mWritePermission;
    private android.content.pm.PathPermission[] mPathPermissions;
}
