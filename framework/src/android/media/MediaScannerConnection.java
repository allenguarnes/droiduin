package android.media;

/**
 * The media scanner client. There is no scanner service: a scan asks the media provider
 * ({@code droiduin.app.MediaProvider}) to index the file now, and completes with its item URI,
 * or null for a file that is gone, outside shared storage or not visible to the app (AOSP
 * reports null for a file it could not scan). Scans and callbacks run off the calling thread,
 * on a background thread, as AOSP's binder callbacks do.
 */
public class MediaScannerConnection implements android.content.ServiceConnection {
    private final android.content.Context mContext;
    private final MediaScannerConnectionClient mClient;
    private boolean mConnected;

    public MediaScannerConnection(android.content.Context context, MediaScannerConnectionClient client) {
        mContext = context;
        mClient = client;
    }

    /** Indexes {@code path} through the media provider; its URI or null. */
    private static android.net.Uri scan(android.content.Context context, String path) {
        try {
            android.os.Bundle out = context.getContentResolver().call(
                    android.provider.MediaStore.AUTHORITY, "droiduin:scan_file", path, null);
            return out != null ? out.getParcelable("uri", android.net.Uri.class) : null;
        } catch (RuntimeException e) {
            android.util.Log.w("MediaScannerConnection", "Can't scan " + path + ": " + e);
            return null;
        }
    }

    /** Connects at once; the client hears {@code onMediaScannerConnected} on another thread. */
    public void connect() {
        synchronized (this) {
            if (mConnected) {
                return;
            }
            mConnected = true;
        }
        if (mClient != null) {
            callback(mClient::onMediaScannerConnected);
        }
    }

    public void disconnect() {
        synchronized (this) {
            mConnected = false;
        }
    }

    public synchronized boolean isConnected() {
        return mConnected;
    }

    public void onServiceConnected(android.content.ComponentName p0, android.os.IBinder p1) {
        // No service binds this connection.
    }

    public void onServiceDisconnected(android.content.ComponentName p0) {
        // No service binds this connection.
    }

    public void scanFile(String path, String mimeType) {
        synchronized (this) {
            if (!mConnected) {
                throw new IllegalStateException("not connected to MediaScannerService");
            }
        }
        callback(() -> {
            android.net.Uri uri = scan(mContext, path);
            if (mClient != null) {
                mClient.onScanCompleted(path, uri);
            }
        });
    }

    public static void scanFile(android.content.Context context, String[] paths, String[] mimeTypes,
            OnScanCompletedListener callback) {
        if (paths == null) {
            return;
        }
        final String[] copy = paths.clone();
        callback(() -> {
            for (String path : copy) {
                android.net.Uri uri = scan(context, path);
                if (callback != null) {
                    callback.onScanCompleted(path, uri);
                }
            }
        });
    }

    private static void callback(Runnable r) {
        Thread t = new Thread(r, "MediaScannerConnection");
        t.setDaemon(true);
        t.start();
    }

    public static interface MediaScannerConnectionClient extends android.media.MediaScannerConnection.OnScanCompletedListener {
        public void onMediaScannerConnected();
    }

    public static interface OnScanCompletedListener {
        public void onScanCompleted(String p0, android.net.Uri p1);
    }
}
