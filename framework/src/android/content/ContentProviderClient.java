package android.content;

/**
 * A handle on one of the app's providers ({@link ContentResolver#acquireContentProviderClient}):
 * calls go straight to the in-process instance; closing it releases nothing.
 */
public class ContentProviderClient implements java.lang.AutoCloseable {
    ContentProviderClient(ContentProvider provider) {
        mProvider = provider;
    }
    public android.content.ContentProviderResult[] applyBatch(java.util.ArrayList<android.content.ContentProviderOperation> p0) throws android.content.OperationApplicationException, android.os.RemoteException {
        throw new droiduin.NotImplemented("android.content.ContentProviderClient#applyBatch(java.util.ArrayList)");
    }
    public android.content.ContentProviderResult[] applyBatch(String p0, java.util.ArrayList<android.content.ContentProviderOperation> p1) throws android.content.OperationApplicationException, android.os.RemoteException {
        throw new droiduin.NotImplemented("android.content.ContentProviderClient#applyBatch(java.lang.String,java.util.ArrayList)");
    }
    public int bulkInsert(android.net.Uri p0, android.content.ContentValues[] p1) throws android.os.RemoteException {
        return provider().bulkInsert(p0, p1);
    }
    public android.os.Bundle call(String p0, String p1, android.os.Bundle p2) throws android.os.RemoteException {
        return provider().call(p0, p1, p2);
    }
    public android.os.Bundle call(String p0, String p1, String p2, android.os.Bundle p3) throws android.os.RemoteException {
        return provider().call(p0, p1, p2, p3);
    }
    public final android.net.Uri canonicalize(android.net.Uri p0) throws android.os.RemoteException {
        return provider().canonicalize(p0);
    }
    public void close() {
        mProvider = null;
    }
    public int delete(android.net.Uri p0, String p1, String[] p2) throws android.os.RemoteException {
        return provider().delete(p0, p1, p2);
    }
    public int delete(android.net.Uri p0, android.os.Bundle p1) throws android.os.RemoteException {
        return provider().delete(p0, p1);
    }
    public android.content.ContentProvider getLocalContentProvider() {
        return mProvider;
    }
    public String[] getStreamTypes(android.net.Uri p0, String p1) throws android.os.RemoteException {
        return provider().getStreamTypes(p0, p1);
    }
    public String getType(android.net.Uri p0) throws android.os.RemoteException {
        return provider().getType(p0);
    }
    public android.net.Uri insert(android.net.Uri p0, android.content.ContentValues p1) throws android.os.RemoteException {
        return provider().insert(p0, p1);
    }
    public android.net.Uri insert(android.net.Uri p0, android.content.ContentValues p1, android.os.Bundle p2) throws android.os.RemoteException {
        return provider().insert(p0, p1, p2);
    }
    public android.content.res.AssetFileDescriptor openAssetFile(android.net.Uri p0, String p1) throws java.io.FileNotFoundException, android.os.RemoteException {
        throw new droiduin.NotImplemented("android.content.ContentProviderClient#openAssetFile(android.net.Uri,java.lang.String)");
    }
    public android.content.res.AssetFileDescriptor openAssetFile(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException, android.os.RemoteException {
        throw new droiduin.NotImplemented("android.content.ContentProviderClient#openAssetFile(android.net.Uri,java.lang.String,android.os.CancellationSignal)");
    }
    public android.os.ParcelFileDescriptor openFile(android.net.Uri p0, String p1) throws java.io.FileNotFoundException, android.os.RemoteException {
        return provider().openFile(p0, p1);
    }
    public android.os.ParcelFileDescriptor openFile(android.net.Uri p0, String p1, android.os.CancellationSignal p2) throws java.io.FileNotFoundException, android.os.RemoteException {
        return provider().openFile(p0, p1, p2);
    }
    public final android.content.res.AssetFileDescriptor openTypedAssetFile(android.net.Uri p0, String p1, android.os.Bundle p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException, android.os.RemoteException {
        throw new droiduin.NotImplemented("android.content.ContentProviderClient#openTypedAssetFile(android.net.Uri,java.lang.String,android.os.Bundle,android.os.CancellationSignal)");
    }
    public final android.content.res.AssetFileDescriptor openTypedAssetFileDescriptor(android.net.Uri p0, String p1, android.os.Bundle p2) throws java.io.FileNotFoundException, android.os.RemoteException {
        throw new droiduin.NotImplemented("android.content.ContentProviderClient#openTypedAssetFileDescriptor(android.net.Uri,java.lang.String,android.os.Bundle)");
    }
    public final android.content.res.AssetFileDescriptor openTypedAssetFileDescriptor(android.net.Uri p0, String p1, android.os.Bundle p2, android.os.CancellationSignal p3) throws java.io.FileNotFoundException, android.os.RemoteException {
        throw new droiduin.NotImplemented("android.content.ContentProviderClient#openTypedAssetFileDescriptor(android.net.Uri,java.lang.String,android.os.Bundle,android.os.CancellationSignal)");
    }
    public android.database.Cursor query(android.net.Uri p0, String[] p1, String p2, String[] p3, String p4) throws android.os.RemoteException {
        return provider().query(p0, p1, p2, p3, p4);
    }
    public android.database.Cursor query(android.net.Uri p0, String[] p1, String p2, String[] p3, String p4, android.os.CancellationSignal p5) throws android.os.RemoteException {
        return provider().query(p0, p1, p2, p3, p4, p5);
    }
    public android.database.Cursor query(android.net.Uri p0, String[] p1, android.os.Bundle p2, android.os.CancellationSignal p3) throws android.os.RemoteException {
        return provider().query(p0, p1, p2, p3);
    }
    public boolean refresh(android.net.Uri p0, android.os.Bundle p1, android.os.CancellationSignal p2) throws android.os.RemoteException {
        return provider().refresh(p0, p1, p2);
    }
    @Deprecated public boolean release() {
        mProvider = null;
        return true;
    }
    public final android.net.Uri uncanonicalize(android.net.Uri p0) throws android.os.RemoteException {
        return provider().uncanonicalize(p0);
    }
    public int update(android.net.Uri p0, android.content.ContentValues p1, String p2, String[] p3) throws android.os.RemoteException {
        return provider().update(p0, p1, p2, p3);
    }
    public int update(android.net.Uri p0, android.content.ContentValues p1, android.os.Bundle p2) throws android.os.RemoteException {
        return provider().update(p0, p1, p2);
    }

    private ContentProvider mProvider;

    private ContentProvider provider() {
        if (mProvider == null) {
            throw new IllegalStateException("Client is closed");
        }
        return mProvider;
    }
}
