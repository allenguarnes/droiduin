package android.content;

/**
 * A handle on a provider ({@link ContentResolver#acquireContentProviderClient}): calls go
 * straight to the instance (another app's is a proxy to its process, which the handle keeps
 * running until closed, as on Android). A call to a provider whose process died throws
 * {@code DeadObjectException}, as on Android.
 */
public class ContentProviderClient implements java.lang.AutoCloseable {
    ContentProviderClient(ContentProvider provider, String authority) {
        mProvider = provider;
        mAuthority = authority;
    }
    public android.content.ContentProviderResult[] applyBatch(java.util.ArrayList<android.content.ContentProviderOperation> p0) throws android.content.OperationApplicationException, android.os.RemoteException {
        return applyBatch(mAuthority, p0);
    }
    public android.content.ContentProviderResult[] applyBatch(String p0, java.util.ArrayList<android.content.ContentProviderOperation> p1) throws android.content.OperationApplicationException, android.os.RemoteException {
        try {
            return provider().applyBatch(p0, p1);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public int bulkInsert(android.net.Uri p0, android.content.ContentValues[] p1) throws android.os.RemoteException {
        try {
            return provider().bulkInsert(p0, p1);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public android.os.Bundle call(String p0, String p1, android.os.Bundle p2) throws android.os.RemoteException {
        try {
            return provider().call(p0, p1, p2);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public android.os.Bundle call(String p0, String p1, String p2, android.os.Bundle p3) throws android.os.RemoteException {
        try {
            return provider().call(p0, p1, p2, p3);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public final android.net.Uri canonicalize(android.net.Uri p0) throws android.os.RemoteException {
        try {
            return provider().canonicalize(p0);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public void close() {
        release();
    }
    public int delete(android.net.Uri p0, String p1, String[] p2) throws android.os.RemoteException {
        try {
            return provider().delete(p0, p1, p2);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public int delete(android.net.Uri p0, android.os.Bundle p1) throws android.os.RemoteException {
        try {
            return provider().delete(p0, p1);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public android.content.ContentProvider getLocalContentProvider() {
        return mProvider;
    }
    public String[] getStreamTypes(android.net.Uri p0, String p1) throws android.os.RemoteException {
        try {
            return provider().getStreamTypes(p0, p1);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public String getType(android.net.Uri p0) throws android.os.RemoteException {
        try {
            return provider().getType(p0);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public android.net.Uri insert(android.net.Uri p0, android.content.ContentValues p1) throws android.os.RemoteException {
        try {
            return provider().insert(p0, p1);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public android.net.Uri insert(android.net.Uri p0, android.content.ContentValues p1, android.os.Bundle p2) throws android.os.RemoteException {
        try {
            return provider().insert(p0, p1, p2);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public android.content.res.AssetFileDescriptor openAssetFile(android.net.Uri p0, String p1) throws java.io.FileNotFoundException, android.os.RemoteException {
        try {
            return provider().openAssetFile(p0, p1);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public android.content.res.AssetFileDescriptor openAssetFile(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException, android.os.RemoteException {
        try {
            return provider().openAssetFile(p0, p1, p2);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public android.os.ParcelFileDescriptor openFile(android.net.Uri p0, String p1) throws java.io.FileNotFoundException, android.os.RemoteException {
        try {
            return provider().openFile(p0, p1);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public android.os.ParcelFileDescriptor openFile(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException, android.os.RemoteException {
        try {
            return provider().openFile(p0, p1, p2);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public final android.content.res.AssetFileDescriptor openTypedAssetFile(android.net.Uri p0, String p1, android.os.Bundle p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException, android.os.RemoteException {
        try {
            return provider().openTypedAssetFile(p0, p1, p2, p3);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public final android.content.res.AssetFileDescriptor openTypedAssetFileDescriptor(android.net.Uri p0, String p1, android.os.Bundle p2) throws java.io.FileNotFoundException, android.os.RemoteException {
        return openTypedAssetFile(p0, p1, p2, null);
    }
    public final android.content.res.AssetFileDescriptor openTypedAssetFileDescriptor(android.net.Uri p0, String p1, android.os.Bundle p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException, android.os.RemoteException {
        return openTypedAssetFile(p0, p1, p2, p3);
    }
    public android.database.Cursor query(android.net.Uri p0, String[] p1, String p2, String[] p3, String p4) throws android.os.RemoteException {
        try {
            return provider().query(p0, p1, p2, p3, p4);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public android.database.Cursor query(android.net.Uri p0, String[] p1, String p2, String[] p3, String p4, android.os.CancellationSignal p5) throws android.os.RemoteException {
        try {
            return provider().query(p0, p1, p2, p3, p4, p5);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public android.database.Cursor query(android.net.Uri p0, String[] p1, android.os.Bundle p2, android.os.CancellationSignal p3) throws android.os.RemoteException {
        try {
            return provider().query(p0, p1, p2, p3);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public boolean refresh(android.net.Uri p0, android.os.Bundle p1, android.os.CancellationSignal p2) throws android.os.RemoteException {
        try {
            return provider().refresh(p0, p1, p2);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    @Deprecated public boolean release() {
        ContentProvider provider;
        synchronized (this) {
            provider = mProvider;
            mProvider = null;
        }
        if (provider == null) {
            return false;
        }
        droiduin.app.Providers.release(provider);
        return true;
    }
    public final android.net.Uri uncanonicalize(android.net.Uri p0) throws android.os.RemoteException {
        try {
            return provider().uncanonicalize(p0);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public int update(android.net.Uri p0, android.content.ContentValues p1, String p2, String[] p3) throws android.os.RemoteException {
        try {
            return provider().update(p0, p1, p2, p3);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }
    public int update(android.net.Uri p0, android.content.ContentValues p1, android.os.Bundle p2) throws android.os.RemoteException {
        try {
            return provider().update(p0, p1, p2);
        } catch (droiduin.app.DeadProviderException e) {
            throw e.remote();
        }
    }

    private volatile ContentProvider mProvider;
    private final String mAuthority;

    private ContentProvider provider() {
        ContentProvider provider = mProvider;
        if (provider == null) {
            throw new IllegalStateException("Client is closed");
        }
        return provider;
    }
}
